/**
 * Bob proxy (build step 6): the garage's Claude API key lives here, in Secret Manager, instead of
 * on anyone's phone. The app sends the same Managed Agents requests it always did, to this
 * function instead of api.anthropic.com, with the person's Firebase ID token instead of a key.
 *
 * What the function enforces, so a signed-in phone can't use the key for anything else:
 *  - the caller is a member of the garage the request names (x-garage-id);
 *  - only the routes Bob uses, and only Bob's agent, environment and THIS garage's memory stores;
 *  - a session is used only by the person who started it;
 *  - Standard members get diagnosis only (README: Roles), and can't delete or rewrite the
 *    records index that the admin's phone keeps;
 *  - once Plus is enforced (config/billing.enforced), only Plus garages, within the monthly
 *    allowance (plus.js), with each session's budget clamped to what's left.
 *
 * The app sends placeholders instead of real ids (agent "bob", environment "bob-environment",
 * stores "garage-notes" and "garage-data"); this function swaps in the real ones, so release
 * builds carry no account ids. Each garage gets its own two stores (plus.js garageStores), except
 * the legacy garage (BOB_LEGACY_GARAGE_ID), which keeps the original stores and is comped Plus.
 * While BOB_LEGACY_GARAGE_ID is unset every garage uses the original stores, as before.
 */
const { onRequest } = require("firebase-functions/v2/https");
const { defineSecret, defineString } = require("firebase-functions/params");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { Readable } = require("node:stream");

initializeApp();
const db = getFirestore();
const plus = require("./plus");

const ANTHROPIC_API_KEY = defineSecret("ANTHROPIC_API_KEY");
const BOB_AGENT_ID = defineString("BOB_AGENT_ID");
const BOB_ENVIRONMENT_ID = defineString("BOB_ENVIRONMENT_ID");
const BOB_NOTES_STORE_ID = defineString("BOB_NOTES_STORE_ID");
const BOB_DATA_STORE_ID = defineString("BOB_DATA_STORE_ID");
const BOB_LEGACY_GARAGE_ID = defineString("BOB_LEGACY_GARAGE_ID", { default: "" });

const UPSTREAM = "https://api.anthropic.com";
/** Headers passed through from the phone; everything else (auth above all) is set here. */
const PASS_HEADERS = ["anthropic-version", "anthropic-beta", "content-type", "accept"];
const ID = "[A-Za-z0-9_-]+";
const MEMORY_BETA = "agent-memory-2026-07-22";

const AGENT_PLACEHOLDER = "bob";
const ENVIRONMENT_PLACEHOLDER = "bob-environment";
const NOTES_PLACEHOLDER = "garage-notes";
const DATA_PLACEHOLDER = "garage-data";

class HttpError extends Error {
  constructor(status, message, type = "permission_error") {
    super(message);
    this.status = status;
    this.type = type;
  }
}

/**
 * The caller's uid, garage and role, from their Firebase ID token and membership. The app names
 * its garage in x-garage-id; older app versions don't, and get the first garage they belong to.
 */
async function caller(req) {
  const header = req.get("authorization") || "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (!token) throw new HttpError(401, "Sign in to the shared garage to use Bob.", "authentication_error");
  let uid;
  try {
    uid = (await getAuth().verifyIdToken(token)).uid;
  } catch {
    throw new HttpError(401, "Your sign-in expired. Open the app and try again.", "authentication_error");
  }
  const named = req.get("x-garage-id");
  const user = named ? null : await db.doc(`users/${uid}`).get();
  const candidates = named ? [named] : user.get("garageIds") || [];
  for (const garageId of candidates) {
    if (typeof garageId !== "string" || !new RegExp(`^${ID}$`).test(garageId)) continue;
    const member = await db.doc(`garages/${garageId}/members/${uid}`).get();
    const role = member.get("role");
    if (role === "admin" || role === "standard") return { uid, garageId, role };
  }
  throw new HttpError(403, "Bob is for members of a shared garage.");
}

