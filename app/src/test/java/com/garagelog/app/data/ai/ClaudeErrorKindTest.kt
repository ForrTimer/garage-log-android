package com.garagelog.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeErrorKindTest {

    @Test
    fun `out of credit is billing however it arrives`() {
        assertEquals(ClaudeErrorKind.Billing, ClaudeException.kindFor(402, "billing_error", null))
        assertEquals(
            ClaudeErrorKind.Billing,
            ClaudeException.kindFor(400, "invalid_request_error", "Your credit balance is too low to access the Anthropic API."),
        )
        // A session.error event has no HTTP status.
        assertEquals(ClaudeErrorKind.Billing, ClaudeException.kindFor(null, "billing_error", "Billing problem"))
    }

    @Test
    fun `key problems are told apart`() {
        assertEquals(ClaudeErrorKind.Auth, ClaudeException.kindFor(401, "authentication_error", "invalid x-api-key"))
        assertEquals(ClaudeErrorKind.Permission, ClaudeException.kindFor(403, "permission_error", null))
    }

    @Test
    fun `busy and failing servers are worth retrying`() {
        assertEquals(ClaudeErrorKind.RateLimit, ClaudeException.kindFor(429, null, null))
        assertEquals(ClaudeErrorKind.Overloaded, ClaudeException.kindFor(529, null, null))
        assertEquals(ClaudeErrorKind.Overloaded, ClaudeException.kindFor(null, "overloaded_error", null))
    }

    @Test
    fun `anything else keeps the API's own words`() {
        assertEquals(ClaudeErrorKind.Other, ClaudeException.kindFor(400, "invalid_request_error", "messages: bad"))
        assertEquals("messages: bad", ClaudeException(ClaudeErrorKind.Other, "messages: bad").userMessage)
    }

    @Test
    fun `key messages say where to fix it`() {
        assertTrue("Claude Console" in ClaudeException(ClaudeErrorKind.Auth, "x").userMessage)
        assertTrue("credit" in ClaudeException(ClaudeErrorKind.Billing, "x").userMessage)
    }
}
