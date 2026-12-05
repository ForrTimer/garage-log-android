package com.garagelog.app.data.ai

import kotlinx.serialization.Serializable

/** A web page Bob consulted while answering, surfaced so answers are checkable. */
@Serializable
data class ClaudeSource(val title: String, val url: String)

enum class ClaudeErrorKind { NoApiKey, Auth, Billing, Permission, AgentNotFound, RateLimit, Overloaded, Network, Timeout, Other }

class ClaudeException(
    val kind: ClaudeErrorKind,
    message: String,
    /** The HTTP status, when the failure was an error response rather than a dropped connection. */
    val status: Int? = null,
    /** The message is Bob's own reply (he declined to do it), not a failure — shown as his words. */
    val fromAssistant: Boolean = false,
    /** Went through the shared garage's server, so a key problem is the garage's key, not this phone's. */
    val viaGarage: Boolean = false,
) : Exception(message) {
    /**
     * Phrased for a person looking at their truck, not a stack trace, and saying what to do. The
     * key problems name the Claude Console, since none of them can be fixed inside the app.
     */
    val userMessage: String
        get() = when {
            viaGarage && kind in GARAGE_KEY_KINDS -> when (kind) {
                ClaudeErrorKind.Billing -> "The garage's Claude account is out of credit. A garage admin needs to add credit " +
                    "in the Claude Console (Settings → Billing), then try again."
                else -> "The garage's Claude key was turned down. It has probably expired, been deleted, or come from a " +
                    "different Claude Console workspace than $ASSISTANT_NAME. A garage admin needs to set a new one on the server."
            }
            else -> byKind
        }

    private val byKind: String
        get() = when (kind) {
            ClaudeErrorKind.NoApiKey -> "No API key set. Add one in Settings → $ASSISTANT_NAME."
            ClaudeErrorKind.Auth -> "Your API key was turned down. It has probably expired or been deleted. " +
                "Make a new one (or extend its expiry date) in the Claude Console, then paste it in Settings → $ASSISTANT_NAME."
            ClaudeErrorKind.Billing -> "Your Claude account is out of credit. Add credit in the Claude Console " +
                "(Settings → Billing), or turn on auto-reload, then try again."
            ClaudeErrorKind.Permission -> "Your API key isn't allowed to use $ASSISTANT_NAME. It has to come from the " +
                "same Claude Console workspace $ASSISTANT_NAME was set up in."
            ClaudeErrorKind.AgentNotFound -> "$ASSISTANT_NAME wasn't found for this API key. The key has to come from the " +
                "same Claude Console workspace $ASSISTANT_NAME was set up in."
            ClaudeErrorKind.RateLimit -> "Too many requests to $ASSISTANT_NAME at once. Wait a minute and try again."
            ClaudeErrorKind.Overloaded -> "$ASSISTANT_NAME is overloaded right now. Try again shortly."
            ClaudeErrorKind.Network -> "Couldn't reach $ASSISTANT_NAME. Check your connection."
            ClaudeErrorKind.Timeout -> "That took longer than $ASSISTANT_NAME is allowed. Try again."
            ClaudeErrorKind.Other -> message ?: "Something went wrong talking to $ASSISTANT_NAME."
        }

    companion object {
        private val GARAGE_KEY_KINDS = setOf(ClaudeErrorKind.Auth, ClaudeErrorKind.Billing, ClaudeErrorKind.Permission, ClaudeErrorKind.AgentNotFound)

        /**
         * Sorts an API error into a kind, from whatever is known: the HTTP status (absent for a
         * `session.error` event), the error's `type`, and its message. Running out of credit can
         * come back as a 402 `billing_error` or as a 400 whose message mentions the credit
         * balance, so the message is checked too.
         */
        fun kindFor(status: Int?, type: String?, message: String?): ClaudeErrorKind {
            val text = message.orEmpty().lowercase()
            return when {
                status == 402 || type == "billing_error" || "credit balance" in text -> ClaudeErrorKind.Billing
                status == 401 || type == "authentication_error" -> ClaudeErrorKind.Auth
                status == 403 || type == "permission_error" -> ClaudeErrorKind.Permission
                status == 429 || type == "rate_limit_error" -> ClaudeErrorKind.RateLimit
                (status != null && status in 500..599) || type == "overloaded_error" || type == "api_error" -> ClaudeErrorKind.Overloaded
                else -> ClaudeErrorKind.Other
            }
        }
    }
}
