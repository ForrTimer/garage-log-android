package com.garagelog.app.data.auth

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.core.content.edit
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.garagelog.app.BuildConfig
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.userProfileChangeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** Who is signed in to Firebase (shared garages), and how they can sign in. Separate from Drive. */
data class AccountInfo(
    val email: String,
    val displayName: String?,
    /** Firebase provider ids: "google.com", "password". */
    val providers: Set<String>,
    val emailVerified: Boolean,
) {
    val hasGoogle get() = GOOGLE_PROVIDER in providers
    val hasPassword get() = PASSWORD_PROVIDER in providers
    /** Only a password-only account can be unverified in a way that matters: Google vouches for its emails. */
    val needsEmailVerification get() = hasPassword && !hasGoogle && !emailVerified

    companion object {
        const val GOOGLE_PROVIDER = "google.com"
        const val PASSWORD_PROVIDER = "password"
    }
}

/** A Firebase Auth failure already put into words for the person (see [EmailAuthRules.messageFor]). */
class AccountException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed class SignInStep {
    data class Complete(val email: String) : SignInStep()
    data class NeedsDriveConsent(val intentSender: IntentSender) : SignInStep()
}

/**
 * Two kinds of sign-in live here. The Garage Log account (Firebase: who this person is, for shared
 * garages) can be Google, email + password, or both linked on one Firebase user. Google Drive
 * backup is a separate connection that only Google can provide. The rule that keeps one person
 * from becoming two Firebase users: while someone is signed in, a new sign-in method is *linked*
 * to their account, never signed in on its own.
 *
 * The Google side wraps two distinct flows that are easy to conflate: (1) identity sign-in via
 * Credential Manager (who is this) and (2) authorization for the Drive appdata scope via
 * the Identity Authorization Client (can this app touch this person's Drive). Both are
 * needed — sign-in alone doesn't grant Drive access.
 */
