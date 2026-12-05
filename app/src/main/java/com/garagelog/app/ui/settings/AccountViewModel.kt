package com.garagelog.app.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import android.net.Uri
import com.garagelog.app.data.auth.AccountDeletionPlan
import com.garagelog.app.data.auth.AccountInfo
import com.garagelog.app.data.cloud.AccountDeleter
import com.garagelog.app.data.auth.SignInStep
import com.garagelog.app.data.sync.SyncFileInfo
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.sync.SyncStatus
import com.garagelog.app.di.ServiceLocator
import com.garagelog.app.notifications.MileageReminderScheduler
import com.garagelog.app.ui.locator
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Settings that are about this phone and account: sign-in (Google or email), Drive and file sync, backups, reminders. */
class AccountViewModel(private val locator: ServiceLocator) : ViewModel() {

    /** The Google account Drive backup uses; null = Drive not connected. */
    val signedInEmail: StateFlow<String?> = locator.authManager.signedInEmail
    /** The Garage Log (Firebase) account: Google, email, or both. */
    val account: StateFlow<AccountInfo?> = locator.authManager.account
    val syncFile: StateFlow<SyncFileInfo?> = locator.fileSyncStore.file

    private val _busy = MutableStateFlow(false)
    /** An email sign-in call is running: buttons wait. */
    val busy: StateFlow<Boolean> = _busy
    val syncStatus: StateFlow<SyncStatus> = locator.syncStatusHolder.status

    private val _pendingDriveConsent = MutableSharedFlow<IntentSender>()
    val pendingDriveConsent: SharedFlow<IntentSender> = _pendingDriveConsent

    private val messages get() = locator.userMessages

    fun syncNow() = viewModelScope.launch { locator.requestSync() }

    fun beginSignIn(activity: Activity) = viewModelScope.launch {
        locator.authManager.beginSignIn(activity).onSuccess { step ->
            when (step) {
                is SignInStep.Complete -> {
                    messages.post("Signed in as ${step.email}.")
                    postNotice()
                    locator.requestSync()
                }
                is SignInStep.NeedsDriveConsent -> _pendingDriveConsent.emit(step.intentSender)
            }
        }.onFailure { messages.post("Sign-in failed: ${it.message}") }
    }

    private suspend fun postNotice() {
        locator.authManager.takeNotice()?.let { messages.post(it) }
    }

    fun completeDriveConsent(data: Intent?) = viewModelScope.launch {
        locator.authManager.completeDriveConsent(data).onSuccess { step ->
            messages.post("Signed in as ${step.email}.")
            postNotice()
            locator.requestSync()
        }.onFailure { messages.post("Couldn't finish connecting Drive: ${it.message}") }
    }

    // ---- Email sign-in ----

