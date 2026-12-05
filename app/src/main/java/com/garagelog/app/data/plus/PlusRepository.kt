package com.garagelog.app.data.plus

import com.garagelog.app.data.cloud.GarageMembership
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Garage Log Plus as this phone sees it (design doc: Tier split). The server decides — Cloud
 * Functions write entitlements/{garageId} from Google Play, and the Bob proxy and security rules
 * read it — so this only mirrors it for the UI: what to show, never what to allow.
 *
 * Until config/billing.enforced is true, every garage counts as Plus and nothing is hidden.
 */
data class PlusState(
    /** False until Plus is switched on server-side; then free garages lose Bob and cloud photos. */
    val enforced: Boolean = false,
    /** Holds Plus right now (or Plus isn't enforced yet). */
    val active: Boolean = true,
    /** In the 7-day free trial, with its smaller allowance. */
    val trial: Boolean = false,
    /** Comped by Ethan rather than bought (his own garage). */
    val comp: Boolean = false,
    /** When the current period ends, for "Renews" / "Ends" text. Null for comp or no Plus. */
    val expiresAtMillis: Long? = null,
    val autoRenewing: Boolean = false,
    /** Bob spend this month, in cents of Claude list cost. */
    val usedCents: Int = 0,
    val allowanceCents: Int = ALLOWANCE_CENTS,
) {
    /** Free garages in an enforced world: no Bob, photos stay on the phone and in Drive. */
    val locked: Boolean get() = enforced && !active
    val remainingCents: Int get() = (allowanceCents - usedCents).coerceAtLeast(0)
    /** The allowance as people think of it: diagnoses, at about 15 cents each. */
    val diagnosesLeft: Int get() = remainingCents / CENTS_PER_DIAGNOSIS

    companion object {
        /** Must match functions/plus.js. */
        const val ALLOWANCE_CENTS = 300
        const val TRIAL_ALLOWANCE_CENTS = 75
        const val CENTS_PER_DIAGNOSIS = 15
        /** Members a garage may have: functions and firestore.rules enforce these. */
        const val FREE_MEMBER_LIMIT = 3
        const val PLUS_MEMBER_LIMIT = 10
        private val ACTIVE_STATES = setOf("SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD")

        internal fun from(enforced: Boolean, entitlement: DocumentSnapshot?, usage: DocumentSnapshot?, now: Long): PlusState {
            val source = entitlement?.getString("source")
            val comp = source == "comp"
            val expires = entitlement?.getTimestamp("expiresAt")?.toDate()?.time
            val paid = comp || (entitlement?.getString("state") in ACTIVE_STATES && (expires ?: 0) > now)
            val trial = !comp && entitlement?.getBoolean("trial") == true
            return PlusState(
                enforced = enforced,
                active = !enforced || paid,
                trial = trial,
                comp = comp,
                expiresAtMillis = if (comp) null else expires,
                autoRenewing = entitlement?.getBoolean("autoRenewing") == true,
                usedCents = (usage?.getLong("cents") ?: 0L).toInt(),
                allowanceCents = if (trial) TRIAL_ALLOWANCE_CENTS else ALLOWANCE_CENTS,
            )
        }
    }
}

class PlusRepository(
    membership: StateFlow<GarageMembership>,
    scope: CoroutineScope,
) {
    private val db = FirebaseFirestore.getInstance()
    private val _state = MutableStateFlow(PlusState())
    val state: StateFlow<PlusState> = _state.asStateFlow()

    private var listeners: List<ListenerRegistration> = emptyList()
    private var enforced = false
    private var entitlement: DocumentSnapshot? = null
    private var usage: DocumentSnapshot? = null

    init {
        membership.map { it.garageId }.distinctUntilChanged().onEach { listen(it) }.launchIn(scope)
    }

    private fun listen(garageId: String?) {
        listeners.forEach { it.remove() }
        entitlement = null
        usage = null
        if (garageId == null) {
            listeners = emptyList()
            publish()
            return
        }
        val month = YearMonth.now(ZoneOffset.UTC).toString()
        // Each listener just reports failure as "nothing there": a phone that can't read these
        // (signed out, offline on first run) shows Plus as unknown, and the server still decides.
        listeners = listOf(
            db.document("config/billing").addSnapshotListener { snap, _ ->
                enforced = snap?.getBoolean("enforced") == true
                publish()
            },
            db.document("entitlements/$garageId").addSnapshotListener { snap, _ ->
                entitlement = snap?.takeIf { it.exists() }
                publish()
            },
            db.document("garages/$garageId/usage/$month").addSnapshotListener { snap, _ ->
                usage = snap?.takeIf { it.exists() }
                publish()
            },
        )
    }

    private fun publish() {
        _state.value = PlusState.from(enforced, entitlement, usage, Timestamp.now().toDate().time)
    }
}
