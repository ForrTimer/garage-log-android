package com.garagelog.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAuthRulesTest {

    @Test
    fun `ordinary emails pass, with surrounding spaces trimmed`() {
        assertNull(EmailAuthRules.emailProblem("pat@example.com"))
        assertNull(EmailAuthRules.emailProblem("  pat.smith+cars@mail.co.uk "))
        assertEquals("pat@example.com", EmailAuthRules.normalizeEmail("  pat@example.com "))
    }

    @Test
    fun `blank and malformed emails are caught before Firebase`() {
        assertEquals("Enter your email address.", EmailAuthRules.emailProblem("   "))
        assertNotNull(EmailAuthRules.emailProblem("pat"))
        assertNotNull(EmailAuthRules.emailProblem("pat@example"))
        assertNotNull(EmailAuthRules.emailProblem("pat @example.com"))
        assertNotNull(EmailAuthRules.emailProblem("pat@@example.com"))
    }

    @Test
    fun `new passwords need the minimum length`() {
        assertNotNull(EmailAuthRules.newPasswordProblem("short"))
        assertNotNull(EmailAuthRules.newPasswordProblem("1234567"))
        assertNull(EmailAuthRules.newPasswordProblem("12345678"))
        assertNotNull(EmailAuthRules.newPasswordProblem("        "))
    }

    @Test
    fun `wrong password and unknown email read the same, with the Google hint`() {
        val invalid = EmailAuthRules.messageFor("ERROR_INVALID_CREDENTIAL", "raw")
        assertEquals(invalid, EmailAuthRules.messageFor("ERROR_USER_NOT_FOUND", "raw"))
        assertEquals(invalid, EmailAuthRules.messageFor("ERROR_WRONG_PASSWORD", "raw"))
        assertTrue(invalid.contains("Google"))
    }

    @Test
    fun `linking collisions explain instead of splitting the account`() {
        assertTrue(EmailAuthRules.messageFor("ERROR_CREDENTIAL_ALREADY_IN_USE", null).contains("different Garage Log account"))
        assertTrue(EmailAuthRules.messageFor("ERROR_EMAIL_ALREADY_IN_USE", null).contains("Sign in instead"))
    }

    @Test
    fun `unknown codes fall back to Firebase's message, then a generic one`() {
        assertEquals("raw message", EmailAuthRules.messageFor("ERROR_SOMETHING_NEW", "raw message"))
        assertEquals("Something went wrong. Try again.", EmailAuthRules.messageFor(null, " "))
    }

    @Test
    fun `provider labels`() {
        assertEquals("Google", EmailAuthRules.providerLabel("google.com"))
        assertEquals("email & password", EmailAuthRules.providerLabel("password"))
        assertNull(EmailAuthRules.providerLabel("firebase"))
    }

    @Test
    fun `only a password-only unconfirmed account needs verification`() {
        fun info(providers: Set<String>, verified: Boolean) = AccountInfo("a@b.co", null, providers, verified)
        assertTrue(info(setOf("password"), verified = false).needsEmailVerification)
        assertTrue(!info(setOf("password"), verified = true).needsEmailVerification)
        assertTrue(!info(setOf("google.com"), verified = false).needsEmailVerification)
        assertTrue(!info(setOf("google.com", "password"), verified = false).needsEmailVerification)
    }
}
