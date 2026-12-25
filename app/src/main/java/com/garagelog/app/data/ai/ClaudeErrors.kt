package com.garagelog.app.data.ai

import kotlinx.serialization.Serializable

/** A web page Bob consulted while answering, surfaced so answers are checkable. */
@Serializable
data class ClaudeSource(val title: String, val url: String)

enum class ClaudeErrorKind { NoGarage, Auth, Billing, Permission, AgentNotFound, RateLimit, Overloaded, Network, Timeout, Other }

class ClaudeException(
    val kind: ClaudeErrorKind,
    message: String,
    /** The HTTP status, when the failure was an error response rather than a dropped connection. */
    val status: Int? = null,
    /** The message is Bob's own reply (he declined to do it), not a failure — shown as his words. */
    val fromAssistant: Boolean = false,
) : Exception(message) {
    /** Phrased for a person looking at their truck, not a stack trace, and saying what to do. */
    val userMessage: String
        get() = when (kind) {
            ClaudeErrorKind.NoGarage -> "$ASSISTANT_NAME works through a shared garage. Settings shows how to set one up."
            // The server's own key, credit or agent: nothing the person can fix, so don't send them looking.
            ClaudeErrorKind.Auth, ClaudeErrorKind.Billing, ClaudeErrorKind.Permission, ClaudeErrorKind.AgentNotFound ->
                "$ASSISTANT_NAME isn't available right now. The problem is on our side, not yours. Please try again later."
            ClaudeErrorKind.RateLimit -> "$ASSISTANT_NAME is busy. Wait a minute and try again."
            ClaudeErrorKind.Overloaded -> "$ASSISTANT_NAME is overloaded right now. Try again shortly."
            ClaudeErrorKind.Network -> "Couldn't reach $ASSISTANT_NAME. Check your connection."
            ClaudeErrorKind.Timeout -> "That took longer than $ASSISTANT_NAME is allowed. Try again."
            ClaudeErrorKind.Other -> message ?: "Something went wrong talking to $ASSISTANT_NAME."
        }

    companion object {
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
