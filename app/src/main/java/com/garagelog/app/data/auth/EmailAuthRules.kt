package com.garagelog.app.data.auth

/**
 * The plain-Kotlin half of email sign-in: input checks before anything goes to Firebase, and
 * Firebase's error codes in words a car owner can act on. Kept free of Android and Firebase
 * types so it's unit-tested on the JVM.
 */
object EmailAuthRules {
    /** Firebase's own minimum is 6; 8 is the floor we ask for. */
    const val MIN_PASSWORD_LENGTH = 8

    private val emailShape = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    fun normalizeEmail(raw: String): String = raw.trim()

    /** Null when fine, else what to fix. */
    fun emailProblem(raw: String): String? {
        val email = normalizeEmail(raw)
        return when {
            email.isEmpty() -> "Enter your email address."
            !emailShape.matches(email) -> "That doesn't look like an email address."
            else -> null
        }
    }

    /** Null when fine, else what to fix. Only checked when creating a password, not when signing in. */
    fun newPasswordProblem(password: String): String? = when {
        password.length < MIN_PASSWORD_LENGTH -> "Use at least $MIN_PASSWORD_LENGTH characters for your password."
        password.isBlank() -> "Your password can't be only spaces."
        else -> null
    }

    /**
     * Firebase Auth's error codes (FirebaseAuthException.errorCode) to sentences. With email
     * enumeration protection on (the default for new projects), a wrong password and an unknown
     * email both arrive as ERROR_INVALID_CREDENTIAL, so that message has to cover both, and the
     * Google hint covers the person who signed up with Google and is now trying a password.
     */
    fun messageFor(errorCode: String?, fallback: String?): String = when (errorCode) {
        "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND", "ERROR_INVALID_LOGIN_CREDENTIALS" ->
            "Wrong email or password. If you first signed up with Google, use Sign in with Google instead, " +
                "or tap Forgot password to set one."
        "ERROR_INVALID_EMAIL" -> "That doesn't look like an email address."
        "ERROR_WEAK_PASSWORD" -> "That password is too easy to guess. Try a longer one."
        "ERROR_EMAIL_ALREADY_IN_USE" ->
            "There's already a Garage Log account for that email. Sign in instead (with Google, if that's " +
                "how you signed up), or tap Forgot password."
        "ERROR_CREDENTIAL_ALREADY_IN_USE", "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
            "That sign-in already belongs to a different Garage Log account, so it can't be added to this one."
        "ERROR_PROVIDER_ALREADY_LINKED" -> "That sign-in is already part of your account."
        "ERROR_REQUIRES_RECENT_LOGIN" -> "For your security, sign out and back in, then try that again."
        "ERROR_USER_MISMATCH" -> "That's a different account from the one you're signed in with. Pick the same one."
        "ERROR_USER_DISABLED" -> "This account has been turned off. Contact support."
        "ERROR_OPERATION_NOT_ALLOWED" ->
            "Email sign-in isn't switched on for Garage Log yet. Use Sign in with Google for now."
        "ERROR_TOO_MANY_REQUESTS" -> "Too many tries. Wait a few minutes, then try again."
        "ERROR_NETWORK_REQUEST_FAILED" -> "No connection. Check your internet and try again."
        else -> fallback?.takeIf { it.isNotBlank() } ?: "Something went wrong. Try again."
    }

    /** Firebase provider ids to the words Settings shows. */
    fun providerLabel(providerId: String): String? = when (providerId) {
        "google.com" -> "Google"
        "password" -> "email & password"
        else -> null
    }
}
