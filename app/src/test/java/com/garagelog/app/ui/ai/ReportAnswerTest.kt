package com.garagelog.app.ui.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class ReportAnswerTest {
    @Test
    fun quotesTheAnswerAndVersion() {
        val body = reportEmailBody("Check the PCV valve.", kind = "diagnosis", version = "1.2")
        assertTrue(body.contains("Check the PCV valve."))
        assertTrue(body.contains("diagnosis, Garage Log 1.2"))
    }

    @Test
    fun cutsVeryLongAnswers() {
        val body = reportEmailBody("x".repeat(10_000), kind = "chat answer", version = "1.2")
        assertTrue(body.length < 4_300)
        assertTrue(body.contains("[…cut]"))
    }
}
