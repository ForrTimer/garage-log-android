/**
 * Garage Log Plus on the server: who has it, how much Bob they've used this month, and each
 * garage's own Bob memory stores. Shared by the Bob proxy (index.js) and billing (billing.js).
 *
 * Firestore, all written only by functions (firestore.rules):
 *   config/billing                 { enforced: bool }  false or missing = every garage acts as Plus
 *   entitlements/{garageId}        source ("play" | "comp"), state, expiresAt, trial, productId,
 *                                  basePlanId, autoRenewing, buyerUid, tokenHash, updatedAt
 *   garages/{g}/usage/{yyyy-mm}    cents (Claude list cost this month), sessions, updatedAt
 *   garages/{g}/bob/stores         notes, data (memory store ids), createdAt
 *   bobSessions/{sessionId}        uid, garageId, createdAt, countedCents
 */
const { getFirestore, FieldValue, Timestamp } = require("firebase-admin/firestore");

const UPSTREAM = "https://api.anthropic.com";
const MEMORY_BETA = "agent-memory-2026-07-22";

/** Monthly Bob allowance, in cents of Claude list cost (design doc: Price and Bob allowance). */
const ALLOWANCE_CENTS = 300;
/** Past the allowance, plain chat (Haiku, under a cent a turn) keeps working up to this. */
const CHAT_CEILING_CENTS = 350;
/** A 7-day trial gets less, so trials can't be farmed. */
const TRIAL_ALLOWANCE_CENTS = 75;
/** A new session is refused below this much left; one diagnosis is about 15 cents. */
const MIN_SESSION_CENTS = 5;
/** Ethan's per-session cap (BobAgent.SESSION_BUDGET_CENTS). The proxy never raises it. */
const MAX_SESSION_CENTS = 100;

/** Play subscription states that count as paid (subscriptionsv2 subscriptionState). */
const ACTIVE_STATES = new Set(["SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"]);

const db = () => getFirestore();

/** The month usage is counted in, UTC: "2026-12". */
function monthKey(date = new Date()) {
  return date.toISOString().slice(0, 7);
}

let enforcedCache = { value: false, at: 0 };
/** Whether Plus is required at all. Off until launch, so today's garages keep working. */
async function billingEnforced() {
  if (Date.now() - enforcedCache.at < 60_000) return enforcedCache.value;
  const doc = await db().doc("config/billing").get();
  enforcedCache = { value: doc.get("enforced") === true, at: Date.now() };
  return enforcedCache.value;
}

/** True when an entitlement document grants Plus right now. */
function isActive(entitlement, now = Date.now()) {
  if (!entitlement) return false;
  if (entitlement.source === "comp") return true;
  const expires = entitlement.expiresAt && entitlement.expiresAt.toMillis ? entitlement.expiresAt.toMillis() : 0;
  return ACTIVE_STATES.has(entitlement.state) && expires > now;
}

/**
 * Everything the proxy needs to decide on a Bob request: whether Plus is required and held, and
 * how much of this month's allowance is left.
 */
async function plusStatus(garageId) {
  const [enforced, ent, usage] = await Promise.all([
    billingEnforced(),
    db().doc(`entitlements/${garageId}`).get(),
    db().doc(`garages/${garageId}/usage/${monthKey()}`).get(),
  ]);
  const entitlement = ent.exists ? ent.data() : null;
  const trial = !!(entitlement && entitlement.trial && entitlement.source !== "comp");
  const allowance = trial ? TRIAL_ALLOWANCE_CENTS : ALLOWANCE_CENTS;
  const ceiling = trial ? TRIAL_ALLOWANCE_CENTS : CHAT_CEILING_CENTS;
  const used = usage.get("cents") || 0;
  return {
    enforced,
    active: !enforced || isActive(entitlement),
    trial,
    usedCents: used,
    allowanceCents: allowance,
    remainingCents: Math.max(0, allowance - used),
    chatRemainingCents: Math.max(0, ceiling - used),
  };
}

/** Ethan's own garage: always Plus, as a written entitlement so the rules see it too. */
async function ensureComp(garageId) {
  const ref = db().doc(`entitlements/${garageId}`);
  const doc = await ref.get();
  if (doc.exists && doc.get("source") === "comp") return;
  await ref.set({ source: "comp", state: "COMP", updatedAt: FieldValue.serverTimestamp() }, { merge: true });
}

