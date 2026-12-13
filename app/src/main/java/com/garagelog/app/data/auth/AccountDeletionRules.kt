package com.garagelog.app.data.auth

/** One member of a garage, as account deletion needs to see them. */
data class GarageMemberRole(val uid: String, val role: String, val name: String)

/** What deleting an account does to one garage the person belongs to. */
sealed interface GarageFate {
    val garageId: String
    val garageName: String

    /** Someone else's garage: they're taken out of it. What they added stays, for the others. */
    data class Leave(override val garageId: String, override val garageName: String) : GarageFate

    /** Their own garage with nobody else in it: its online copy is deleted (vehicles, records, photos). */
    data class DeleteGarage(override val garageId: String, override val garageName: String) : GarageFate

    /** Their own garage, shared: another admin becomes its owner and the garage carries on without them. */
    data class HandOver(
        override val garageId: String,
        override val garageName: String,
        val newOwnerUid: String,
        val newOwnerName: String,
    ) : GarageFate

    /**
     * Their own garage, shared, but nobody else is an admin. Deleting would leave the others in a
     * garage nobody can manage, and deleting it would pull it out from under them, so this waits
     * for the owner to choose: make someone an admin (then it's a [HandOver]) or remove the others.
     */
    data class Blocked(override val garageId: String, override val garageName: String, val otherMembers: Int) : GarageFate
}

/** Every garage's fate, worked out before anything is deleted. */
data class AccountDeletionPlan(val fates: List<GarageFate>) {
    val blocked: List<GarageFate.Blocked> get() = fates.filterIsInstance<GarageFate.Blocked>()
    val canDelete: Boolean get() = blocked.isEmpty()

    /** Why deletion can't go ahead yet, and what to do about it. Null when it can. */
    fun blockedMessage(): String? {
        if (blocked.isEmpty()) return null
        val lines = blocked.map { b ->
            val people = if (b.otherMembers == 1) "1 other person" else "${b.otherMembers} other people"
            "\"${AccountDeletionRules.displayName(b.garageName)}\" is your garage and $people use it, but none of them is an admin."
        }
        return (lines + "Someone has to look after it once you're gone. In Settings → Members, either make one of them an admin " +
            "(they'll become the owner) or remove them (they keep everything on their own phones). Then delete your account.")
            .joinToString("\n\n")
    }

    /** One line per garage for the confirm dialog. */
    fun summaryLines(): List<String> = fates.map { fate ->
        val name = AccountDeletionRules.displayName(fate.garageName)
        when (fate) {
            is GarageFate.Leave -> "You'll leave \"$name\". Entries you added there stay, for the people still in it."
            is GarageFate.DeleteGarage -> "\"$name\" is shared with nobody, so its online copy (vehicles, records, photos) is deleted."
            is GarageFate.HandOver -> "${fate.newOwnerName} becomes the owner of \"$name\" and it carries on without you."
            is GarageFate.Blocked -> "\"$name\" needs another admin first (see below)."
        }
    }
}

object AccountDeletionRules {
    const val ROLE_ADMIN = "admin"

    /**
     * [members] is everyone in the garage (only read when [myUid] owns it). The owner is the one
     * member the rules never let leave, so their garage either finds a new owner among the other
     * admins, is deleted when nobody else is in it, or waits.
     */
    fun fateOf(
        myUid: String,
        garageId: String,
        garageName: String,
        createdBy: String,
        members: List<GarageMemberRole>,
    ): GarageFate {
        if (createdBy != myUid) return GarageFate.Leave(garageId, garageName)
        val others = members.filter { it.uid != myUid }
        if (others.isEmpty()) return GarageFate.DeleteGarage(garageId, garageName)
        val heir = others.filter { it.role == ROLE_ADMIN }
            .sortedWith(compareBy<GarageMemberRole> { it.name.lowercase() }.thenBy { it.uid })
            .firstOrNull()
            ?: return GarageFate.Blocked(garageId, garageName, others.size)
        return GarageFate.HandOver(garageId, garageName, heir.uid, heir.name.ifBlank { "Another admin" })
    }

    fun displayName(garageName: String): String = garageName.ifBlank { "your garage" }

    /** Firebase asks for a fresh sign-in before deleting an account once the last one is ~5 minutes old. */
    fun signedInRecently(lastSignInMillis: Long?, nowMillis: Long): Boolean =
        lastSignInMillis != null && nowMillis - lastSignInMillis in 0..RECENT_SIGN_IN_MILLIS

    private const val RECENT_SIGN_IN_MILLIS = 4L * 60L * 1000L
}
