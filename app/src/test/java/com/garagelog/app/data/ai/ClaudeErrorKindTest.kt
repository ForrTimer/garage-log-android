package com.garagelog.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `server-side problems don't send the person looking for a key`() {
        listOf(ClaudeErrorKind.Auth, ClaudeErrorKind.Billing, ClaudeErrorKind.Permission, ClaudeErrorKind.AgentNotFound).forEach { kind ->
            val message = ClaudeException(kind, "invalid x-api-key").userMessage
            assertTrue("on our side" in message)
            assertFalse("key" in message)
        }
    }
}