/**
 * Adds what a session has cost since it was last counted to its garage's month. The session's
 * own usage.list_cost (cents, at list prices) is the authority; countedCents on bobSessions keeps
 * a re-count from adding the same spend twice.
 */
async function settleSession(sessionId, garageId, apiKey) {
  const response = await fetch(`${UPSTREAM}/v1/sessions/${sessionId}`, {
    headers: { "x-api-key": apiKey, "anthropic-version": "2023-06-01", "anthropic-beta": "managed-agents-2026-04-01" },
  });
  if (!response.ok) return 0;
  const session = await response.json();
  const cost = Number.parseInt(session.usage && session.usage.list_cost && session.usage.list_cost.amount, 10);
  if (!Number.isFinite(cost) || cost <= 0) return 0;
  const sessionRef = db().doc(`bobSessions/${sessionId}`);
  const usageRef = db().doc(`garages/${garageId}/usage/${monthKey()}`);
  return db().runTransaction(async (tx) => {
    const counted = (await tx.get(sessionRef)).get("countedCents") || 0;
    const delta = cost - counted;
    if (delta <= 0) return 0;
    tx.set(sessionRef, { countedCents: cost }, { merge: true });
    tx.set(usageRef, {
      cents: FieldValue.increment(delta),
      updatedAt: FieldValue.serverTimestamp(),
    }, { merge: true });
    return delta;
  });
}

/** Counts a new session in the month, for the usage screen. */
async function countSession(garageId) {
  await db().doc(`garages/${garageId}/usage/${monthKey()}`).set({
    sessions: FieldValue.increment(1),
    updatedAt: FieldValue.serverTimestamp(),
  }, { merge: true });
}

const NOTES_DESCRIPTION = "What earlier conversations learned about the owner and their vehicles that the app's data doesn't show: preferences, modifications, confirmed fixes, past diagnoses. owner.md, plus one note per vehicle under vehicles/.";
const DATA_DESCRIPTION = "The Garage Log app's own records, kept in sync by the app: index.md lists every vehicle; each vehicle folder has specs, schedule, issues, fuel and service history by year. Read-only.";

async function createStore(apiKey, name, description) {
  const response = await fetch(`${UPSTREAM}/v1/memory_stores`, {
    method: "POST",
    headers: {
      "x-api-key": apiKey,
      "anthropic-version": "2023-06-01",
      "anthropic-beta": MEMORY_BETA,
      "content-type": "application/json",
    },
    body: JSON.stringify({ name, description }),
  });
  if (!response.ok) throw new Error(`memory store create failed: ${response.status} ${await response.text()}`);
  return (await response.json()).id;
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * The garage's own two memory stores, created on its first Bob request. Two phones asking at
 * once can't both create a pair: the first to create the document makes them, the other waits.
 */
async function garageStores(garageId, apiKey) {
  const ref = db().doc(`garages/${garageId}/bob/stores`);
  const existing = await ref.get();
  if (existing.exists && existing.get("notes") && existing.get("data")) {
    return { notes: existing.get("notes"), data: existing.get("data") };
  }
  let mine = false;
  try {
    await ref.create({ creating: true, createdAt: FieldValue.serverTimestamp() });
    mine = true;
  } catch {
    // Someone else is creating them, or a create failed half way (a doc with no ids).
  }
  if (!mine) {
    for (let i = 0; i < 20; i++) {
      const doc = await ref.get();
      if (doc.get("notes") && doc.get("data")) return { notes: doc.get("notes"), data: doc.get("data") };
      const startedAt = doc.get("createdAt");
      // A creator that died more than a minute ago: take over.
      if (startedAt && Date.now() - startedAt.toMillis() > 60_000) break;
      await sleep(500);
    }
  }
  const notes = await createStore(apiKey, `Garage Log notes ${garageId}`, NOTES_DESCRIPTION);
  const data = await createStore(apiKey, `Garage Log data ${garageId}`, DATA_DESCRIPTION);
  await ref.set({ notes, data, creating: FieldValue.delete(), createdAt: FieldValue.serverTimestamp() }, { merge: true });
  return { notes, data };
}

module.exports = {
  ALLOWANCE_CENTS,
  CHAT_CEILING_CENTS,
  TRIAL_ALLOWANCE_CENTS,
  MIN_SESSION_CENTS,
  MAX_SESSION_CENTS,
  ACTIVE_STATES,
  monthKey,
  billingEnforced,
  isActive,
  plusStatus,
  ensureComp,
  settleSession,
  countSession,
  garageStores,
  Timestamp,
};