/** The real agent, environment and memory stores this garage's Bob uses. */
async function garageIds(garageId) {
  const legacyGarage = BOB_LEGACY_GARAGE_ID.value();
  const legacy = !legacyGarage || legacyGarage === garageId;
  let stores;
  if (legacy) {
    stores = { notes: BOB_NOTES_STORE_ID.value(), data: BOB_DATA_STORE_ID.value() };
    if (legacyGarage) await plus.ensureComp(garageId);
  } else {
    stores = await plus.garageStores(garageId, ANTHROPIC_API_KEY.value());
  }
  return { agent: BOB_AGENT_ID.value(), environment: BOB_ENVIRONMENT_ID.value(), ...stores, legacy };
}

/**
 * A store id from the phone, as the real id: placeholders always; the original ids only from a
 * legacy garage (older app versions send them).
 */
function realStore(id, ids) {
  if (id === NOTES_PLACEHOLDER || (ids.legacy && id === BOB_NOTES_STORE_ID.value())) return ids.notes;
  if (id === DATA_PLACEHOLDER || (ids.legacy && id === BOB_DATA_STORE_ID.value())) return ids.data;
  if (id === BOB_NOTES_STORE_ID.value() || id === BOB_DATA_STORE_ID.value()) {
    throw new HttpError(403, "Update Garage Log to keep using Bob.");
  }
  throw new HttpError(403, "Unsupported memory store.");
}

function parseJson(req) {
  if (req.body && typeof req.body === "object" && !Buffer.isBuffer(req.body)) return req.body;
  const raw = Buffer.isBuffer(req.rawBody) ? req.rawBody.toString("utf8") : "";
  if (!raw) return {};
  try {
    return JSON.parse(raw);
  } catch {
    throw new HttpError(400, "Bad request body.", "invalid_request_error");
  }
}

/**
 * A new session must be Bob, in Bob's environment, with exactly this garage's two stores.
 * Rewrites placeholders to real ids in place.
 */
function checkNewSession(body, ids) {
  const agent = body.agent;
  const agentId = typeof agent === "string" ? agent : agent && agent.id;
  if (agentId !== AGENT_PLACEHOLDER && agentId !== ids.agent) throw new HttpError(403, "Only Bob can be used here.");
  if (typeof agent === "object" && agent.type !== "agent_with_overrides") throw new HttpError(403, "Unsupported agent.");
  if (typeof agent === "string") body.agent = ids.agent;
  else agent.id = ids.agent;
  if (body.environment_id !== ENVIRONMENT_PLACEHOLDER && body.environment_id !== ids.environment) {
    throw new HttpError(403, "Unsupported environment.");
  }
  body.environment_id = ids.environment;
  for (const resource of body.resources || []) {
    if (resource.type !== "memory_store") throw new HttpError(403, "Unsupported session resource.");
    resource.memory_store_id = realStore(resource.memory_store_id, ids);
  }
}

/** Standard members: diagnosis requests only, plus the housekeeping events a turn needs. */
function checkStandardEvents(body) {
  for (const event of body.events || []) {
    if (event.type === "user.interrupt" || event.type === "user.custom_tool_result") continue;
    if (event.type !== "user.message") throw new HttpError(403, "Not available to Standard members.");
    if (!messageText(event).trimStart().startsWith("Kind: Diagnosis")) {
      throw new HttpError(403, "Standard members can ask Bob for diagnoses only.");
    }
  }
}

function messageText(event) {
  return (event.content || []).filter((b) => b.type === "text").map((b) => b.text).join("");
}

/** Refuses new Bob work a garage hasn't paid for or has no allowance left for. */
function checkPlus(status, { chat = false } = {}) {
  if (!status.active) {
    throw new HttpError(402, "Bob is part of Garage Log Plus. A garage admin can start it in Settings → Garage Log Plus.", "plus_required");
  }
  if (!status.enforced) return;
  const left = chat ? status.chatRemainingCents : status.remainingCents;
  if (left < plus.MIN_SESSION_CENTS) {
    throw new HttpError(429, status.trial
      ? "This garage has used Bob's trial allowance. Plus starts when the trial ends."
      : "This garage has used this month's Bob allowance. It resets on the 1st.", "allowance_used");
  }
}

