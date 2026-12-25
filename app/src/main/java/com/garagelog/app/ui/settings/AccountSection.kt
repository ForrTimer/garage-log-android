package com.garagelog.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.AlertDialog
import com.garagelog.app.ui.components.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.garagelog.app.ui.components.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.garagelog.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.R
import com.garagelog.app.data.auth.AccountInfo
import com.garagelog.app.data.auth.EmailAuthRules
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.theme.garageColors

/** Who you are: Google, or email and password, linked into one Garage Log account. */
@Composable
fun AccountSection(modifier: Modifier = Modifier, account: AccountViewModel = viewModel(factory = AccountViewModel.Factory)) {
    val activity = LocalActivity.current
    val user by account.account.collectAsStateWithLifecycle()
    val busy by account.busy.collectAsStateWithLifecycle()

    GarageCard(modifier = modifier) {
        Text("Account", style = MaterialTheme.typography.titleMedium)
        val signedIn = user
        if (signedIn == null) {
            SignedOutAccount(account = account, busy = busy, onGoogle = { activity?.let { account.beginSignIn(it) } })
        } else {
            SignedInAccount(info = signedIn, account = account, busy = busy)
        }
    }
}

@Composable
private fun SignedOutAccount(account: AccountViewModel, busy: Boolean, onGoogle: () -> Unit) {
    var showEmail by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    // Not saveable on purpose: a password shouldn't outlive the screen in saved state.
    var password by androidx.compose.runtime.remember { mutableStateOf("") }

    Hint("Sign in to share a garage with family and keep your account when you change phones.")
    OutlinedButton(onClick = onGoogle, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Image(painterResource(R.drawable.ic_google_g), contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("Sign in with Google")
    }
    Hint("Google also turns on backup to your Google Drive.")

    if (!showEmail) {
        OutlinedButton(onClick = { showEmail = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Icon(Icons.Filled.Email, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Sign in with email")
        }
        return
    }

    Text(
        if (creating) "Create an account" else "Sign in with email",
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp),
    )
    if (creating) {
        AccountTextField("Your name (shown to people you share with)", name, { name = it }, ContentType.PersonFullName,
            capitalization = KeyboardCapitalization.Words)
    }
    AccountTextField("Email", email, { email = it.trim() }, ContentType.EmailAddress, keyboardType = KeyboardType.Email)
    PasswordField(
        label = if (creating) "Password (${EmailAuthRules.MIN_PASSWORD_LENGTH}+ characters)" else "Password",
        value = password,
        onValueChange = { password = it },
        contentType = if (creating) ContentType.NewPassword else ContentType.Password,
    )
    Button(
        onClick = {
            if (creating) account.createEmailAccount(name, email, password) { password = "" }
            else account.signInWithEmail(email, password) { password = "" }
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    ) { Text(if (creating) "Create account" else "Sign in") }
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { creating = !creating }, enabled = !busy) {
            Text(if (creating) "I have an account" else "New here? Create an account")
        }
        if (!creating) {
            TextButton(onClick = { account.sendPasswordReset(email) }, enabled = !busy) { Text("Forgot password?") }
        }
    }
}

@Composable
private fun SignedInAccount(info: AccountInfo, account: AccountViewModel, busy: Boolean) {
    var addingPassword by rememberSaveable { mutableStateOf(false) }
    var newPassword by androidx.compose.runtime.remember { mutableStateOf("") }
    val methods = info.providers.mapNotNull(EmailAuthRules::providerLabel).sorted().joinToString(" and ")

    Text(
        listOfNotNull(info.displayName?.takeIf { it.isNotBlank() }, info.email).joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (methods.isNotEmpty()) Hint("Signs in with $methods.")

    if (info.needsEmailVerification) {
        Text(
            "Confirm your email: we sent a link to ${info.email}. Shared garages need a confirmed email.",
            color = garageColors.alarmText,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            OutlinedButton(onClick = { account.checkEmailVerified() }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("I've confirmed it") }
            OutlinedButton(onClick = { account.resendVerificationEmail() }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Send again") }
        }
    }

    if (!info.hasPassword && info.email.isNotBlank()) {
        if (!addingPassword) {
            TextButton(onClick = { addingPassword = true }) { Text("Add a password") }
        } else {
            PasswordField(
                label = "New password (${EmailAuthRules.MIN_PASSWORD_LENGTH}+ characters)",
                value = newPassword,
                onValueChange = { newPassword = it },
                contentType = ContentType.NewPassword,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                OutlinedButton(onClick = { addingPassword = false; newPassword = "" }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                Button(
                    onClick = { account.addPassword(newPassword) { addingPassword = false; newPassword = "" } },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Add password") }
            }
        }
    }

    OutlinedButton(onClick = { account.signOut() }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text("Sign out") }

    val deletion by account.deletion.collectAsStateWithLifecycle()
    TextButton(
        onClick = { account.startDeleteAccount() },
        enabled = deletion == AccountDeletionState.Idle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (deletion == AccountDeletionState.Checking) "Checking your garages…" else "Delete account",
            color = MaterialTheme.colorScheme.error,
        )
    }
    DeleteAccountDialog(info = info, state = deletion, account = account)
}

/**
 * Says exactly what goes and what stays before anything is deleted: the account and its online
 * data go, each garage's fate is spelled out, and the records on this phone stay.
 */
@Composable
private fun DeleteAccountDialog(info: AccountInfo, state: AccountDeletionState, account: AccountViewModel) {
    val plan = when (state) {
        is AccountDeletionState.Confirm -> state.plan
        is AccountDeletionState.Deleting -> state.plan
        else -> return
    }
    val activity = LocalActivity.current
    val deleting = state is AccountDeletionState.Deleting
    val error = (state as? AccountDeletionState.Confirm)?.error
    // Google accounts confirm with Google's picker; an email-only account needs its password.
    val needsPassword = info.hasPassword && !info.hasGoogle
    var password by androidx.compose.runtime.remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!deleting) account.cancelDeleteAccount() },
        title = { Text(if (plan.canDelete) "Delete your Garage Log account?" else "One thing first") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                val blocked = plan.blockedMessage()
                if (blocked != null) {
                    Text(blocked, style = MaterialTheme.typography.bodyMedium)
                    return@Column
                }
                DialogPara("This deletes your account (${info.email}) and what it keeps online: your sign-in, your garage list and your reminder settings.")
                plan.summaryLines().forEach { DialogPara("• $it") }
                DialogPara(
                    "Stays on this phone: every vehicle, log, issue and photo in the app. Uninstall Garage Log to remove them too.",
                    bold = true,
                )
                DialogPara("A Google Drive backup stays in your Drive (Drive → Settings → Manage apps → Garage Log to remove it). A sync file stays where you saved it.")
                DialogPara("Garage Log Plus isn't cancelled by this. Cancel it first in the Play Store → Payments & subscriptions.")
                DialogPara("This can't be undone.")
                if (needsPassword) {
                    PasswordField(
                        label = "Your password, to confirm it's you",
                        value = password,
                        onValueChange = { password = it },
                        contentType = ContentType.Password,
                    )
                } else {
                    DialogPara("Google may ask you to choose your account again to confirm it's you.")
                }
                if (deleting) DialogPara("Deleting…")
                if (error != null) {
                    Text(error, color = garageColors.alarmText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            if (plan.canDelete) {
                TextButton(
                    onClick = { activity?.let { account.confirmDeleteAccount(it, password.takeIf { needsPassword }) } },
                    enabled = !deleting && (!needsPassword || password.isNotEmpty()),
                ) { Text("Delete account", color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            TextButton(onClick = { account.cancelDeleteAccount() }, enabled = !deleting) {
                Text(if (plan.canDelete) "Cancel" else "OK")
            }
        },
    )
}

@Composable
private fun DialogPara(text: String, bold: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun AccountTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    contentType: ContentType,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = capitalization, autoCorrectEnabled = false),
        // Lets the person's password manager fill (and offer to save) these.
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).semantics { this.contentType = contentType },
    )
}

@Composable
private fun PasswordField(label: String, value: String, onValueChange: (String) -> Unit, contentType: ContentType) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Hide" else "Show") } },
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).semantics { this.contentType = contentType },
    )
}
