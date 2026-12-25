/**
 * Garage Log Plus purchases, verified with Google Play on the server (design doc: Play Billing,
 * verified on the server). The app never decides who has paid; these functions do, and write
 * entitlements/{garageId}, which the Bob proxy and the security rules read.
 *
 *  - verifyPurchase: the app sends a purchase token right after buying (and again on start-up for
 *    any purchase it still holds). Checks it with the Play Developer API, ties it to one garage,
 *    acknowledges it, writes the entitlement.
 *  - playNotifications: Play's real-time developer notifications (Pub/Sub topic play-billing).
 *    Every renewal, cancellation, grace period, hold, pause, revoke or expiry re-reads the
 *    subscription from Play and rewrites the entitlement.
 *  - countMembers: keeps garages/{g}.memberCount, which the rules use for the member limit.
 *
 * Setup (once, by hand): Play Console -> Users and permissions -> invite this project's default
 * compute service account with "View financial data" and "Manage orders and subscriptions";
 * Play Console -> Monetization setup -> real-time notifications -> topic
 * projects/garage-log-1d7b1/topics/play-billing (grant google-play-developer-notifications@
 * system.gserviceaccount.com the Pub/Sub Publisher role on it).
 */
const crypto = require("node:crypto");
const { onRequest } = require("firebase-functions/v2/https");
const { onMessagePublished } = require("firebase-functions/v2/pubsub");
const { onDocumentWritten } = require("firebase-functions/v2/firestore");
const { defineString } = require("firebase-functions/params");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue, Timestamp } = require("firebase-admin/firestore");
const { GoogleAuth } = require("google-auth-library");

const PACKAGE_NAME = defineString("PLAY_PACKAGE_NAME", { default: "com.createak.garagelog" });
const packageName = () => PACKAGE_NAME.value() || "com.createak.garagelog";
const PLUS_PRODUCT_ID = "plus";
const PLAY_API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications";

const db = () => getFirestore();
const auth = new GoogleAuth({ scopes: ["https://www.googleapis.com/auth/androidpublisher"] });

/** What the app sets as obfuscatedAccountId: a garage id the purchase can be checked against. */
function garageHash(garageId) {
  return crypto.createHash("sha256").update(`garage:${garageId}`).digest("hex");
}

function tokenHash(token) {
  return crypto.createHash("sha256").update(token).digest("hex");
}

async function play(method, path) {
  const client = await auth.getClient();
  const url = `${PLAY_API}/${packageName()}/${path}`;
  const response = await client.request({ url, method, validateStatus: () => true });
  if (response.status >= 300) {
    const error = new Error(`Play API ${method} ${path}: ${response.status}`);
    error.status = response.status;
    throw error;
  }
  return response.data;
}

const getSubscription = (token) => play("GET", `purchases/subscriptionsv2/tokens/${encodeURIComponent(token)}`);

const acknowledge = (productId, token) =>
  play("POST", `purchases/subscriptions/${productId}/tokens/${encodeURIComponent(token)}:acknowledge`);

/** The entitlement a Play subscription grants, as entitlements/{garageId} stores it. */
function entitlementFrom(sub, hash, buyerUid) {
  const line = (sub.lineItems || []).find((l) => l.productId === PLUS_PRODUCT_ID) || (sub.lineItems || [])[0] || {};
  const expiry = line.expiryTime ? Timestamp.fromDate(new Date(line.expiryTime)) : Timestamp.fromMillis(0);
  return {
    source: "play",
    state: sub.subscriptionState || "SUBSCRIPTION_STATE_UNSPECIFIED",
    expiresAt: expiry,
    productId: line.productId || "",
    basePlanId: (line.offerDetails && line.offerDetails.basePlanId) || "",
    // offerPhase says which phase the line item is in right now; freeTrial while the 7-day trial runs.
    trial: !!(line.offerPhase && line.offerPhase.freeTrial),
    autoRenewing: !!(line.autoRenewingPlan && line.autoRenewingPlan.autoRenewEnabled),
    testPurchase: !!sub.testPurchase,
    tokenHash: hash,
    ...(buyerUid ? { buyerUid } : {}),
    updatedAt: FieldValue.serverTimestamp(),
  };
}

/**
 * Writes the entitlement for the garage a token belongs to, unless a newer purchase for that
 * garage has replaced it (a resubscribe or plan change leaves the old token behind).
 */
async function applySubscription(garageId, token, sub, buyerUid) {
  const hash = tokenHash(token);
  const entRef = db().doc(`entitlements/${garageId}`);
  const next = entitlementFrom(sub, hash, buyerUid);
  await db().runTransaction(async (tx) => {
    const current = await tx.get(entRef);
    if (current.get("source") === "comp") return;
    const currentHash = current.get("tokenHash");
    const replaces = !currentHash
      || currentHash === hash
      || (sub.linkedPurchaseToken && tokenHash(sub.linkedPurchaseToken) === currentHash)
      // Two unrelated purchases for one garage: the one that runs longer wins.
      || next.expiresAt.toMillis() >= (current.get("expiresAt") ? current.get("expiresAt").toMillis() : 0);
    if (replaces) tx.set(entRef, next, { merge: true });
  });
}

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function callerUid(req) {
  const header = req.get("authorization") || "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (!token) throw new HttpError(401, "Sign in to the shared garage first.");
  try {
    return (await getAuth().verifyIdToken(token)).uid;
  } catch {
    throw new HttpError(401, "Your sign-in expired. Open the app and try again.");
  }
}