/** Caps a new session's budget at what the garage has left this month (never above $1). */
function clampBudget(body, status) {
  const asked = Number.parseInt(body.budget && body.budget.max_list_cost && body.budget.max_list_cost.amount, 10);
  let cents = Number.isFinite(asked) && asked > 0 ? Math.min(asked, plus.MAX_SESSION_CENTS) : plus.MAX_SESSION_CENTS;
  if (status.enforced) cents = Math.min(cents, Math.max(status.remainingCents, status.chatRemainingCents));
  body.budget = { type: "limit", max_list_cost: { amount: String(cents), currency: "USD" } };
}

/** The path of an existing memory, asked of Claude with the garage key. */
async function memoryPath(storeId, memoryId) {
  const response = await fetch(`${UPSTREAM}/v1/memory_stores/${storeId}/memories/${memoryId}`, {
    headers: { "x-api-key": ANTHROPIC_API_KEY.value(), "anthropic-version": "2023-06-01", "anthropic-beta": MEMORY_BETA },
  });
  if (!response.ok) throw new HttpError(404, "Memory not found.", "not_found_error");
  return (await response.json()).path;
}

async function ownSession(sessionId, who) {
  const doc = await db.doc(`bobSessions/${sessionId}`).get();
  if (!doc.exists || doc.get("uid") !== who.uid) throw new HttpError(404, "Session not found.", "not_found_error");
}

/**
 * Which upstream request a phone request may become, or an HttpError. Returns the checked body
 * (for POSTs), the upstream path (store placeholders swapped for real ids), what to do after a
 * successful upstream answer, and which session to count usage for when the response closes.
 */
async function authorize(method, path, req, who) {
  let m;
  if (method === "POST" && path === "/v1/sessions") {
    const body = parseJson(req);
    const ids = await garageIds(who.garageId);
    checkNewSession(body, ids);
    const status = await plus.plusStatus(who.garageId);
    checkPlus(status, { chat: true });
    clampBudget(body, status);
    return {
      body,
      after: async (json) => {
        if (!json.id) return;
        await db.doc(`bobSessions/${json.id}`).set({
          uid: who.uid, garageId: who.garageId, createdAt: FieldValue.serverTimestamp(), countedCents: 0,
        });
        await plus.countSession(who.garageId);
      },
    };
  }
  if ((m = path.match(new RegExp(`^/v1/sessions/(${ID})(/events(/stream)?)?$`)))) {
    const [, sessionId, events, stream] = m;
    await ownSession(sessionId, who);
    if (method === "GET") return { settle: stream ? sessionId : null };
    if (method === "POST" && events && !stream) {
      const body = parseJson(req);
      if (who.role !== "admin") checkStandardEvents(body);
      const messages = (body.events || []).filter((e) => e.type === "user.message");
      if (messages.length) {
        // Count the turn before this one first, so the allowance check sees it.
        await plus.settleSession(sessionId, who.garageId, ANTHROPIC_API_KEY.value()).catch((e) => console.error("settle", e));
        const chat = messages.every((e) => messageText(e).trimStart().startsWith("Kind: Chat"));
        checkPlus(await plus.plusStatus(who.garageId), { chat });
      }
      return { body };
    }
  }
  if ((m = path.match(new RegExp(`^/v1/memory_stores/(${ID})/memories(?:/(${ID}))?$`)))) {
    const [, asked, memoryId] = m;
    // A free garage's phone mustn't get stores made for it just by syncing the records mirror.
    if (!(await plus.plusStatus(who.garageId)).active) {
      throw new HttpError(402, "Bob is part of Garage Log Plus.", "plus_required");
    }
    const ids = await garageIds(who.garageId);
    const storeId = realStore(asked, ids);
    const upstreamPath = `/v1/memory_stores/${storeId}/memories${memoryId ? `/${memoryId}` : ""}`;
    if (method === "GET" && !memoryId) return { path: upstreamPath };
    // Only the records mirror writes from the phone; Bob keeps his own notes from inside sessions.
    if (storeId !== ids.data) throw new HttpError(403, "Read-only store.");
    if (who.role !== "admin") {
      if (method === "DELETE") throw new HttpError(403, "Only an admin's phone removes records.");
      const body = parseJson(req);
      const memPath = memoryId ? await memoryPath(storeId, memoryId) : body.path;
      if (!(typeof memPath === "string" && memPath.startsWith("/vehicles/"))) {
        throw new HttpError(403, "Only an admin's phone writes the records index.");
      }
      return { body, path: upstreamPath };
    }
    if (method === "DELETE") return { path: upstreamPath };
    if (method === "POST") return { body: parseJson(req), path: upstreamPath };
  }
  throw new HttpError(404, "Not found.", "not_found_error");
}

