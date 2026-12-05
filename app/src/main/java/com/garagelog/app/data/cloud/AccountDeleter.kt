package com.garagelog.app.data.cloud

import android.app.Activity
import com.garagelog.app.data.auth.AccountDeletionPlan
import com.garagelog.app.data.auth.AccountDeletionRules
import com.garagelog.app.data.auth.AccountException
import com.garagelog.app.data.auth.AuthManager
import com.garagelog.app.data.auth.GarageFate
import com.garagelog.app.data.auth.GarageMemberRole
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * "Delete account" (Google Play requires it for any app that lets people make an account). What
 * goes: the person's own Firestore data (users/{uid} and users/{uid}/private/…), their place in
 * every garage (garages/{g}/members/{uid}), the online copy of a garage only they use, and the
 * Firebase Auth user; Drive access is revoked and the phone signs out. What stays: everything in
 * Room on this phone, a Drive backup in their own Drive, and entries they added to a garage other
 * people still use. firebase/firestore.rules and storage.rules allow exactly these deletes.
 *
 * Order matters. The fresh sign-in comes first, so nothing is deleted unless the last step (which
 * needs it) can succeed. Every step is safe to repeat, so a failure halfway is fixed by trying again.
 */
class AccountDeleter(private val authManager: AuthManager, private val garageCloud: GarageCloud) {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()
    private val storage get() = FirebaseStorage.getInstance()

    /** What deleting would do to each garage, read fresh. Changes nothing. */
    suspend fun plan(): Result<AccountDeletionPlan> = runCatching { readPlan() }

    suspend fun deleteAccount(activity: Activity, password: String?): Result<Unit> = runCatching {
        authManager.reauthenticate(activity, password)
        val user = auth.currentUser ?: throw AccountException("Sign in first.")
        val uid = user.uid
        val plan = readPlan()
        plan.blockedMessage()?.let { throw AccountException(it) }

        // Stop sync first, so it can't push records back into a garage while it's being emptied.
        garageCloud.clearLocalMembership()
        plan.fates.forEach { fate ->
            when (fate) {
                is GarageFate.Leave -> memberDoc(fate.garageId, uid).delete().await()
                is GarageFate.HandOver -> handOver(fate, uid)
                is GarageFate.DeleteGarage -> deleteGarage(fate.garageId, uid)
                is GarageFate.Blocked -> Unit // ruled out above
            }
        }
        deletePersonalData(uid, user.email)
        authManager.deleteSignedInUser(activity, password)
        authManager.signOutAfterAccountDeletion()
    }

    private suspend fun readPlan(): AccountDeletionPlan {
        val uid = auth.currentUser?.uid ?: throw AccountException("Sign in first.")
        val listed = (db.document("users/$uid").get().await().get("garageIds") as? List<*>)
            ?.filterIsInstance<String>().orEmpty()
        val garageIds = (listed + listOfNotNull(garageCloud.membership.value.garageId)).distinct()
        return AccountDeletionPlan(garageIds.mapNotNull { fateFor(uid, it) })
    }

    private suspend fun fateFor(uid: String, garageId: String): GarageFate? {
        // Listed but already removed (an admin took them out): nothing left to do there.
        if (!memberDoc(garageId, uid).get().await().exists()) return null
        val garage = db.document("garages/$garageId").get().await()
        val createdBy = garage.getString("createdBy").orEmpty()
        val members = if (createdBy != uid) emptyList() else {
            db.collection("garages/$garageId/members").get().await().documents.map { doc ->
                GarageMemberRole(
                    uid = doc.id,
                    role = doc.getString("role") ?: GarageCloud.ROLE_STANDARD,
                    name = doc.getString("displayName").orEmpty().ifBlank { doc.getString("email").orEmpty() },
                )
            }
        }
        return AccountDeletionRules.fateOf(uid, garageId, garage.getString("name").orEmpty(), createdBy, members)
    }

    /** The rules let the owner pass ownership to another admin; then they can leave like anyone else. */
    private suspend fun handOver(fate: GarageFate.HandOver, uid: String) {
        db.document("garages/${fate.garageId}")
            .update(mapOf("createdBy" to fate.newOwnerUid, "updatedAt" to System.currentTimeMillis()))
            .await()
        memberDoc(fate.garageId, uid).delete().await()
    }

    /**
     * A garage only this person uses. Photos first (storage.rules checks the garage doc), then every
     * record, any invitations still out, the garage itself, and last the member doc, which the
     * rules let go once the garage is gone. Usage and Plus entitlement docs are the server's.
     */
    private suspend fun deleteGarage(garageId: String, uid: String) {
        deleteImages(garageId)
        listOf(GarageCloud.VEHICLES, GarageCloud.SCHEDULES, GarageCloud.LOGS, GarageCloud.ISSUES, GarageCloud.PHOTOS)
            .forEach { collection -> deleteAll(db.collection("garages/$garageId/$collection").get().await().documents.map { it.reference }) }
        deleteAll(db.collection("invites").whereEqualTo("garageId", garageId).get().await().documents.map { it.reference })
        db.document("garages/$garageId").delete().await()
        memberDoc(garageId, uid).delete().await()
    }

    /** Best effort: an image left behind is unreachable once the garage is gone, and can be cleared in the console. */
    private suspend fun deleteImages(garageId: String) {
        runCatching { deleteTree(storage.reference.child("garages/$garageId")) }
            .onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun deleteTree(ref: StorageReference) {
        val listing = ref.listAll().await()
        listing.items.forEach { item -> runCatching { item.delete().await() } }
        listing.prefixes.forEach { deleteTree(it) }
    }

    private suspend fun deletePersonalData(uid: String, email: String?) {
        // An invitation waiting for this email (rules: only a confirmed email may read or remove it).
        email?.lowercase()?.takeIf { it.isNotBlank() }?.let { key ->
            runCatching {
                val invite = db.document("invites/$key")
                if (invite.get().await().exists()) invite.delete().await()
            }.onFailure { if (it is CancellationException) throw it }
        }
        deleteAll(db.collection("users/$uid/private").get().await().documents.map { it.reference })
        db.document("users/$uid").delete().await()
    }

    private suspend fun deleteAll(refs: List<DocumentReference>) {
        // Firestore caps a batch at 500 writes.
        refs.chunked(BATCH_SIZE).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.delete(it) }
            batch.commit().await()
        }
    }

    private fun memberDoc(garageId: String, uid: String) = db.document("garages/$garageId/members/$uid")

    private companion object {
        const val BATCH_SIZE = 400
    }
}
