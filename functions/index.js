/**
 * Bob proxy (build step 6): the garage's Claude API key lives here, in Secret Manager, instead of
 * on anyone's phone. The app sends the same Managed Agents requests it always did, to this
 * function instead of api.anthropic.com, with the person's Firebase ID token instead of a key.
 *
 * What the function enforces, so a signed-in phone can't use the key for anything else:
 *  - the caller is a member of a shared garage;
 *  - only the routes Bob uses, and only Bob's agent, environment and memory stores;
 *  - a session is used only by the person who started it;
 *  - Standard members get diagnosis only (README: Roles), and can't delete or rewrite the
 *    records index that the admin's phone keeps.
 */
const { onRequest } = require("firebase-functions/v2/https");
const { defineSecret, defineString } = require("firebase-functions/params");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { Readable } = require("node:stream");

initializeApp();
const db = getFirestore();

const ANTHROPIC_API_KEY = defineSecret("ANTHROPIC_API_KEY");
const BOB_AGENT_ID = defineString("BOB_AGENT_ID");
const BOB_ENVIRONMENT_ID = defineString("BOB_ENVIRONMENT_ID");
const BOB_NOTES_STORE_ID = defineString("BOB_NOTES_STORE_ID");
const BOB_DATA_STORE_ID = defineString("BOB_DATA_STORE_ID");

const UPSTREAM = "https://api.anthropic.com";
/** Headers passed through from the phone; everything else (auth above all) is set here. */
const PASS_HEADERS = ["anthropic-version", "anthropic-beta", "content-type", "accept"];
const ID = "[A-Za-z0-9_-]+";
const MEMORY_BETA = "agent-memory-2026-07-22";

class HttpError extends Error {
  constructor(status, message, type = "permission_error") {
    super(message);
    this.status = status;
    this.type = type;
  }
}

/** The caller's uid, garage and role, from their Firebase ID token and membership. */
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
  const user = await db.doc(`users/${uid}`).get();
  for (const garageId of user.get("garageIds") || []) {
    const member = await db.doc(`garages/${garageId}/members/${uid}`).get();
    const role = member.get("role");
    if (role === "admin" || role === "standard") return { uid, garageId, role };
  }
  throw new HttpError(403, "Bob is for members of a shared garage.");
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

/** A new session must be Bob, in Bob's environment, with exactly Bob's two stores. */
function checkNewSession(body) {
  const agent = body.agent;
  const agentId = typeof agent === "string" ? agent : agent && agent.id;
  if (agentId !== BOB_AGENT_ID.value()) throw new HttpError(403, "Only Bob can be used here.");
  if (typeof agent === "object" && agent.type !== "agent_with_overrides") throw new HttpError(403, "Unsupported agent.");
  if (body.environment_id !== BOB_ENVIRONMENT_ID.value()) throw new HttpError(403, "Unsupported environment.");
  const allowed = new Set([BOB_NOTES_STORE_ID.value(), BOB_DATA_STORE_ID.value()]);
  for (const resource of body.resources || []) {
    if (resource.type !== "memory_store" || !allowed.has(resource.memory_store_id)) {
      throw new HttpError(403, "Unsupported session resource.");
    }
  }
}

/** Standard members: diagnosis requests only, plus the housekeeping events a turn needs. */
function checkStandardEvents(body) {
  for (const event of body.events || []) {
    if (event.type === "user.interrupt" || event.type === "user.custom_tool_result") continue;
    if (event.type !== "user.message") throw new HttpError(403, "Not available to Standard members.");
    const text = (event.content || []).filter((b) => b.type === "text").map((b) => b.text).join("");
    if (!text.trimStart().startsWith("Kind: Diagnosis")) {
      throw new HttpError(403, "Standard members can ask Bob for diagnoses only.");
    }
  }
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
 * (for POSTs) and what to do after a successful upstream answer.
 */
async function authorize(method, path, req, who) {
  let m;
  if (method === "POST" && path === "/v1/sessions") {
    const body = parseJson(req);
    checkNewSession(body);
    return { body, after: async (json) => json.id && db.doc(`bobSessions/${json.id}`).set({
      uid: who.uid, garageId: who.garageId, createdAt: FieldValue.serverTimestamp(),
    }) };
  }
  if ((m = path.match(new RegExp(`^/v1/sessions/(${ID})(/events(/stream)?)?$`)))) {
    const [, sessionId, events, stream] = m;
    await ownSession(sessionId, who);
    if (method === "GET") return {};
    if (method === "POST" && events && !stream) {
      const body = parseJson(req);
      if (who.role !== "admin") checkStandardEvents(body);
      return { body };
    }
  }
  if ((m = path.match(new RegExp(`^/v1/memory_stores/(${ID})/memories(?:/(${ID}))?$`)))) {
    const [, storeId, memoryId] = m;
    const data = BOB_DATA_STORE_ID.value();
    if (storeId !== data && storeId !== BOB_NOTES_STORE_ID.value()) throw new HttpError(403, "Unsupported memory store.");
    if (method === "GET" && !memoryId) return {};
    // Only the records mirror writes from the phone; Bob keeps his own notes from inside sessions.
    if (storeId !== data) throw new HttpError(403, "Read-only store.");
    if (who.role !== "admin") {
      if (method === "DELETE") throw new HttpError(403, "Only an admin's phone removes records.");
      const body = parseJson(req);
      const path = memoryId ? await memoryPath(storeId, memoryId) : body.path;
      if (!(typeof path === "string" && path.startsWith("/vehicles/"))) {
        throw new HttpError(403, "Only an admin's phone writes the records index.");
      }
      return { body };
    }
    if (method === "DELETE") return {};
    if (method === "POST") return { body: parseJson(req) };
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
    maxInstances: 5,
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
    res.on("close", () => controller.abort());
    let upstream;
    try {
      upstream = await fetch(UPSTREAM + path + query, {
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
