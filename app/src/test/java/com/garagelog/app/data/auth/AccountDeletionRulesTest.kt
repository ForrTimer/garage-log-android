package com.garagelog.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountDeletionRulesTest {
    private val me = "me"
    private fun member(uid: String, role: String, name: String = uid) = GarageMemberRole(uid, role, name)

    @Test
    fun someoneElsesGarage_isLeft() {
        val fate = AccountDeletionRules.fateOf(me, "g1", "Pat's garage", createdBy = "pat", members = emptyList())
        assertEquals(GarageFate.Leave("g1", "Pat's garage"), fate)
    }

    @Test
    fun ownGarageWithNobodyElse_isDeleted() {
        val fate = AccountDeletionRules.fateOf(me, "g1", "Mine", createdBy = me, members = listOf(member(me, "admin")))
        assertEquals(GarageFate.DeleteGarage("g1", "Mine"), fate)
    }

    @Test
    fun ownSharedGarage_goesToAnotherAdmin_firstByName() {
        val fate = AccountDeletionRules.fateOf(
            me, "g1", "Mine", createdBy = me,
            members = listOf(
                member(me, "admin"),
                member("u3", "standard", "Aaron"),
                member("u2", "admin", "zoe"),
                member("u1", "admin", "Morgan"),
            ),
        )
        assertEquals(GarageFate.HandOver("g1", "Mine", newOwnerUid = "u1", newOwnerName = "Morgan"), fate)
    }

    @Test
    fun ownSharedGarageWithoutAnotherAdmin_isBlocked() {
        val fate = AccountDeletionRules.fateOf(
            me, "g1", "Mine", createdBy = me,
            members = listOf(member(me, "admin"), member("u1", "standard"), member("u2", "standard")),
        )
        assertEquals(GarageFate.Blocked("g1", "Mine", otherMembers = 2), fate)
    }

    @Test
    fun plan_isBlockedByAnyBlockedGarage_andSaysWhatToDo() {
        val plan = AccountDeletionPlan(listOf(GarageFate.Leave("a", "A"), GarageFate.Blocked("b", "", 1)))
        assertFalse(plan.canDelete)
        val message = plan.blockedMessage()
        assertNotNull(message)
        assertTrue(message!!.contains("\"your garage\""))
        assertTrue(message.contains("1 other person"))
        assertTrue(message.contains("Settings → Members"))
    }

    @Test
    fun plan_withNoGarages_canDelete() {
        val plan = AccountDeletionPlan(emptyList())
        assertTrue(plan.canDelete)
        assertNull(plan.blockedMessage())
        assertTrue(plan.summaryLines().isEmpty())
    }

    @Test
    fun summary_hasOneLinePerGarage() {
        val plan = AccountDeletionPlan(
            listOf(GarageFate.Leave("a", "A"), GarageFate.DeleteGarage("b", "B"), GarageFate.HandOver("c", "C", "u", "Sam")),
        )
        val lines = plan.summaryLines()
        assertEquals(3, lines.size)
        assertTrue(lines[2].startsWith("Sam becomes the owner"))
    }

    @Test
    fun recentSignIn_isWithinFourMinutes() {
        val now = 10_000_000L
        assertTrue(AccountDeletionRules.signedInRecently(now - 60_000, now))
        assertFalse(AccountDeletionRules.signedInRecently(now - 5 * 60_000, now))
        assertFalse(AccountDeletionRules.signedInRecently(null, now))
        assertFalse(AccountDeletionRules.signedInRecently(now + 60_000, now))
    }
}
