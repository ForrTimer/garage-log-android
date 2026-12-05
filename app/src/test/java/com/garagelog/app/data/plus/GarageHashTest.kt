package com.garagelog.app.data.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class GarageHashTest {
    /** Must equal functions/billing.js garageHash("g1"), or verifyPurchase refuses every purchase. */
    @Test
    fun matchesServer() {
        assertEquals("86007c0bc0bb7c1757e2c7db3ead82f4c74166c8c35f1455377d17de341d51b2", BillingManager.garageHash("g1"))
    }
}