exports.verifyPurchase = onRequest({ region: "us-central1", invoker: "public", maxInstances: 5 }, async (req, res) => {
  try {
    if (req.method !== "POST") throw new HttpError(405, "POST only.");
    const uid = await callerUid(req);
    const { garageId, purchaseToken } = req.body || {};
    if (typeof garageId !== "string" || typeof purchaseToken !== "string" || !garageId || !purchaseToken) {
      throw new HttpError(400, "Missing garage or purchase.");
    }
    const member = await db().doc(`garages/${garageId}/members/${uid}`).get();
    if (member.get("role") !== "admin") throw new HttpError(403, "Only a garage admin can buy Plus for it.");

    let sub;
    try {
      sub = await getSubscription(purchaseToken);
    } catch (e) {
      throw new HttpError(e.status === 404 || e.status === 410 ? 404 : 502, "Google Play doesn't know that purchase.");
    }
    const line = (sub.lineItems || []).find((l) => l.productId === PLUS_PRODUCT_ID);
    if (!line) throw new HttpError(400, "That purchase isn't Garage Log Plus.");
    const claimed = sub.externalAccountIdentifiers && sub.externalAccountIdentifiers.obfuscatedExternalAccountId;
    if (claimed !== garageHash(garageId)) throw new HttpError(403, "That purchase was made for a different garage.");

    // One purchase, one garage: the first garage to claim a token keeps it.
    const hash = tokenHash(purchaseToken);
    const tokenRef = db().doc(`purchaseTokens/${hash}`);
    await db().runTransaction(async (tx) => {
      const doc = await tx.get(tokenRef);
      if (doc.exists && doc.get("garageId") !== garageId) throw new HttpError(409, "That purchase already unlocked another garage.");
      tx.set(tokenRef, { garageId, token: purchaseToken, buyerUid: uid, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      if (sub.linkedPurchaseToken) {
        tx.set(db().doc(`purchaseTokens/${tokenHash(sub.linkedPurchaseToken)}`), { supersededBy: hash }, { merge: true });
      }
    });

    await applySubscription(garageId, purchaseToken, sub, uid);
    if (sub.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING") {
      // Play refunds a purchase that isn't acknowledged within 3 days.
      await acknowledge(PLUS_PRODUCT_ID, purchaseToken);
    }
    const ent = (await db().doc(`entitlements/${garageId}`).get()).data();
    res.json({ ok: true, state: ent.state, expiresAt: ent.expiresAt && ent.expiresAt.toMillis(), trial: !!ent.trial });
  } catch (e) {
    const status = e instanceof HttpError ? e.status : 500;
    if (!(e instanceof HttpError)) console.error("verifyPurchase", e);
    res.status(status).json({ type: "error", error: { type: "billing_error", source: "garage", message: e.message || "Server error" } });
  }
});

exports.playNotifications = onMessagePublished({ topic: "play-billing", region: "us-central1" }, async (event) => {
  const message = event.data.message.json || {};
  if (message.testNotification) {
    console.log("Play test notification", message.testNotification);
    return;
  }
  const note = message.subscriptionNotification;
  if (!note || !note.purchaseToken) return;
  if (message.packageName && message.packageName !== packageName()) return;

  const token = note.purchaseToken;
  const sub = await getSubscription(token);
  const hash = tokenHash(token);
  let garageId = (await db().doc(`purchaseTokens/${hash}`).get()).get("garageId");
  if (!garageId && sub.linkedPurchaseToken) {
    // A resubscribe or plan change: the new token inherits the old one's garage.
    garageId = (await db().doc(`purchaseTokens/${tokenHash(sub.linkedPurchaseToken)}`).get()).get("garageId");
    if (garageId) {
      await db().doc(`purchaseTokens/${hash}`).set({ garageId, token, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      await db().doc(`purchaseTokens/${tokenHash(sub.linkedPurchaseToken)}`).set({ supersededBy: hash }, { merge: true });
    }
  }
  if (!garageId) {
    // The app hasn't called verifyPurchase yet (it does on its next start). Keep it for then.
    await db().doc(`orphanPurchases/${hash}`).set({
      notificationType: note.notificationType || 0,
      obfuscatedAccountId: (sub.externalAccountIdentifiers && sub.externalAccountIdentifiers.obfuscatedExternalAccountId) || "",
      updatedAt: FieldValue.serverTimestamp(),
    }, { merge: true });
    return;
  }
  await applySubscription(garageId, token, sub);
});

exports.countMembers = onDocumentWritten({ document: "garages/{g}/members/{uid}", region: "us-central1" }, async (event) => {
  const g = event.params.g;
  const garage = db().doc(`garages/${g}`);
  // A garage deleted with its owner's account (the last member doc goes after the garage doc)
  // must not come back as an empty { memberCount: 0 } doc.
  if (!(await garage.get()).exists) return;
  const count = (await db().collection(`garages/${g}/members`).count().get()).data().count;
  await garage.set({ memberCount: count }, { merge: true });
});

exports.garageHash = garageHash;