class AuthManager(context: Context) {
    private val appContext = context.applicationContext
    private val credentialManager = CredentialManager.create(appContext)
    private val authorizationClient = Identity.getAuthorizationClient(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val auth get() = FirebaseAuth.getInstance()

    /** The Google account Drive backup uses (null = Drive not connected). Not the Firebase account. */
    private val _signedInEmail = MutableStateFlow(prefs.getString(KEY_EMAIL, null))
    val signedInEmail: StateFlow<String?> = _signedInEmail.asStateFlow()

    private val _account = MutableStateFlow(auth.currentUser?.toAccountInfo())
    /** The Garage Log (Firebase) account, or null when signed out of it. Drive can be connected either way. */
    val account: StateFlow<AccountInfo?> = _account.asStateFlow()

    init {
        // Fires on sign-in and sign-out; linking and profile changes call refreshAccount() themselves.
        auth.addAuthStateListener { refreshAccount() }
    }

    /** Something worth telling the person that didn't stop sign-in (e.g. Google couldn't be linked). */
    @Volatile private var pendingNotice: String? = null

    fun takeNotice(): String? = pendingNotice.also { pendingNotice = null }

    @Volatile private var pendingEmail: String? = null
    @Volatile private var cachedAccessToken: String? = null
    @Volatile private var cachedTokenExpiryMillis: Long = 0L

    /** Starts Google sign-in + Drive. May finish immediately, or may need [completeDriveConsent] after a consent screen. */
    suspend fun beginSignIn(activity: Activity): Result<SignInStep> = runCatching {
        val idTokenCredential = pickGoogleAccount(activity)
        pendingEmail = idTokenCredential.email
        pendingNotice = null
        // Same Google account, same token: sign in to Firebase too (or link Google to the email
        // account already signed in), so a shared garage works without a second prompt. Best
        // effort — Drive sync doesn't depend on it, so a failure becomes a notice, not an error.
        runCatching { firebaseSignIn(idTokenCredential.idToken) }
            .onFailure { pendingNotice = friendly(it).message }
        requestDriveAuthorization()
    }

    /**
     * Signs in to Firebase for shared garages, showing Google's account picker if needed. The ID
     * token's audience is the Drive project's web client (GOOGLE_WEB_CLIENT_ID); Firebase accepts it
     * because that client is safelisted in the Firebase project's Google provider — Firebase couldn't
     * mint its own Android client, since this package + SHA-1 already belongs to the Drive project.
     * Someone already signed in with email keeps that account; it must have a confirmed email.
     */
    suspend fun signInToFirebase(activity: Activity): Result<FirebaseUser> = runCatching {
        val user = auth.currentUser ?: firebaseSignIn(pickGoogleAccount(activity).idToken)
        requireVerifiedEmail(user)
        user
    }

    /**
     * Invitations are keyed by email, so a garage must never trust an email nobody proved they own
     * (firestore.rules checks email_verified too). Google accounts are verified by Google.
     */
    private suspend fun requireVerifiedEmail(user: FirebaseUser) {
        if (user.isEmailVerified) return
        runCatching { user.reload().await() }
        val fresh = auth.currentUser ?: user
        refreshAccount()
        if (!fresh.isEmailVerified) {
            throw AccountException(
                "Confirm your email first: open the link we sent to ${fresh.email}, then try again. " +
                    "(Settings → Account can send it again.)",
            )
        }
        // The ID token still says email_verified = false until it's refreshed.
        runCatching { fresh.getIdToken(true).await() }
    }

    /**
     * Google's account picker, for an ID token. The two failures a person can cause get plain
     * words instead of Credential Manager's: no Google account on the phone, and backing out.
     */
    private suspend fun pickGoogleAccount(activity: Activity): GoogleIdTokenCredential {
        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val response = try {
            credentialManager.getCredential(activity, request)
        } catch (e: NoCredentialException) {
            throw IllegalStateException("No Google account on this phone. Add one in Android Settings, then try again.", e)
        } catch (e: GetCredentialCancellationException) {
            throw IllegalStateException("Sign-in cancelled.", e)
        }
        val credential = response.credential as? CustomCredential
            ?: error("Google didn't return an account.")
        return GoogleIdTokenCredential.createFrom(credential.data)
    }

    /**
     * Google into Firebase. Signed out: sign in with Google. Already signed in (say with email):
     * link Google to that account instead of switching to a second user. If that Google account
     * already has its own Garage Log account, stay on the current one and say so: Drive still
     * connects, since Drive backup belongs to the phone, not the Firebase account.
     */
    private suspend fun firebaseSignIn(idToken: String): FirebaseUser {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        val current = auth.currentUser
        if (current != null) {
            if (current.providerData.none { it.providerId == AccountInfo.GOOGLE_PROVIDER }) {
                try {
                    current.linkWithCredential(credential).await()
                    refreshAccount()
                } catch (e: FirebaseAuthUserCollisionException) {
                    pendingNotice = "That Google account already has its own Garage Log account, so it wasn't " +
                        "added to ${current.email}. Drive backup still works."
                }
            }
            return current
        }
        val result = try {
            auth.signInWithCredential(credential).await()
        } catch (e: FirebaseAuthUserCollisionException) {
            // Only when "one account per email" meets an email that has a password and Google
            // isn't that email's own provider (e.g. a work address on Google Workspace).
            throw AccountException(
                "This email already has a Garage Log password. Sign in with your email and password first, " +
                    "then Connect Google Drive: Google will be added to the same account.",
                e,
            )
        }
        return requireNotNull(result.user) { "Firebase sign-in returned no user." }
    }

    // ---- Email + password -------------------------------------------------------------------

    /** Creates an email + password account and sends the "confirm your email" link. */
    suspend fun createEmailAccount(name: String, email: String, password: String): Result<AccountInfo> = runCatching {
        EmailAuthRules.emailProblem(email)?.let { throw AccountException(it) }
        EmailAuthRules.newPasswordProblem(password)?.let { throw AccountException(it) }
        val cleanEmail = EmailAuthRules.normalizeEmail(email)
        val user = authCall {
            val current = auth.currentUser
            if (current != null) {
                // Signed in already (with Google): this is "add a password", same account.
                current.linkWithCredential(EmailAuthProvider.getCredential(cleanEmail, password)).await()
                current
            } else {
                requireNotNull(auth.createUserWithEmailAndPassword(cleanEmail, password).await().user)
            }
        }
        if (name.isNotBlank() && user.displayName.isNullOrBlank()) {
            runCatching { user.updateProfile(userProfileChangeRequest { displayName = name.trim() }).await() }
        }
        if (!user.isEmailVerified) runCatching { user.sendEmailVerification().await() }
        refreshAccount()
        requireNotNull(account.value)
    }

    suspend fun signInWithEmail(email: String, password: String): Result<AccountInfo> = runCatching {
        EmailAuthRules.emailProblem(email)?.let { throw AccountException(it) }
        if (password.isEmpty()) throw AccountException("Enter your password.")
        val cleanEmail = EmailAuthRules.normalizeEmail(email)
        val current = auth.currentUser
        if (current != null && !current.email.equals(cleanEmail, ignoreCase = true)) {
            throw AccountException("You're signed in as ${current.email}. Sign out first to use another account.")
        }
        authCall { auth.signInWithEmailAndPassword(cleanEmail, password).await() }
        refreshAccount()
        requireNotNull(account.value)
    }

    /** Lets a Google account also sign in with its email and a password (handy on a phone without Google). */
    suspend fun addPassword(password: String): Result<AccountInfo> = runCatching {
        val user = auth.currentUser ?: throw AccountException("Sign in first.")
        val email = user.email ?: throw AccountException("This account has no email address to pair a password with.")
        EmailAuthRules.newPasswordProblem(password)?.let { throw AccountException(it) }
        authCall { user.linkWithCredential(EmailAuthProvider.getCredential(email, password)).await() }
        refreshAccount()
        requireNotNull(account.value)
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        EmailAuthRules.emailProblem(email)?.let { throw AccountException(it) }
        authCall { auth.sendPasswordResetEmail(EmailAuthRules.normalizeEmail(email)).await() }
        Unit
    }

    suspend fun resendVerificationEmail(): Result<Unit> = runCatching {
        val user = auth.currentUser ?: throw AccountException("Sign in first.")
        authCall { user.sendEmailVerification().await() }
        Unit
    }

    /** After the person taps the link in their email: true once Firebase sees it. */
    suspend fun checkEmailVerified(): Result<Boolean> = runCatching {
        val user = auth.currentUser ?: throw AccountException("Sign in first.")
        authCall { user.reload().await() }
        val verified = auth.currentUser?.isEmailVerified == true
        if (verified) runCatching { auth.currentUser?.getIdToken(true)?.await() }
        refreshAccount()
        verified
    }

    private inline fun <T> authCall(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw friendly(e)
    }

    private fun friendly(e: Throwable): Throwable = when (e) {
        is AccountException -> e
        is FirebaseAuthException -> AccountException(EmailAuthRules.messageFor(e.errorCode, e.message), e)
        is FirebaseTooManyRequestsException -> AccountException(EmailAuthRules.messageFor("ERROR_TOO_MANY_REQUESTS", null), e)
        is FirebaseNetworkException -> AccountException(EmailAuthRules.messageFor("ERROR_NETWORK_REQUEST_FAILED", null), e)
        else -> e
    }

    private fun refreshAccount() {
        _account.value = auth.currentUser?.toAccountInfo()
    }

    private fun FirebaseUser.toAccountInfo(): AccountInfo? {
        if (isAnonymous) return null
        return AccountInfo(
            email = email.orEmpty(),
            displayName = displayName,
            providers = providerData.map { it.providerId }.filter { it != "firebase" }.toSet(),
            emailVerified = isEmailVerified,
        )
    }

    // ---- Google Drive ------------------------------------------------------------------------

    /** Call from the launcher callback after resolving a [SignInStep.NeedsDriveConsent] intent sender. */
    suspend fun completeDriveConsent(data: Intent?): Result<SignInStep.Complete> = runCatching {
        requireNotNull(data) { "No consent result returned." }
        val result = authorizationClient.getAuthorizationResultFromIntent(data)
        val email = requireNotNull(pendingEmail) { "Missing pending sign-in email." }
        onAuthorized(email, requireNotNull(result.accessToken) { "Drive access was not granted." })
        SignInStep.Complete(email)
    }

    private suspend fun requestDriveAuthorization(): SignInStep {
        val authRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
            .build()
        val result = authorizationClient.authorize(authRequest).await()
        return if (result.hasResolution()) {
            SignInStep.NeedsDriveConsent(requireNotNull(result.pendingIntent).intentSender)
        } else {
            val email = requireNotNull(pendingEmail)
            onAuthorized(email, requireNotNull(result.accessToken) { "Drive access was not granted." })
            SignInStep.Complete(email)
        }
    }

    private fun onAuthorized(email: String, accessToken: String) {
        cachedAccessToken = accessToken
        cachedTokenExpiryMillis = System.currentTimeMillis() + TOKEN_LIFETIME_MILLIS
        _signedInEmail.value = email
        prefs.edit { putString(KEY_EMAIL, email) }
    }

    /** Returns a Drive-scoped access token, silently refreshing if the cached one's stale. Null if signed out. */
    suspend fun getValidAccessToken(): String? {
        if (signedInEmail.value == null) return null
        cachedAccessToken?.let { token ->
            if (System.currentTimeMillis() < cachedTokenExpiryMillis) return token
        }
        return runCatching {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                .build()
            val result = authorizationClient.authorize(authRequest).await()
            // Already-granted scopes refresh silently (no resolution needed); if this ever DOES need
            // a resolution again, that means access was revoked externally — sync just skips this round
            // and the owner will need to sign in again from Settings.
            if (result.hasResolution()) return null
            val token = requireNotNull(result.accessToken)
            cachedAccessToken = token
            cachedTokenExpiryMillis = System.currentTimeMillis() + TOKEN_LIFETIME_MILLIS
            token
        }.getOrNull()
    }

    /** Stops Drive backup on this phone without signing out of the Garage Log account. */
    fun disconnectDrive() {
        cachedAccessToken = null
        cachedTokenExpiryMillis = 0L
        pendingEmail = null
        _signedInEmail.value = null
        prefs.edit { remove(KEY_EMAIL) }
    }

    // ---- Account deletion (see AccountDeleter) -------------------------------------------------

    /**
     * Proves it's still this person before something Firebase treats as sensitive. Firebase wants a
     * sign-in from the last few minutes; anything older gets Google's picker again, or [password]
     * for an account without Google. A different Google account than the signed-in one fails.
     */
    suspend fun reauthenticate(activity: Activity, password: String?, force: Boolean = false) {
        val user = auth.currentUser ?: throw AccountException("Sign in first.")
        val recent = AccountDeletionRules.signedInRecently(user.metadata?.lastSignInTimestamp, System.currentTimeMillis())
        if (recent && !force) return
        val info = account.value ?: throw AccountException("Sign in first.")
        val credential = when {
            info.hasPassword && !password.isNullOrEmpty() ->
                EmailAuthProvider.getCredential(user.email ?: throw AccountException("This account has no email."), password)
            info.hasGoogle -> GoogleAuthProvider.getCredential(pickGoogleAccount(activity).idToken, null)
            else -> throw AccountException("Enter your password to confirm it's you.")
        }
        authCall { user.reauthenticate(credential).await() }
    }

    /**
     * Deletes the Firebase user. If Firebase still says the sign-in is too old
     * (ERROR_REQUIRES_RECENT_LOGIN), confirms once more and tries again.
     */
    suspend fun deleteSignedInUser(activity: Activity, password: String?) {
        val user = auth.currentUser ?: return
        try {
            user.delete().await()
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            reauthenticate(activity, password, force = true)
            authCall { (auth.currentUser ?: return).delete().await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw friendly(e)
        }
        refreshAccount()
    }

    /** After the account is gone: Drive access is revoked (not just forgotten) and everything signs out. */
    suspend fun signOutAfterAccountDeletion() {
        signedInEmail.value?.let { email ->
            runCatching {
                authorizationClient.revokeAccess(
                    RevokeAccessRequest.builder()
                        .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                        .setScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                        .build(),
                ).await()
            }
        }
        signOut()
    }

    suspend fun signOut() {
        disconnectDrive()
        auth.signOut()
        refreshAccount()
        runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
    }

    companion object {
        private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val PREFS_NAME = "garage_log_auth"
        private const val KEY_EMAIL = "signed_in_email"
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
        // Google access tokens last ~1h; refresh a bit early so a sync never starts with one about to expire.
        private const val TOKEN_LIFETIME_MILLIS = 50L * 60L * 1000L
    }
}