function sendError(res, e) {
  const status = e instanceof HttpError ? e.status : 500;
  const type = e instanceof HttpError ? e.type : "api_error";
  if (!(e instanceof HttpError)) console.error(e);
  // "source" tells the app this came from the garage server, not Claude, so it shows the message as is.
  res.status(status).json({ type: "error", error: { type, source: "garage", message: e.message || "Server error" } });
}

exports.bob = onRequest(
  {
    secrets: [ANTHROPIC_API_KEY],
    region: "us-central1",
    // An event stream stays open for the whole turn; Cloud Run allows an hour.
    timeoutSeconds: 3600,
    memory: "256MiB",
    maxInstances: 20,
    concurrency: 40,
    invoker: "public",
  },
  async (req, res) => {
    // The function's own URL is .../bob; the app appends the API path after it.
    const path = req.path.replace(/\/+$/, "") || "/";
    let plan;
    let who;
    try {
      who = await caller(req);
      plan = await authorize(req.method, path, req, who);
    } catch (e) {
      return sendError(res, e);
    }

    const query = req.originalUrl.includes("?") ? req.originalUrl.slice(req.originalUrl.indexOf("?")) : "";
    const headers = { "x-api-key": ANTHROPIC_API_KEY.value() };
    for (const name of PASS_HEADERS) if (req.get(name)) headers[name] = req.get(name);

    const controller = new AbortController();
    res.on("close", () => {
      controller.abort();
      // A turn's stream has closed: count what it cost.
      if (plan.settle) {
        plus.settleSession(plan.settle, who.garageId, ANTHROPIC_API_KEY.value()).catch((e) => console.error("settle", e));
      }
    });
    let upstream;
    try {
      upstream = await fetch(UPSTREAM + (plan.path || path) + query, {
        method: req.method,
        headers,
        body: plan.body === undefined ? undefined : JSON.stringify(plan.body),
        signal: controller.signal,
      });
    } catch (e) {
      if (controller.signal.aborted) return;
      return sendError(res, new HttpError(502, "Couldn't reach Claude.", "api_error"));
    }

    res.status(upstream.status);
    const type = upstream.headers.get("content-type");
    if (type) res.set("content-type", type);

    if (type && type.startsWith("text/event-stream") && upstream.body) {
      res.set("cache-control", "no-cache");
      res.flushHeaders();
      Readable.fromWeb(upstream.body).on("error", () => res.end()).pipe(res);
      return;
    }
    const text = await upstream.text();
    if (upstream.ok && plan.after) {
      try {
        await plan.after(JSON.parse(text));
      } catch (e) {
        console.error("after", e);
      }
    }
    res.send(text);
  },
);

const billing = require("./billing");
exports.verifyPurchase = billing.verifyPurchase;
exports.playNotifications = billing.playNotifications;
exports.countMembers = billing.countMembers;