    private fun emailCall(block: suspend () -> Result<String>, onSuccess: () -> Unit = {}) = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try {
            block().onSuccess { message ->
                messages.post(message)
                onSuccess()
            }.onFailure { messages.post(it.message ?: "Something went wrong. Try again.") }
        } finally {
            _busy.value = false
        }
    }

    fun createEmailAccount(name: String, email: String, password: String, onSuccess: () -> Unit) = emailCall({
        locator.authManager.createEmailAccount(name, email, password).map { info ->
            if (info.emailVerified) "Password added. You can sign in with ${info.email} on any phone."
            else "Account created. We emailed a link to ${info.email}: open it to confirm your address."
        }
    }, onSuccess)

    fun signInWithEmail(email: String, password: String, onSuccess: () -> Unit) = emailCall({
        locator.authManager.signInWithEmail(email, password).map { "Signed in as ${it.email}." }
    }, onSuccess)

    fun addPassword(password: String, onSuccess: () -> Unit) = emailCall({
        locator.authManager.addPassword(password).map { "Password added. You can also sign in with ${it.email} and this password." }
    }, onSuccess)

    fun sendPasswordReset(email: String) = emailCall({
        locator.authManager.sendPasswordReset(email)
            .map { "If there's an account for that email, a link to set a new password is on its way." }
    })

    fun resendVerificationEmail() = emailCall({
        locator.authManager.resendVerificationEmail().map { "Sent. Check your inbox (and spam folder)." }
    })

    fun checkEmailVerified() = emailCall({
        locator.authManager.checkEmailVerified().map { verified ->
            if (verified) "Email confirmed. Thanks!" else "Not confirmed yet. Open the link in the email, then tap this again."
        }
    })

    // ---- Backup places ----

    fun disconnectDrive() = viewModelScope.launch {
        locator.authManager.disconnectDrive()
        messages.post("Google Drive disconnected. What's already in Drive stays there.")
    }

    fun connectSyncFile(uri: Uri) = viewModelScope.launch {
        locator.fileSyncStore.connect(uri)
            .onSuccess {
                messages.post("Syncing to ${it.name}.")
                locator.requestSync()
            }
            .onFailure { messages.post(it.message ?: "Couldn't use that file.") }
    }

    fun disconnectSyncFile() = viewModelScope.launch {
        locator.fileSyncStore.disconnect()
        messages.post("Stopped syncing to the file. The file itself is still there.")
    }

    // ---- Delete account ----

    private val deleter by lazy { AccountDeleter(locator.authManager, locator.garageCloud) }

    private val _deletion = MutableStateFlow<AccountDeletionState>(AccountDeletionState.Idle)
    /** The Delete account dialog: closed, checking garages, showing the plan, or deleting. */
    val deletion: StateFlow<AccountDeletionState> = _deletion

    /** Works out what happens to each garage, then opens the confirm dialog. Deletes nothing. */
    fun startDeleteAccount() = viewModelScope.launch {
        if (_deletion.value != AccountDeletionState.Idle) return@launch
        _deletion.value = AccountDeletionState.Checking
        deleter.plan()
            .onSuccess { _deletion.value = AccountDeletionState.Confirm(it) }
            .onFailure {
                _deletion.value = AccountDeletionState.Idle
                messages.post("Couldn't check your garages: ${it.message ?: "try again."}")
            }
    }

    fun confirmDeleteAccount(activity: Activity, password: String?) = viewModelScope.launch {
        val confirm = _deletion.value as? AccountDeletionState.Confirm ?: return@launch
        _deletion.value = AccountDeletionState.Deleting(confirm.plan)
        deleter.deleteAccount(activity, password)
            .onSuccess {
                _deletion.value = AccountDeletionState.Idle
                messages.post("Your Garage Log account is deleted. Your records are still on this phone.")
            }
            .onFailure {
                // Every step can be repeated, so the dialog stays open for another try.
                _deletion.value = AccountDeletionState.Confirm(confirm.plan, error = it.message ?: "Something went wrong. Try again.")
            }
    }

    fun cancelDeleteAccount() {
        if (_deletion.value !is AccountDeletionState.Deleting) _deletion.value = AccountDeletionState.Idle
    }

    fun signOut() = viewModelScope.launch {
        locator.authManager.signOut()
        messages.post("Signed out.")
    }

    fun exportBackup(output: OutputStream) = viewModelScope.launch {
        runCatching { locator.backupManager.exportToStream(output) }
            .onSuccess { messages.post("Backup exported.") }
            .onFailure { messages.post("Export failed: ${it.message}") }
    }

    fun importBackup(input: InputStream) = viewModelScope.launch {
        val result = locator.backupManager.importFromStream(input)
        messages.post(if (result.isSuccess) "Backup imported." else "Could not read that file: ${result.exceptionOrNull()?.message}")
        if (result.isSuccess) locator.requestSync()
    }

    fun resetToSample() = viewModelScope.launch {
        locator.backupManager.resetToSample()
        locator.aiRepository.deleteAll()
        messages.post("Reset to sample data.")
        locator.requestSync()
    }

    fun saveNotificationPrefs(context: Context, prefs: NotificationPrefsEntity) = viewModelScope.launch {
        val stamped = prefs.copy(updatedAt = System.currentTimeMillis())
        locator.notificationPrefsRepository.upsert(stamped)
        MileageReminderScheduler.reschedule(context.applicationContext, stamped)
        locator.requestSync()
    }

    companion object {
        val Factory = viewModelFactory { initializer { AccountViewModel(locator()) } }
    }
}

sealed interface AccountDeletionState {
    data object Idle : AccountDeletionState
    data object Checking : AccountDeletionState
    data class Confirm(val plan: AccountDeletionPlan, val error: String? = null) : AccountDeletionState
    data class Deleting(val plan: AccountDeletionPlan) : AccountDeletionState
}
