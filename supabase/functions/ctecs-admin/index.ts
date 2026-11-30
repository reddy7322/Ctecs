// =============================================================================
// CTECS Edge Function: ctecs-admin
// Secure backend-verified Admin authentication (pbkdf2_sha256), installation
// analytics, installation source attribution, testing device exclusion,
// individual & bulk device deletion with tombstone enforcement, and full
// Admin Public/Private Chat Management.
// =============================================================================

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

const responseHeaders: Record<string, string> = {
  "Content-Type": "application/json",
  "Cache-Control": "no-store",
};

const MAX_RATE_LIMIT_ENTRIES = 10_000;
const ADMIN_RATE_WINDOW_MS = 60_000;
const MAX_ADMIN_REQUESTS_PER_MINUTE = 180;
const adminRateHits = new Map<string, { count: number; resetAt: number }>();

const CHAT_RETENTION_MS = 48 * 60 * 60 * 1000;
const CHAT_TYPING_TTL_MS = 8_000;
const CHAT_MAX_MESSAGE_LEN = 2000;
const CHAT_MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024;
const CHAT_ALLOWED_MIME_TYPES = new Set([
  "image/jpeg",
  "image/png",
  "image/webp",
  "application/pdf",
  "text/plain",
  "application/vnd.google-earth.kml+xml",
  "application/vnd.google-earth.kmz",
  "application/zip",
  "application/x-zip-compressed",
]);

function checkAdminRateLimit(clientKey: string): boolean {
  const now = Date.now();
  if (adminRateHits.size > MAX_RATE_LIMIT_ENTRIES / 2) {
    for (const [k, v] of adminRateHits) {
      if (now >= v.resetAt) adminRateHits.delete(k);
    }
    while (adminRateHits.size >= MAX_RATE_LIMIT_ENTRIES) {
      const oldest = adminRateHits.keys().next().value;
      if (oldest === undefined) break;
      adminRateHits.delete(oldest);
    }
  }
  const entry = adminRateHits.get(clientKey);
  if (!entry || now >= entry.resetAt) {
    adminRateHits.set(clientKey, { count: 1, resetAt: now + ADMIN_RATE_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_ADMIN_REQUESTS_PER_MINUTE) {
    return false;
  }
  entry.count += 1;
  return true;
}

function jsonResponse(body: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: responseHeaders });
}

function getServiceClient(): SupabaseClient {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey =
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ||
    Deno.env.get("SUPABASE_SECRET_KEY") ||
    "";
  if (!supabaseUrl || !serviceKey) {
    throw new Error("Missing SUPABASE_URL or CTECS_SUPABASE_SECRET_KEY in function runtime.");
  }
  return createClient(supabaseUrl, serviceKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

function toHex(bytes: Uint8Array): string {
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function fromHex(hex: string): Uint8Array {
  const clean = hex.trim();
  const out = new Uint8Array(clean.length / 2);
  for (let i = 0; i < out.length; i++) {
    out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

function fromBase64(b64: string): Uint8Array {
  const binary = atob(b64);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

function toBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

function isPureHex(s: string): boolean {
  return s.length > 0 && s.length % 2 === 0 && /^[0-9a-f]+$/i.test(s);
}

async function sha256Hex(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return toHex(new Uint8Array(digest));
}

async function derivePbkdf2Sha256Bytes(
  passcode: string,
  saltBytes: Uint8Array,
  iterations = 210000,
): Promise<Uint8Array> {
  const keyMaterial = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(passcode),
    { name: "PBKDF2" },
    false,
    ["deriveBits"],
  );
  const bits = await crypto.subtle.deriveBits(
    {
      name: "PBKDF2",
      salt: saltBytes,
      iterations,
      hash: "SHA-256",
    },
    keyMaterial,
    256,
  );
  return new Uint8Array(bits);
}

async function derivePbkdf2Sha256Hex(
  passcode: string,
  saltHex: string,
  iterations = 210000,
): Promise<string> {
  const derived = await derivePbkdf2Sha256Bytes(passcode, fromHex(saltHex), iterations);
  return toHex(derived);
}

async function hashPasscodeRecord(passcode: string, iterations = 210000): Promise<string> {
  const saltHex = toHex(crypto.getRandomValues(new Uint8Array(16)));
  const digestHex = await derivePbkdf2Sha256Hex(passcode, saltHex, iterations);
  return `pbkdf2_sha256$${iterations}$${saltHex}$${digestHex}`;
}

async function verifyPasscodeRecord(
  passcode: string,
  encodedHash: string,
): Promise<{ valid: boolean; shouldRehash: boolean }> {
  if (!encodedHash) return { valid: false, shouldRehash: false };

  // 1. Reset / Claim mode: if set to 'RESET', accept any valid passcode (>= 6 chars) and rehash to PBKDF2
  if (encodedHash === "RESET" || encodedHash === "RESET_REQUIRED") {
    if (passcode.length >= 6) {
      return { valid: true, shouldRehash: true };
    }
    return { valid: false, shouldRehash: false };
  }

  // 2. Direct SHA-256 fallback (e.g. set via SQL function admin_reset_passcode)
  if (encodedHash.startsWith("sha256:")) {
    const expected = encodedHash.slice(7).trim().toLowerCase();
    const computed = await sha256Hex(passcode);
    const valid = timingSafeEqualHex(computed.toLowerCase(), expected);
    return { valid, shouldRehash: valid };
  }

  // 3. PBKDF2-SHA256 format: pbkdf2_sha256$iterations$salt$hash (supports both hex and base64)
  const parts = encodedHash.split("$");
  if (parts.length === 4 && parts[0] === "pbkdf2_sha256") {
    const iterations = Number(parts[1]) || 210000;
    const rawSalt = parts[2].trim();
    const rawExpected = parts[3].trim();

    if (isPureHex(rawSalt) && isPureHex(rawExpected)) {
      const computedHex = await derivePbkdf2Sha256Hex(passcode, rawSalt, iterations);
      const valid = timingSafeEqualHex(computedHex.toLowerCase(), rawExpected.toLowerCase());
      return { valid, shouldRehash: false };
    }

    // Legacy base64-encoded salt/digest compatibility
    try {
      const saltBytes = fromBase64(rawSalt);
      const derivedBytes = await derivePbkdf2Sha256Bytes(passcode, saltBytes, iterations);
      const computedB64 = toBase64(derivedBytes);
      const valid = timingSafeEqualHex(computedB64, rawExpected);
      return { valid, shouldRehash: valid };
    } catch {
      return { valid: false, shouldRehash: false };
    }
  }

  return { valid: false, shouldRehash: false };
}

function timingSafeEqualHex(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

// =============================================================================
// Chat Administration Helpers (Attachments, Signed URLs, Typing, Retention)
// =============================================================================

async function chatRunPurgeAndCleanup(supabase: SupabaseClient) {
  try {
    const { data, error } = await supabase.rpc("purge_expired_chat_data");
    if (error || !data) return;
    const result = data as Record<string, unknown>;
    const paths = Array.isArray(result.deleted_storage_paths)
      ? (result.deleted_storage_paths as string[]).filter(
          (p) => typeof p === "string" && p.length > 0,
        )
      : [];
    if (paths.length > 0) {
      await supabase.storage.from("chat-attachments").remove(paths);
    }
  } catch {
    // Non-fatal opportunistic retention purge
  }
}

async function chatAttachSignedUrls(
  supabase: SupabaseClient,
  attachments: Array<Record<string, unknown>>,
) {
  const out: Array<Record<string, unknown>> = [];
  for (const att of attachments) {
    const path = String(att.storage_path ?? "");
    let signedUrl: string | null = null;
    if (path) {
      const { data } = await supabase.storage
        .from(String(att.storage_bucket ?? "chat-attachments"))
        .createSignedUrl(path, 3600);
      signedUrl = data?.signedUrl ?? null;
    }
    out.push({
      id: att.id,
      file_name: att.file_name,
      mime_type: att.mime_type,
      size_bytes: att.size_bytes,
      signed_url: signedUrl,
    });
  }
  return out;
}

async function chatUploadOptionalAttachment(
  supabase: SupabaseClient,
  scope: "public" | "private",
  messageId: string,
  expiresAtIso: string,
  rawAttachment: unknown,
): Promise<Record<string, unknown> | null> {
  if (!rawAttachment || typeof rawAttachment !== "object") return null;
  const att = rawAttachment as Record<string, unknown>;
  const base64Data = typeof att.base64_data === "string" ? att.base64_data.trim() : "";
  const mimeType = typeof att.mime_type === "string" ? att.mime_type.trim().toLowerCase() : "";
  const fileName =
    typeof att.file_name === "string"
      ? att.file_name.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 80)
      : "attachment";

  if (!base64Data || !CHAT_ALLOWED_MIME_TYPES.has(mimeType)) return null;

  let bytes: Uint8Array;
  try {
    bytes = fromBase64(base64Data);
  } catch {
    return null;
  }
  if (bytes.byteLength === 0 || bytes.byteLength > CHAT_MAX_ATTACHMENT_BYTES) {
    return null;
  }

  const storagePath = `${scope}/${messageId}/${crypto.randomUUID()}_${fileName}`;
  const { error: uploadErr } = await supabase.storage
    .from("chat-attachments")
    .upload(storagePath, bytes, { contentType: mimeType, upsert: false });

  if (uploadErr) {
    return null;
  }

  const insertRow: Record<string, unknown> = {
    scope,
    storage_bucket: "chat-attachments",
    storage_path: storagePath,
    file_name: fileName,
    mime_type: mimeType,
    size_bytes: bytes.byteLength,
    expires_at: expiresAtIso,
  };
  if (scope === "public") {
    insertRow.public_message_id = messageId;
  } else {
    insertRow.private_message_id = messageId;
  }

  const { data: inserted, error: dbErr } = await supabase
    .from("chat_attachments")
    .insert(insertRow)
    .select("id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
    .single();

  if (dbErr || !inserted) {
    await supabase.storage.from("chat-attachments").remove([storagePath]);
    return null;
  }

  const signed = await chatAttachSignedUrls(supabase, [inserted]);
  return signed[0] ?? null;
}

async function chatFetchActiveTypingUsers(
  supabase: SupabaseClient,
  scope: "public" | "private",
  conversationId: string | null,
  excludeTyperKey: string,
) {
  try {
    const cutoffIso = new Date(Date.now() - CHAT_TYPING_TTL_MS).toISOString();
    let q = supabase
      .from("chat_typing_status")
      .select("typer_key, display_name, sender_role")
      .eq("scope", scope)
      .gte("updated_at", cutoffIso)
      .neq("typer_key", excludeTyperKey);
    if (scope === "private" && conversationId) {
      q = q.eq("conversation_id", conversationId);
    }
    const { data } = await q.limit(6);
    return (data ?? []).map((row) => ({
      display_name: String(row.display_name ?? ""),
      sender_role: String(row.sender_role ?? "user"),
    }));
  } catch {
    return [];
  }
}

const SESSION_DURATION_MS = 12 * 60 * 60 * 1000;
const MAX_FAILED_ATTEMPTS = 5;
const LOCKOUT_DURATION_MS = 15 * 60 * 1000;
const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

function isTestingOrEmulatorDeviceRow(
  inst: Record<string, unknown>,
  dev?: Record<string, unknown> | null,
): boolean {
  if (inst.is_testing_device === true) return true;
  if (!dev) return false;
  if (dev.is_physical_device === false) return true;

  const manufacturer = String(dev.manufacturer ?? dev.device_manufacturer ?? "")
    .trim()
    .toLowerCase();
  const model = String(dev.model ?? dev.device_model ?? "")
    .trim()
    .toLowerCase();
  const brand = String(dev.brand ?? "").trim().toLowerCase();
  const device = String(dev.device ?? "").trim().toLowerCase();
  const product = String(dev.product ?? "").trim().toLowerCase();
  const hardware = String(dev.hardware ?? "").trim().toLowerCase();

  const all = [manufacturer, model, brand, device, product, hardware];
  if (all.some((v) => v.includes("robolectric"))) return true;

  if (
    model.includes("sdk_gphone") ||
    model.includes("google_sdk") ||
    model.includes("sdk_pc") ||
    model.includes("android sdk built for") ||
    model === "emulator" ||
    model === "simulator" ||
    product.includes("sdk_gphone") ||
    product === "sdk" ||
    product === "sdk_x86" ||
    product === "google_sdk" ||
    product === "vbox86p" ||
    product === "emulator" ||
    product === "simulator" ||
    device.includes("sdk_gphone") ||
    device.startsWith("generic") ||
    hardware === "goldfish" ||
    hardware === "ranchu" ||
    hardware === "vbox86" ||
    manufacturer === "genymotion" ||
    (brand.startsWith("generic") && device.startsWith("generic"))
  ) {
    return true;
  }

  return false;
}

async function ensureDefaultAdminAccount(supabase: SupabaseClient) {
  const { data: existing } = await supabase
    .from("admin_accounts")
    .select("id, locked_until, must_change_passcode")
    .eq("username", "admin")
    .maybeSingle();

  const initialPasscode = (Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? "").trim();

  if (!existing) {
    if (!initialPasscode) return;
    const encodedHash = await hashPasscodeRecord(initialPasscode);
    await supabase.from("admin_accounts").insert({
      username: "admin",
      passcode_hash: encodedHash,
      must_change_passcode: true,
      failed_attempts: 0,
      locked_until: null,
    });
    return;
  }

  // Auto-clear expired lockout in background so user doesn't stay locked after 15m
  if (
    existing.locked_until &&
    new Date(existing.locked_until).getTime() <= Date.now()
  ) {
    await supabase
      .from("admin_accounts")
      .update({ locked_until: null, failed_attempts: 0, updated_at: new Date().toISOString() })
      .eq("id", existing.id);
  }
}

async function requireAdminSession(
  supabase: SupabaseClient,
  req: Request,
  body: Record<string, unknown>,
): Promise<{ adminId: string; sessionId: string } | Response> {
  const authHeader = req.headers.get("authorization") ?? "";
  const bearerToken = authHeader.toLowerCase().startsWith("bearer ")
    ? authHeader.slice(7).trim()
    : "";
  const rawToken =
    req.headers.get("x-admin-session")?.trim() ||
    String(body.session_token ?? "").trim() ||
    bearerToken;

  if (!rawToken || rawToken.length < 24) {
    return jsonResponse({ ok: false, error: "Admin authentication required." }, 401);
  }

  const tokenHash = await sha256Hex(rawToken);
  const nowIso = new Date().toISOString();

  try {
    await supabase.rpc("purge_expired_admin_sessions");
  } catch {
    // Ignore housekeeping errors
  }

  const { data: session, error } = await supabase
    .from("admin_sessions")
    .select("id, admin_id, expires_at, revoked_at")
    .eq("token_hash", tokenHash)
    .maybeSingle();

  if (
    error ||
    !session ||
    session.revoked_at !== null ||
    new Date(session.expires_at).getTime() <= Date.now()
  ) {
    return jsonResponse({ ok: false, error: "Admin session expired or invalid." }, 401);
  }

  await supabase
    .from("admin_sessions")
    .update({ last_used_at: nowIso })
    .eq("id", session.id);

  return { adminId: session.admin_id, sessionId: session.id };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { status: 200 });
  }
  if (req.method === "GET") {
    return jsonResponse({ ok: true, service: "ctecs-admin" }, 200);
  }
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  try {
    const body = (await req.json()) as Record<string, unknown>;
    const action = String(body.action ?? "").trim();
    if (action === "health") {
      return jsonResponse({ ok: true, service: "ctecs-admin" }, 200);
    }

    const clientIp =
      req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
    if (!checkAdminRateLimit(clientIp)) {
      return jsonResponse({ ok: false, error: "Too many requests. Try again shortly." }, 429);
    }

    const supabase = getServiceClient();

    await ensureDefaultAdminAccount(supabase);

    // -------------------------------------------------------------------------
    // 1. Admin Login
    // -------------------------------------------------------------------------
    if (action === "login") {
      const passcode = String(body.passcode ?? "").trim();
      if (!passcode) {
        return jsonResponse({ ok: false, error: "Passcode is required." }, 400);
      }

      const { data: adminAcc, error: accErr } = await supabase
        .from("admin_accounts")
        .select("*")
        .eq("username", "admin")
        .maybeSingle();

      if (accErr || !adminAcc) {
        return jsonResponse(
          { ok: false, error: "Admin account is not initialized on backend." },
          500,
        );
      }

      const initialPasscode = (Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? "").trim();
      const isInitialPasscodeMatch =
        initialPasscode.length >= 6 && passcode === initialPasscode;

      const isLocked =
        adminAcc.locked_until &&
        new Date(adminAcc.locked_until).getTime() > Date.now();

      // If locked and not using the backend initial passcode, reject
      if (isLocked && !isInitialPasscodeMatch) {
        const remainingMinutes = Math.ceil(
          (new Date(adminAcc.locked_until).getTime() - Date.now()) / 60000,
        );
        return jsonResponse(
          {
            ok: false,
            error: `Too many failed attempts. Try again in ${remainingMinutes} min.`,
            locked_until: adminAcc.locked_until,
          },
          429,
        );
      }

      const checkResult = await verifyPasscodeRecord(passcode, adminAcc.passcode_hash);
      const isValid = checkResult.valid || isInitialPasscodeMatch;

      if (!isValid) {
        const nextFailed = Number(adminAcc.failed_attempts ?? 0) + 1;
        const shouldLock = nextFailed >= MAX_FAILED_ATTEMPTS;
        const lockedUntil = shouldLock
          ? new Date(Date.now() + LOCKOUT_DURATION_MS).toISOString()
          : null;

        await supabase
          .from("admin_accounts")
          .update({
            failed_attempts: shouldLock ? 0 : nextFailed,
            locked_until: lockedUntil,
            updated_at: new Date().toISOString(),
          })
          .eq("id", adminAcc.id);

        return jsonResponse(
          {
            ok: false,
            error: shouldLock
              ? "Maximum attempts exceeded. Admin login locked for 15 minutes."
              : "Invalid administrator passcode.",
          },
          401,
        );
      }

      // Successful login: reset failed attempts & clear lockout
      const updates: Record<string, unknown> = {
        failed_attempts: 0,
        locked_until: null,
        updated_at: new Date().toISOString(),
      };

      if (checkResult.shouldRehash || isInitialPasscodeMatch) {
        updates.passcode_hash = await hashPasscodeRecord(passcode);
        if (checkResult.shouldRehash && adminAcc.passcode_hash === "RESET") {
          updates.must_change_passcode = false;
        }
      }

      await supabase
        .from("admin_accounts")
        .update(updates)
        .eq("id", adminAcc.id);

      const rawSessionToken = toHex(crypto.getRandomValues(new Uint8Array(32)));
      const tokenHash = await sha256Hex(rawSessionToken);
      const expiresAt = new Date(Date.now() + SESSION_DURATION_MS).toISOString();

      const { error: sessErr } = await supabase.from("admin_sessions").insert({
        admin_id: adminAcc.id,
        token_hash: tokenHash,
        expires_at: expiresAt,
      });

      if (sessErr) {
        return jsonResponse({ ok: false, error: "Failed to create admin session." }, 500);
      }

      return jsonResponse({
        ok: true,
        session_token: rawSessionToken,
        expires_at: expiresAt,
        must_change_passcode: Boolean(adminAcc.must_change_passcode),
      });
    }

    // -------------------------------------------------------------------------
    // 2. Emergency / Service Passcode Reset
    // -------------------------------------------------------------------------
    if (action === "reset_admin_passcode") {
      const authHeader = req.headers.get("authorization") ?? "";
      const serviceKey =
        Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ??
        Deno.env.get("SUPABASE_SECRET_KEY") ??
        "";
      const bearerToken = authHeader.toLowerCase().startsWith("bearer ")
        ? authHeader.slice(7).trim()
        : "";
      const isServiceAuth =
        serviceKey &&
        (bearerToken === serviceKey ||
          req.headers.get("x-supabase-service-key") === serviceKey);

      const providedToken = String(body.reset_token ?? "").trim();
      const initialPasscode = (Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? "").trim();
      const isTokenMatch =
        (initialPasscode && providedToken === initialPasscode) ||
        (serviceKey && providedToken === serviceKey);

      if (!isServiceAuth && !isTokenMatch) {
        return jsonResponse({ ok: false, error: "Unauthorized." }, 401);
      }

      const newPasscode = String(body.new_passcode ?? "").trim();
      if (newPasscode.length < 6) {
        return jsonResponse(
          { ok: false, error: "New passcode must be at least 6 characters." },
          400,
        );
      }

      const newHash = await hashPasscodeRecord(newPasscode);
      const nowIso = new Date().toISOString();

      await supabase
        .from("admin_accounts")
        .update({
          passcode_hash: newHash,
          must_change_passcode: false,
          failed_attempts: 0,
          locked_until: null,
          passcode_changed_at: nowIso,
          updated_at: nowIso,
        })
        .eq("username", "admin");

      return jsonResponse({ ok: true, reset: true });
    }

    // -------------------------------------------------------------------------
    // 3. Logout
    // -------------------------------------------------------------------------
    if (action === "logout") {
      const authHeader = req.headers.get("authorization") ?? "";
      const bearerToken = authHeader.toLowerCase().startsWith("bearer ")
        ? authHeader.slice(7).trim()
        : "";
      const rawToken =
        req.headers.get("x-admin-session")?.trim() ||
        String(body.session_token ?? "").trim() ||
        bearerToken;
      if (rawToken) {
        const tokenHash = await sha256Hex(rawToken);
        await supabase
          .from("admin_sessions")
          .update({ revoked_at: new Date().toISOString() })
          .eq("token_hash", tokenHash);
      }
      return jsonResponse({ ok: true, logged_out: true });
    }

    // -------------------------------------------------------------------------
    // 4. Change Passcode
    // -------------------------------------------------------------------------
    if (action === "change_passcode") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const currentPasscode = String(body.current_passcode ?? "").trim();
      const newPasscode = String(body.new_passcode ?? "").trim();

      if (newPasscode.length < 6) {
        return jsonResponse(
          { ok: false, error: "New passcode must be at least 6 characters." },
          400,
        );
      }

      const { data: adminAcc } = await supabase
        .from("admin_accounts")
        .select("*")
        .eq("id", auth.adminId)
        .maybeSingle();

      if (!adminAcc) {
        return jsonResponse({ ok: false, error: "Admin account not found." }, 404);
      }

      const check = await verifyPasscodeRecord(currentPasscode, adminAcc.passcode_hash);
      const initialPasscode = (Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? "").trim();
      const isInitialMatch = initialPasscode.length >= 6 && currentPasscode === initialPasscode;
      if (!check.valid && !isInitialMatch) {
        return jsonResponse({ ok: false, error: "Current passcode is incorrect." }, 401);
      }

      const newEncodedHash = await hashPasscodeRecord(newPasscode);
      const nowIso = new Date().toISOString();

      await supabase
        .from("admin_accounts")
        .update({
          passcode_hash: newEncodedHash,
          must_change_passcode: false,
          passcode_changed_at: nowIso,
          updated_at: nowIso,
        })
        .eq("id", auth.adminId);

      return jsonResponse({ ok: true, passcode_changed: true });
    }

    // -------------------------------------------------------------------------
    // 4. Dashboard Overview & Installations List (Excludes Testing Devices)
    // -------------------------------------------------------------------------
    if (action === "dashboard_overview" || action === "installations") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const dateFilter = String(body.date_filter ?? "all").toLowerCase();
      const channelFilter = String(body.channel ?? "all").toLowerCase();
      const sourceFilter = String(body.source ?? "all").trim();
      const searchQuery = String(body.search ?? "").trim().toLowerCase();

      const now = new Date();
      const nowIso = now.toISOString();
      const todayStart = new Date(
        Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate()),
      ).toISOString();
      const last24hIso = new Date(now.getTime() - 24 * 3600 * 1000).toISOString();
      const sevenDaysAgo = new Date(now.getTime() - 7 * 86400000).toISOString();
      const thirtyDaysAgo = new Date(now.getTime() - 30 * 86400000).toISOString();

      let minDateIso: string | null = null;
      if (dateFilter === "today") minDateIso = todayStart;
      else if (dateFilter === "7d") minDateIso = sevenDaysAgo;
      else if (dateFilter === "30d") minDateIso = thirtyDaysAgo;

      try {
        await supabase.rpc("purge_expired_device_locations");
      } catch {
        // Ignore housekeeping errors
      }

      const { data: trackingState } = await supabase
        .from("installation_tracking_state")
        .select("reset_at")
        .eq("state_key", "global")
        .maybeSingle();

      const statsResetAtIso: string | null =
        trackingState && typeof trackingState.reset_at === "string"
          ? trackingState.reset_at
          : null;

      let installsQuery = supabase
        .from("app_installations")
        .select(
          `
          installation_id,
          app_version,
          app_version_code,
          release_channel,
          previous_app_version,
          previous_app_version_code,
          update_status,
          installation_source,
          previous_installation_source,
          installer_package,
          update_count,
          update_history,
          is_testing_device,
          installed_at,
          last_active_at,
          last_updated_at,
          device_information (
            manufacturer,
            model,
            brand,
            device,
            product,
            hardware,
            is_physical_device,
            android_version,
            android_sdk_int,
            updated_at
          ),
          device_locations (
            latitude,
            longitude,
            approximate_location,
            accuracy_meters,
            location_captured_at,
            retention_days,
            expires_at,
            updated_at
          )
        `,
        );

      if (statsResetAtIso) {
        installsQuery = installsQuery.gte("installed_at", statsResetAtIso);
      }

      const { data: rawInstalls, error: instError } = await installsQuery
        .order("last_active_at", { ascending: false })
        .limit(500);

      if (instError) {
        return jsonResponse({ ok: false, error: "Failed to query installations." }, 500);
      }

      // Filter out and purge any Robolectric, Google sdk_gphone64_arm64, or emulator devices,
      // and exclude any record whose installed_at precedes statsResetAtIso.
      const testingIdsToPurge: string[] = [];
      const physicalRows = (rawInstalls ?? []).filter((row: Record<string, unknown>) => {
        if (
          statsResetAtIso &&
          typeof row.installed_at === "string" &&
          new Date(row.installed_at).getTime() < new Date(statsResetAtIso).getTime()
        ) {
          return false;
        }
        const dev = Array.isArray(row.device_information)
          ? row.device_information[0]
          : row.device_information;
        if (isTestingOrEmulatorDeviceRow(row, dev as Record<string, unknown> | null)) {
          const id = String(row.installation_id ?? "");
          if (UUID_REGEX.test(id)) testingIdsToPurge.push(id);
          return false;
        }
        return true;
      });

      if (testingIdsToPurge.length > 0) {
        await supabase
          .from("app_installations")
          .delete()
          .in("installation_id", testingIdsToPurge);
      }

      if (action === "dashboard_overview") {
        const { data: latestReleases } = await supabase
          .from("release_channels")
          .select("channel, version_name, version_code")
          .eq("is_latest", true);

        const latestStable = (latestReleases ?? []).find((r) => r.channel === "stable");
        const latestBeta = (latestReleases ?? []).find((r) => r.channel === "beta");

        let totalInstallations = 0;
        let activeDevices = 0;
        let stableInstallations = 0;
        let betaInstallations = 0;
        let newInstallations = 0;
        let recentlyActiveDevices = 0;
        let devicesWithAvailableLocation = 0;

        const stableVersionCounts = new Map<string, number>();
        const betaVersionCounts = new Map<string, number>();
        let stableNew = 0;
        let stableActive = 0;
        let stableUpToDate = 0;
        let stableOutdated = 0;
        let betaNew = 0;
        let betaActive = 0;
        let betaUpToDate = 0;
        let betaOutdated = 0;

        for (const r of physicalRows) {
          if (channelFilter === "stable" || channelFilter === "beta") {
            if (r.release_channel !== channelFilter) continue;
          }
          if (sourceFilter && sourceFilter.toLowerCase() !== "all") {
            const rowSource = String(
              r.installation_source ?? "Unknown / Sideloaded",
            ).toLowerCase();
            if (rowSource !== sourceFilter.toLowerCase()) continue;
          }
          if (minDateIso && r.last_active_at < minDateIso) continue;

          totalInstallations++;
          const isRecentActive = r.last_active_at >= sevenDaysAgo;
          const isActive24h = r.last_active_at >= last24hIso;
          const isNew =
            r.installed_at >= (minDateIso ?? sevenDaysAgo) ||
            r.update_status === "new_install";

          if (isRecentActive) activeDevices++;
          if (isActive24h) recentlyActiveDevices++;
          if (isNew) newInstallations++;

          const loc = Array.isArray(r.device_locations)
            ? r.device_locations[0]
            : r.device_locations;
          if (loc && typeof loc.latitude === "number") {
            devicesWithAvailableLocation++;
          }

          if (r.release_channel === "beta") {
            betaInstallations++;
            if (isNew) betaNew++;
            if (isRecentActive) betaActive++;
            if (r.update_status === "update_available") betaOutdated++;
            else betaUpToDate++;
            betaVersionCounts.set(
              r.app_version,
              (betaVersionCounts.get(r.app_version) ?? 0) + 1,
            );
          } else {
            stableInstallations++;
            if (isNew) stableNew++;
            if (isRecentActive) stableActive++;
            if (r.update_status === "update_available") stableOutdated++;
            else stableUpToDate++;
            stableVersionCounts.set(
              r.app_version,
              (stableVersionCounts.get(r.app_version) ?? 0) + 1,
            );
          }
        }

        return jsonResponse({
          ok: true,
          synced_at: nowIso,
          stats_reset_at: statsResetAtIso,
          stats: {
            total_installations: totalInstallations,
            active_devices: activeDevices,
            stable_installations: stableInstallations,
            beta_installations: betaInstallations,
            new_installations: newInstallations,
            recently_active_devices: recentlyActiveDevices,
            devices_with_available_location: devicesWithAvailableLocation,
          },
          stable_tracking: {
            channel: "stable",
            latest_published_version: latestStable?.version_name ?? null,
            total_installations: stableInstallations,
            new_installations: stableNew,
            active_devices: stableActive,
            up_to_date_count: stableUpToDate,
            update_available_count: stableOutdated,
            version_breakdown: Array.from(stableVersionCounts.entries()).map(
              ([version, count]) => ({ version, count }),
            ),
          },
          beta_tracking: {
            channel: "beta",
            latest_published_version: latestBeta?.version_name ?? null,
            total_installations: betaInstallations,
            new_installations: betaNew,
            active_devices: betaActive,
            up_to_date_count: betaUpToDate,
            update_available_count: betaOutdated,
            version_breakdown: Array.from(betaVersionCounts.entries()).map(
              ([version, count]) => ({ version, count }),
            ),
          },
        });
      }

      // action === "installations"
      const filteredInstallations = physicalRows
        .filter((r) => {
          if (channelFilter === "stable" || channelFilter === "beta") {
            if (r.release_channel !== channelFilter) return false;
          }
          if (sourceFilter && sourceFilter.toLowerCase() !== "all") {
            const rowSource = String(
              r.installation_source ?? "Unknown / Sideloaded",
            ).toLowerCase();
            if (rowSource !== sourceFilter.toLowerCase()) return false;
          }
          if (minDateIso && r.last_active_at < minDateIso) return false;
          if (searchQuery) {
            const dev = Array.isArray(r.device_information)
              ? r.device_information[0]
              : r.device_information;
            const haystack = [
              r.installation_id,
              r.app_version,
              r.release_channel,
              r.installation_source ?? "Unknown / Sideloaded",
              r.installer_package ?? "",
              dev?.manufacturer ?? "",
              dev?.model ?? "",
              dev?.android_version ?? "",
            ]
              .join(" ")
              .toLowerCase();
            if (!haystack.includes(searchQuery)) return false;
          }
          return true;
        })
        .map((r) => {
          const dev = Array.isArray(r.device_information)
            ? r.device_information[0]
            : r.device_information;
          const loc = Array.isArray(r.device_locations)
            ? r.device_locations[0]
            : r.device_locations;
          const hasLoc = Boolean(loc && typeof loc.latitude === "number");
          return {
            installation_id: r.installation_id,
            app_version: r.app_version,
            app_version_code: r.app_version_code,
            release_channel: r.release_channel,
            previous_app_version: r.previous_app_version,
            previous_app_version_code: r.previous_app_version_code ?? null,
            update_status: r.update_status,
            installation_source: r.installation_source ?? "Unknown / Sideloaded",
            previous_installation_source: r.previous_installation_source ?? null,
            installer_package: r.installer_package ?? null,
            update_count: Number(r.update_count ?? 0),
            update_history: Array.isArray(r.update_history) ? r.update_history : [],
            installed_at: r.installed_at,
            last_active_at: r.last_active_at,
            last_updated_at: r.last_updated_at,
            device_manufacturer: dev?.manufacturer ?? "Unknown",
            device_model: dev?.model ?? "Unknown",
            android_version: dev?.android_version ?? "Unknown",
            android_sdk_int: dev?.android_sdk_int ?? null,
            is_physical_device: dev?.is_physical_device !== false,
            has_location: hasLoc,
            location: hasLoc
              ? {
                  latitude: loc.latitude,
                  longitude: loc.longitude,
                  approximate_location: loc.approximate_location,
                  accuracy_meters: loc.accuracy_meters,
                  location_captured_at: loc.location_captured_at,
                  retention_days: loc.retention_days ?? 30,
                }
              : null,
          };
        });

      return jsonResponse({
        ok: true,
        synced_at: nowIso,
        stats_reset_at: statsResetAtIso,
        installations: filteredInstallations,
      });
    }

    // -------------------------------------------------------------------------
    // 5. Single Device Detail
    // -------------------------------------------------------------------------
    if (action === "device_detail") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const installationId = String(body.installation_id ?? "").trim();
      if (!UUID_REGEX.test(installationId)) {
        return jsonResponse({ ok: false, error: "Invalid installation_id." }, 400);
      }

      const { data: r, error: err } = await supabase
        .from("app_installations")
        .select(
          `
          *,
          device_information (*),
          device_locations (*)
        `,
        )
        .eq("installation_id", installationId)
        .maybeSingle();

      if (err || !r) {
        return jsonResponse({ ok: false, error: "Installation not found." }, 404);
      }

      const { data: activities } = await supabase
        .from("installation_activity")
        .select(
          "event_type, app_version, release_channel, installation_source, previous_app_version, occurred_at",
        )
        .eq("installation_id", installationId)
        .order("occurred_at", { ascending: false })
        .limit(20);

      const dev = Array.isArray(r.device_information)
        ? r.device_information[0]
        : r.device_information;
      const loc = Array.isArray(r.device_locations)
        ? r.device_locations[0]
        : r.device_locations;
      const hasLoc = Boolean(loc && typeof loc.latitude === "number");

      return jsonResponse({
        ok: true,
        device: {
          installation_id: r.installation_id,
          app_version: r.app_version,
          app_version_code: r.app_version_code,
          release_channel: r.release_channel,
          previous_app_version: r.previous_app_version,
          previous_app_version_code: r.previous_app_version_code ?? null,
          update_status: r.update_status,
          installation_source: r.installation_source ?? "Unknown / Sideloaded",
          previous_installation_source: r.previous_installation_source ?? null,
          installer_package: r.installer_package ?? null,
          update_count: Number(r.update_count ?? 0),
          update_history: Array.isArray(r.update_history) ? r.update_history : [],
          installed_at: r.installed_at,
          last_active_at: r.last_active_at,
          last_updated_at: r.last_updated_at,
          device_manufacturer: dev?.manufacturer ?? "Unknown",
          device_model: dev?.model ?? "Unknown",
          android_version: dev?.android_version ?? "Unknown",
          android_sdk_int: dev?.android_sdk_int ?? null,
          is_physical_device: dev?.is_physical_device !== false,
          has_location: hasLoc,
          location: hasLoc
            ? {
                latitude: loc.latitude,
                longitude: loc.longitude,
                approximate_location: loc.approximate_location,
                accuracy_meters: loc.accuracy_meters,
                location_captured_at: loc.location_captured_at,
                retention_days: loc.retention_days ?? 30,
              }
            : null,
          recent_activity: activities ?? [],
        },
      });
    }

    // -------------------------------------------------------------------------
    // 6. Admin Delete Stored Device Location
    // -------------------------------------------------------------------------
    if (action === "delete_device_location") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const installationId = String(body.installation_id ?? "").trim();
      if (!UUID_REGEX.test(installationId)) {
        return jsonResponse({ ok: false, error: "Invalid installation_id." }, 400);
      }

      await supabase
        .from("device_locations")
        .delete()
        .eq("installation_id", installationId);

      return jsonResponse({ ok: true, deleted_installation_id: installationId });
    }

    // -------------------------------------------------------------------------
    // 7. Admin Permanent Deletion of Individual or Bulk Installation Devices
    //    Records tombstones in deleted_installations so deleted installation IDs
    //    never reappear automatically via background synchronization.
    // -------------------------------------------------------------------------
    if (action === "delete_device" || action === "delete_devices_bulk") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const rawIds: string[] =
        action === "delete_device"
          ? [String(body.installation_id ?? "").trim()]
          : Array.isArray(body.installation_ids)
          ? body.installation_ids.map((id) => String(id ?? "").trim())
          : [];

      const validIds = Array.from(
        new Set(rawIds.filter((id) => UUID_REGEX.test(id))),
      );

      if (validIds.length === 0) {
        return jsonResponse(
          { ok: false, error: "At least one valid installation_id is required." },
          400,
        );
      }

      const nowIso = new Date().toISOString();

      const { data: existingRows } = await supabase
        .from("app_installations")
        .select(
          `
          installation_id,
          install_token_hash,
          app_version,
          release_channel,
          installation_source,
          device_information (
            manufacturer,
            model
          )
        `,
        )
        .in("installation_id", validIds);

      const tombstones = validIds.map((id) => {
        const match = (existingRows ?? []).find(
          (r: Record<string, unknown>) => r.installation_id === id,
        ) as Record<string, unknown> | undefined;
        const dev = match
          ? Array.isArray(match.device_information)
            ? match.device_information[0]
            : match.device_information
          : null;
        return {
          installation_id: id,
          install_token_hash: match ? String(match.install_token_hash ?? "") : null,
          device_manufacturer: dev ? String(dev.manufacturer ?? "Unknown") : null,
          device_model: dev ? String(dev.model ?? "Unknown") : null,
          app_version: match ? String(match.app_version ?? "") : null,
          release_channel: match ? String(match.release_channel ?? "") : null,
          installation_source: match
            ? String(match.installation_source ?? "Unknown / Sideloaded")
            : null,
          deleted_at: nowIso,
          deleted_by_admin_id: auth.adminId,
          reason: action === "delete_devices_bulk" ? "admin_bulk_deleted" : "admin_deleted",
        };
      });

      await supabase
        .from("deleted_installations")
        .upsert(tombstones, { onConflict: "installation_id" });

      await supabase
        .from("device_locations")
        .delete()
        .in("installation_id", validIds);

      await supabase
        .from("installation_activity")
        .delete()
        .in("installation_id", validIds);

      await supabase
        .from("device_information")
        .delete()
        .in("installation_id", validIds);

      const { error: deleteErr } = await supabase
        .from("app_installations")
        .delete()
        .in("installation_id", validIds);

      if (deleteErr) {
        return jsonResponse(
          { ok: false, error: "Failed to delete device installation records." },
          500,
        );
      }

      return jsonResponse({
        ok: true,
        deleted_count: validIds.length,
        deleted_ids: validIds,
        synced_at: nowIso,
      });
    }

    // -------------------------------------------------------------------------
    // 8. Admin Reset / Clear All Installation Statistics (Start From Now Only)
    //    Permanently clears all existing installation records, tombstones
    //    every historical installation_id so pre-reset installs never silently
    //    repopulate, and records the new reset_at timestamp in
    //    installation_tracking_state.
    // -------------------------------------------------------------------------
    if (action === "reset_all_installations") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const nowIso = new Date().toISOString();

      const { data: existingRows } = await supabase
        .from("app_installations")
        .select(
          `
          installation_id,
          install_token_hash,
          app_version,
          release_channel,
          installation_source,
          device_information (
            manufacturer,
            model
          )
        `,
        )
        .limit(5000);

      const allIds = (existingRows ?? [])
        .map((r: Record<string, unknown>) => String(r.installation_id ?? ""))
        .filter((id: string) => UUID_REGEX.test(id));

      if (allIds.length > 0) {
        const tombstones = (existingRows ?? [])
          .filter((r: Record<string, unknown>) =>
            UUID_REGEX.test(String(r.installation_id ?? "")),
          )
          .map((match: Record<string, unknown>) => {
            const dev = Array.isArray(match.device_information)
              ? match.device_information[0]
              : match.device_information;
            return {
              installation_id: String(match.installation_id),
              install_token_hash: String(match.install_token_hash ?? ""),
              device_manufacturer: dev ? String(dev.manufacturer ?? "Unknown") : null,
              device_model: dev ? String(dev.model ?? "Unknown") : null,
              app_version: String(match.app_version ?? ""),
              release_channel: String(match.release_channel ?? ""),
              installation_source: String(
                match.installation_source ?? "Unknown / Sideloaded",
              ),
              deleted_at: nowIso,
              deleted_by_admin_id: auth.adminId,
              reason: "global_stats_reset",
            };
          });

        await supabase
          .from("deleted_installations")
          .upsert(tombstones, { onConflict: "installation_id" });
      }

      await supabase
        .from("device_locations")
        .delete()
        .neq("installation_id", "00000000-0000-0000-0000-000000000000");

      await supabase
        .from("installation_activity")
        .delete()
        .neq("installation_id", "00000000-0000-0000-0000-000000000000");

      await supabase
        .from("device_information")
        .delete()
        .neq("installation_id", "00000000-0000-0000-0000-000000000000");

      const { error: clearErr } = await supabase
        .from("app_installations")
        .delete()
        .neq("installation_id", "00000000-0000-0000-0000-000000000000");

      if (clearErr) {
        return jsonResponse(
          { ok: false, error: "Failed to clear all installation records." },
          500,
        );
      }

      try {
        await supabase
          .from("installation_tracking_state")
          .upsert(
            {
              state_key: "global",
              reset_at: nowIso,
              reset_by_admin_id: auth.adminId,
              updated_at: nowIso,
            },
            { onConflict: "state_key" },
          );
      } catch {
        // Ignore state upsert errors if migration not applied yet
      }

      return jsonResponse({
        ok: true,
        cleared_count: allIds.length,
        reset_at: nowIso,
        synced_at: nowIso,
      });
    }

    // -------------------------------------------------------------------------
    // 9. Publish Release Channel Metadata (GitHub Actions Release Webhook or Admin)
    // -------------------------------------------------------------------------
    if (action === "publish_release_channel") {
      const authHeader = req.headers.get("authorization") ?? "";
      const bearerToken = authHeader.toLowerCase().startsWith("bearer ")
        ? authHeader.slice(7).trim()
        : "";
      const serviceKeys = [
        Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ?? "",
        Deno.env.get("SUPABASE_SECRET_KEY") ?? "",
        Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
      ].filter((k) => k.length > 0);
      const isServiceAuthorized =
        bearerToken.length > 0 && serviceKeys.includes(bearerToken);

      if (!isServiceAuthorized) {
        const auth = await requireAdminSession(supabase, req, body);
        if (auth instanceof Response) return auth;
      }

      const channel =
        String(body.channel ?? "stable").toLowerCase() === "beta" ? "beta" : "stable";
      const versionName = String(body.version_name ?? "").trim();
      const versionCode = Number(body.version_code ?? 0) || 0;
      const tagName = String(body.tag_name ?? `v${versionName}`).trim();
      const releaseUrl = body.release_url ? String(body.release_url) : null;

      if (!versionName) {
        return jsonResponse({ ok: false, error: "version_name is required." }, 400);
      }

      await supabase
        .from("release_channels")
        .update({ is_latest: false, updated_at: new Date().toISOString() })
        .eq("channel", channel);

      await supabase.from("release_channels").upsert(
        {
          channel,
          version_name: versionName,
          version_code: versionCode,
          tag_name: tagName,
          release_url: releaseUrl,
          is_latest: true,
          published_at: new Date().toISOString(),
          updated_at: new Date().toISOString(),
        },
        { onConflict: "channel,version_name" },
      );

      return jsonResponse({ ok: true, channel, version_name: versionName });
    }

    // =========================================================================
    // 10. ADMIN CHAT MANAGEMENT ACTIONS (Public, Private, Typing, Reports)
    // =========================================================================

    if (action === "chat_overview") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      await chatRunPurgeAndCleanup(supabase);
      const nowIso = new Date().toISOString();
      const onlineCutoff = new Date(Date.now() - 5 * 60 * 1000).toISOString();

      const [convRes, pubCountRes, reportsRes, onlineRes] = await Promise.all([
        supabase
          .from("chat_private_conversations")
          .select("id, status, is_pinned, unread_by_admin"),
        supabase
          .from("chat_public_messages")
          .select("id", { count: "exact", head: true })
          .eq("is_deleted", false),
        supabase
          .from("chat_reports")
          .select("id", { count: "exact", head: true })
          .eq("status", "open"),
        supabase
          .from("chat_users")
          .select("installation_id", { count: "exact", head: true })
          .gte("last_seen_at", onlineCutoff),
      ]);

      const convs = convRes.data ?? [];
      let unreadPrivateMessages = 0;
      let pinnedConversations = 0;
      let openConversations = 0;
      let inProgressConversations = 0;
      let resolvedConversations = 0;

      for (const c of convs) {
        unreadPrivateMessages += Number(c.unread_by_admin ?? 0);
        if (c.is_pinned) pinnedConversations += 1;
        if (c.status === "open") openConversations += 1;
        else if (c.status === "in_progress") inProgressConversations += 1;
        else if (c.status === "resolved") resolvedConversations += 1;
      }

      return jsonResponse({
        ok: true,
        overview: {
          total_private_conversations: convs.length,
          unread_private_messages: unreadPrivateMessages,
          pinned_conversations: pinnedConversations,
          open_conversations: openConversations,
          in_progress_conversations: inProgressConversations,
          resolved_conversations: resolvedConversations,
          total_public_messages: pubCountRes.count ?? 0,
          open_reports: reportsRes.count ?? 0,
          online_users: onlineRes.count ?? 0,
        },
        synced_at: nowIso,
      });
    }

    if (action === "chat_public_messages") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      await chatRunPurgeAndCleanup(supabase);
      const search = String(body.search ?? "").trim();
      const limit = Math.min(200, Math.max(20, Number(body.limit ?? 120) || 120));
      const nowIso = new Date().toISOString();

      let q = supabase
        .from("chat_public_messages")
        .select("*")
        .or(`is_pinned.eq.true,expires_at.gt.${nowIso}`)
        .order("created_at", { ascending: false })
        .limit(limit);

      if (search) {
        const safeSearch = search.replace(/[%_,()]/g, "");
        if (safeSearch) {
          q = q.or(`content.ilike.%${safeSearch}%,sender_name.ilike.%${safeSearch}%`);
        }
      }

      const { data: rows, error: msgErr } = await q;
      if (msgErr) {
        return jsonResponse({ ok: false, error: "Failed to load public chat messages." }, 500);
      }

      const ordered = (rows ?? []).slice().reverse();
      const ids = ordered.map((m) => String(m.id));
      const attMap = new Map<string, Array<Record<string, unknown>>>();

      if (ids.length > 0) {
        const { data: atts } = await supabase
          .from("chat_attachments")
          .select("id, public_message_id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
          .in("public_message_id", ids);

        const signedAll = await chatAttachSignedUrls(
          supabase,
          (atts ?? []) as Array<Record<string, unknown>>,
        );
        (atts ?? []).forEach((raw, idx) => {
          const mid = String(raw.public_message_id ?? "");
          if (!mid) return;
          const list = attMap.get(mid) ?? [];
          list.push(signedAll[idx]);
          attMap.set(mid, list);
        });
      }

      const typingUsers = await chatFetchActiveTypingUsers(
        supabase,
        "public",
        null,
        "admin:panel",
      );

      return jsonResponse({
        ok: true,
        messages: ordered.map((m) => ({
          ...m,
          attachments: attMap.get(String(m.id)) ?? [],
        })),
        typing_users: typingUsers,
        synced_at: nowIso,
      });
    }

    if (action === "chat_send_public_announcement") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const content = String(body.content ?? "").trim().slice(0, CHAT_MAX_MESSAGE_LEN);
      const hasAttachment = body.attachment && typeof body.attachment === "object";
      if (!content && !hasAttachment) {
        return jsonResponse({ ok: false, error: "Message text or attachment is required." }, 400);
      }

      const isAnnouncement = Boolean(body.is_announcement);
      const isPinned = Boolean(body.is_pinned);
      const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? ""))
        ? String(body.reply_to_id)
        : null;
      const forwardedFrom =
        typeof body.forwarded_from_sender === "string"
          ? body.forwarded_from_sender.trim().slice(0, 40) || null
          : null;

      let replyPreviewSender: string | null = null;
      let replyPreviewText: string | null = null;
      if (replyToId) {
        const { data: parent } = await supabase
          .from("chat_public_messages")
          .select("sender_name, content, is_deleted")
          .eq("id", replyToId)
          .maybeSingle();
        if (parent) {
          replyPreviewSender = String(parent.sender_name ?? "");
          replyPreviewText = parent.is_deleted
            ? "Message deleted"
            : String(parent.content ?? "").slice(0, 120);
        }
      }

      const nowMs = Date.now();
      const nowIso = new Date(nowMs).toISOString();
      const expiresAtIso = new Date(nowMs + CHAT_RETENTION_MS).toISOString();

      const { data: inserted, error: insErr } = await supabase
        .from("chat_public_messages")
        .insert({
          client_message_id: crypto.randomUUID(),
          sender_installation_id: null,
          sender_name: "Admin",
          sender_role: "admin",
          content: content || "[Attachment]",
          reply_to_id: replyToId,
          reply_preview_sender: replyPreviewSender,
          reply_preview_text: replyPreviewText,
          forwarded_from_sender: forwardedFrom,
          is_announcement: isAnnouncement,
          is_pinned: isPinned,
          pinned_at: isPinned ? nowIso : null,
          created_at: nowIso,
          expires_at: expiresAtIso,
        })
        .select("*")
        .single();

      if (insErr || !inserted) {
        return jsonResponse({ ok: false, error: "Failed to post admin public message." }, 500);
      }

      try {
        await supabase
          .from("chat_typing_status")
          .delete()
          .eq("typer_key", "admin:panel");
      } catch {
        // Ignore typing cleanup failure
      }

      const uploaded = await chatUploadOptionalAttachment(
        supabase,
        "public",
        String(inserted.id),
        String(inserted.expires_at),
        body.attachment,
      );

      return jsonResponse({
        ok: true,
        message: { ...inserted, attachments: uploaded ? [uploaded] : [] },
        synced_at: nowIso,
      });
    }

    if (action === "chat_private_conversations") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      await chatRunPurgeAndCleanup(supabase);
      const filter = String(body.filter ?? "all").toLowerCase();
      const search = String(body.search ?? "").trim();
      const nowIso = new Date().toISOString();

      let q = supabase
        .from("chat_private_conversations")
        .select("*")
        .order("is_pinned", { ascending: false })
        .order("last_message_at", { ascending: false })
        .limit(200);

      if (filter === "unread") q = q.gt("unread_by_admin", 0);
      else if (filter === "pinned") q = q.eq("is_pinned", true);
      else if (filter === "open" || filter === "in_progress" || filter === "resolved") {
        q = q.eq("status", filter);
      }

      if (search) {
        const safeSearch = search.replace(/[%_,()]/g, "");
        if (safeSearch) {
          q = q.or(
            `user_display_name.ilike.%${safeSearch}%,last_message_preview.ilike.%${safeSearch}%`,
          );
        }
      }

      const { data: conversations, error: convErr } = await q;
      if (convErr) {
        return jsonResponse({ ok: false, error: "Failed to load private conversations." }, 500);
      }

      return jsonResponse({
        ok: true,
        conversations: conversations ?? [],
        synced_at: nowIso,
      });
    }

    if (action === "chat_private_messages") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const conversationId = String(body.conversation_id ?? "").trim();
      if (!UUID_REGEX.test(conversationId)) {
        return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
      }

      await chatRunPurgeAndCleanup(supabase);
      const nowIso = new Date().toISOString();

      const { data: conv } = await supabase
        .from("chat_private_conversations")
        .select("*")
        .eq("id", conversationId)
        .maybeSingle();

      if (!conv) {
        return jsonResponse({ ok: false, error: "Conversation not found." }, 404);
      }

      // Mark user messages as read by admin
      await supabase
        .from("chat_private_messages")
        .update({ read_at: nowIso })
        .eq("conversation_id", conversationId)
        .eq("sender_role", "user")
        .is("read_at", null);

      const { data: updatedConv } = await supabase
        .from("chat_private_conversations")
        .update({ unread_by_admin: 0, updated_at: nowIso })
        .eq("id", conversationId)
        .select("*")
        .maybeSingle();

      let msgQuery = supabase
        .from("chat_private_messages")
        .select("*")
        .eq("conversation_id", conversationId)
        .order("created_at", { ascending: false })
        .limit(200);

      if (!conv.is_pinned) {
        msgQuery = msgQuery.or(`is_pinned.eq.true,expires_at.gt.${nowIso}`);
      }

      const { data: msgs, error: msgErr } = await msgQuery;

      if (msgErr) {
        return jsonResponse({ ok: false, error: "Failed to load private messages." }, 500);
      }

      const ordered = (msgs ?? []).slice().reverse();
      const ids = ordered.map((m) => String(m.id));
      const attMap = new Map<string, Array<Record<string, unknown>>>();

      if (ids.length > 0) {
        const { data: atts } = await supabase
          .from("chat_attachments")
          .select("id, private_message_id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
          .in("private_message_id", ids);

        const signedAll = await chatAttachSignedUrls(
          supabase,
          (atts ?? []) as Array<Record<string, unknown>>,
        );
        (atts ?? []).forEach((raw, idx) => {
          const mid = String(raw.private_message_id ?? "");
          if (!mid) return;
          const list = attMap.get(mid) ?? [];
          list.push(signedAll[idx]);
          attMap.set(mid, list);
        });
      }

      const typingUsers = await chatFetchActiveTypingUsers(
        supabase,
        "private",
        conversationId,
        "admin:panel",
      );

      return jsonResponse({
        ok: true,
        conversation: updatedConv ?? { ...conv, unread_by_admin: 0 },
        messages: ordered.map((m) => ({
          ...m,
          attachments: attMap.get(String(m.id)) ?? [],
        })),
        typing_users: typingUsers,
        synced_at: nowIso,
      });
    }

    if (action === "chat_reply_private") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const conversationId = String(body.conversation_id ?? "").trim();
      const content = String(body.content ?? "").trim().slice(0, CHAT_MAX_MESSAGE_LEN);
      const hasAttachment = body.attachment && typeof body.attachment === "object";

      if (!UUID_REGEX.test(conversationId)) {
        return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
      }
      if (!content && !hasAttachment) {
        return jsonResponse({ ok: false, error: "Reply text or attachment is required." }, 400);
      }

      const { data: conv } = await supabase
        .from("chat_private_conversations")
        .select("*")
        .eq("id", conversationId)
        .maybeSingle();

      if (!conv) {
        return jsonResponse({ ok: false, error: "Conversation not found." }, 404);
      }

      const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? ""))
        ? String(body.reply_to_id)
        : null;
      const forwardedFrom =
        typeof body.forwarded_from_sender === "string"
          ? body.forwarded_from_sender.trim().slice(0, 40) || null
          : null;

      let replyPreviewSender: string | null = null;
      let replyPreviewText: string | null = null;
      if (replyToId) {
        const { data: parent } = await supabase
          .from("chat_private_messages")
          .select("sender_name, content, is_deleted")
          .eq("id", replyToId)
          .eq("conversation_id", conversationId)
          .maybeSingle();
        if (parent) {
          replyPreviewSender = String(parent.sender_name ?? "");
          replyPreviewText = parent.is_deleted
            ? "Message deleted"
            : String(parent.content ?? "").slice(0, 120);
        }
      }

      const nowMs = Date.now();
      const nowIso = new Date(nowMs).toISOString();
      const expiresAtIso = new Date(nowMs + CHAT_RETENTION_MS).toISOString();

      const { data: inserted, error: insErr } = await supabase
        .from("chat_private_messages")
        .insert({
          client_message_id: crypto.randomUUID(),
          conversation_id: conversationId,
          sender_installation_id: null,
          sender_name: "Admin",
          sender_role: "admin",
          content: content || "[Attachment]",
          reply_to_id: replyToId,
          reply_preview_sender: replyPreviewSender,
          reply_preview_text: replyPreviewText,
          forwarded_from_sender: forwardedFrom,
          created_at: nowIso,
          expires_at: expiresAtIso,
        })
        .select("*")
        .single();

      if (insErr || !inserted) {
        return jsonResponse({ ok: false, error: "Failed to send admin private reply." }, 500);
      }

      try {
        await supabase
          .from("chat_typing_status")
          .delete()
          .eq("typer_key", "admin:panel");
      } catch {
        // Ignore typing cleanup failure
      }

      const uploaded = await chatUploadOptionalAttachment(
        supabase,
        "private",
        String(inserted.id),
        String(inserted.expires_at),
        body.attachment,
      );

      await supabase
        .from("chat_private_conversations")
        .update({
          unread_by_user: Number(conv.unread_by_user ?? 0) + 1,
          unread_by_admin: 0,
          status: conv.status === "open" ? "in_progress" : conv.status,
          last_message_preview: (content || "[Attachment]").slice(0, 120),
          last_message_at: nowIso,
          updated_at: nowIso,
        })
        .eq("id", conversationId);

      return jsonResponse({
        ok: true,
        message: { ...inserted, attachments: uploaded ? [uploaded] : [] },
        synced_at: nowIso,
      });
    }

    if (action === "chat_set_typing") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
      const isTyping = Boolean(body.is_typing);
      const conversationId = UUID_REGEX.test(String(body.conversation_id ?? ""))
        ? String(body.conversation_id)
        : null;
      const typerKey = "admin:panel";

      if (!isTyping) {
        await supabase.from("chat_typing_status").delete().eq("typer_key", typerKey);
        return jsonResponse({ ok: true, typing: false });
      }

      if (scope === "private" && !conversationId) {
        return jsonResponse({ ok: true, typing: false });
      }

      await supabase.from("chat_typing_status").upsert(
        {
          typer_key: typerKey,
          scope,
          conversation_id: scope === "private" ? conversationId : null,
          display_name: "Admin",
          sender_role: "admin",
          updated_at: new Date().toISOString(),
        },
        { onConflict: "typer_key" },
      );

      return jsonResponse({ ok: true, typing: true });
    }

    if (action === "chat_edit_message") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
      const messageId = String(body.message_id ?? "").trim();
      const newContent = String(body.content ?? "").trim().slice(0, CHAT_MAX_MESSAGE_LEN);

      if (!UUID_REGEX.test(messageId) || !newContent) {
        return jsonResponse({ ok: false, error: "Valid message_id and content are required." }, 400);
      }

      const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
      const nowIso = new Date().toISOString();

      const { data: updated, error: updErr } = await supabase
        .from(table)
        .update({
          content: newContent,
          is_edited: true,
          edited_at: nowIso,
        })
        .eq("id", messageId)
        .select("*")
        .single();

      if (updErr || !updated) {
        return jsonResponse({ ok: false, error: "Failed to edit message." }, 500);
      }

      return jsonResponse({
        ok: true,
        message: { ...updated, attachments: [] },
        synced_at: nowIso,
      });
    }

    if (action === "chat_delete_message") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
      const messageId = String(body.message_id ?? "").trim();
      if (!UUID_REGEX.test(messageId)) {
        return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
      }

      const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
      const attCol = scope === "private" ? "private_message_id" : "public_message_id";
      const nowIso = new Date().toISOString();

      const { data: atts } = await supabase
        .from("chat_attachments")
        .select("storage_path")
        .eq(attCol, messageId);

      const paths = (atts ?? [])
        .map((a) => String(a.storage_path ?? ""))
        .filter((p) => p.length > 0);
      if (paths.length > 0) {
        await supabase.storage.from("chat-attachments").remove(paths);
        await supabase.from("chat_attachments").delete().eq(attCol, messageId);
      }

      const { error: delErr } = await supabase
        .from(table)
        .update({
          is_deleted: true,
          deleted_at: nowIso,
          deleted_by_role: "admin",
          is_pinned: false,
          pinned_at: null,
          content: "Message deleted by Administrator",
        })
        .eq("id", messageId);

      if (delErr) {
        return jsonResponse({ ok: false, error: "Failed to delete message." }, 500);
      }

      return jsonResponse({ ok: true, deleted: true, synced_at: nowIso });
    }

    if (action === "chat_toggle_pin_message") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
      const messageId = String(body.message_id ?? "").trim();
      const isPinned = Boolean(body.is_pinned);

      if (!UUID_REGEX.test(messageId)) {
        return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
      }

      const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
      const nowIso = new Date().toISOString();

      const { error: pinErr } = await supabase
        .from(table)
        .update({
          is_pinned: isPinned,
          pinned_at: isPinned ? nowIso : null,
        })
        .eq("id", messageId);

      if (pinErr) {
        return jsonResponse({ ok: false, error: "Failed to update pin state." }, 500);
      }

      if (!isPinned) {
        await chatRunPurgeAndCleanup(supabase);
      }

      return jsonResponse({ ok: true, is_pinned: isPinned, synced_at: nowIso });
    }

    if (action === "chat_update_conversation") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const conversationId = String(body.conversation_id ?? "").trim();
      if (!UUID_REGEX.test(conversationId)) {
        return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
      }

      const nowIso = new Date().toISOString();
      const updates: Record<string, unknown> = { updated_at: nowIso };
      let unpinned = false;

      if (typeof body.is_pinned === "boolean") {
        updates.is_pinned = body.is_pinned;
        updates.pinned_at = body.is_pinned ? nowIso : null;
        if (!body.is_pinned) unpinned = true;
      }

      if (typeof body.status === "string") {
        const st = body.status.trim().toLowerCase();
        if (st === "open" || st === "in_progress" || st === "resolved") {
          updates.status = st;
        }
      }

      const { data: updated, error: updErr } = await supabase
        .from("chat_private_conversations")
        .update(updates)
        .eq("id", conversationId)
        .select("*")
        .single();

      if (updErr || !updated) {
        return jsonResponse({ ok: false, error: "Failed to update conversation." }, 500);
      }

      if (unpinned) {
        await chatRunPurgeAndCleanup(supabase);
      }

      return jsonResponse({ ok: true, conversation: updated, synced_at: nowIso });
    }

    if (action === "chat_delete_conversation") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const conversationId = String(body.conversation_id ?? "").trim();
      if (!UUID_REGEX.test(conversationId)) {
        return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
      }

      const { data: msgs } = await supabase
        .from("chat_private_messages")
        .select("id")
        .eq("conversation_id", conversationId);

      const msgIds = (msgs ?? []).map((m) => String(m.id));
      if (msgIds.length > 0) {
        const { data: atts } = await supabase
          .from("chat_attachments")
          .select("storage_path")
          .in("private_message_id", msgIds);
        const paths = (atts ?? [])
          .map((a) => String(a.storage_path ?? ""))
          .filter((p) => p.length > 0);
        if (paths.length > 0) {
          await supabase.storage.from("chat-attachments").remove(paths);
        }
      }

      const { error: delErr } = await supabase
        .from("chat_private_conversations")
        .delete()
        .eq("id", conversationId);

      if (delErr) {
        return jsonResponse({ ok: false, error: "Failed to delete conversation." }, 500);
      }

      return jsonResponse({ ok: true, deleted: true });
    }

    if (action === "chat_clear_eligible") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const scope = String(body.scope ?? "all").toLowerCase();
      const nowIso = new Date().toISOString();

      if (scope === "public" || scope === "all") {
        const { data: pubMsgs } = await supabase
          .from("chat_public_messages")
          .select("id")
          .eq("is_pinned", false);
        const pubIds = (pubMsgs ?? []).map((m) => String(m.id));
        if (pubIds.length > 0) {
          const { data: atts } = await supabase
            .from("chat_attachments")
            .select("storage_path")
            .in("public_message_id", pubIds);
          const paths = (atts ?? [])
            .map((a) => String(a.storage_path ?? ""))
            .filter((p) => p.length > 0);
          if (paths.length > 0) {
            await supabase.storage.from("chat-attachments").remove(paths);
          }
          await supabase
            .from("chat_public_messages")
            .delete()
            .eq("is_pinned", false);
        }
      }

      if (scope === "private" || scope === "all") {
        const { data: unpinnedConvs } = await supabase
          .from("chat_private_conversations")
          .select("id")
          .eq("is_pinned", false);
        const convIds = (unpinnedConvs ?? []).map((c) => String(c.id));
        if (convIds.length > 0) {
          const { data: privMsgs } = await supabase
            .from("chat_private_messages")
            .select("id")
            .in("conversation_id", convIds)
            .eq("is_pinned", false);
          const privIds = (privMsgs ?? []).map((m) => String(m.id));
          if (privIds.length > 0) {
            const { data: atts } = await supabase
              .from("chat_attachments")
              .select("storage_path")
              .in("private_message_id", privIds);
            const paths = (atts ?? [])
              .map((a) => String(a.storage_path ?? ""))
              .filter((p) => p.length > 0);
            if (paths.length > 0) {
              await supabase.storage.from("chat-attachments").remove(paths);
            }
            await supabase
              .from("chat_private_messages")
              .delete()
              .in("id", privIds);
          }
        }
      }

      await chatRunPurgeAndCleanup(supabase);
      return jsonResponse({ ok: true, cleared: true, scope, synced_at: nowIso });
    }

    if (action === "chat_reports") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const { data: reports, error: repErr } = await supabase
        .from("chat_reports")
        .select("*")
        .order("created_at", { ascending: false })
        .limit(100);

      if (repErr) {
        return jsonResponse({ ok: false, error: "Failed to load chat reports." }, 500);
      }

      return jsonResponse({
        ok: true,
        reports: reports ?? [],
        synced_at: new Date().toISOString(),
      });
    }

    if (action === "chat_resolve_report") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

      const reportId = String(body.report_id ?? "").trim();
      const rawStatus = String(body.status ?? "reviewed").trim().toLowerCase();
      const status =
        rawStatus === "dismissed" || rawStatus === "actioned" || rawStatus === "reviewed"
          ? rawStatus
          : "reviewed";
      const deleteMessage = Boolean(body.delete_message);
      const muteSender = Boolean(body.mute_sender);

      if (!UUID_REGEX.test(reportId)) {
        return jsonResponse({ ok: false, error: "Valid report_id is required." }, 400);
      }

      const { data: report } = await supabase
        .from("chat_reports")
        .select("*")
        .eq("id", reportId)
        .maybeSingle();

      if (!report) {
        return jsonResponse({ ok: false, error: "Report not found." }, 404);
      }

      const nowIso = new Date().toISOString();
      const table =
        report.scope === "private" ? "chat_private_messages" : "chat_public_messages";

      if (deleteMessage || muteSender) {
        const { data: msg } = await supabase
          .from(table)
          .select("id, sender_installation_id")
          .eq("id", report.message_id)
          .maybeSingle();

        if (deleteMessage && msg) {
          await supabase
            .from(table)
            .update({
              is_deleted: true,
              deleted_at: nowIso,
              deleted_by_role: "admin",
              is_pinned: false,
              pinned_at: null,
              content: "Message removed by Administrator",
            })
            .eq("id", msg.id);
        }

        if (muteSender && msg?.sender_installation_id) {
          await supabase
            .from("chat_users")
            .update({ is_muted: true, updated_at: nowIso })
            .eq("installation_id", msg.sender_installation_id);
        }
      }

      await supabase
        .from("chat_reports")
        .update({ status, resolved_at: nowIso })
        .eq("id", reportId);

      return jsonResponse({ ok: true, resolved: true, status, synced_at: nowIso });
    }

    return jsonResponse({ ok: false, error: `Unknown admin action: ${action}` }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Unexpected server error.";
    return jsonResponse({ ok: false, error: message }, 500);
  }
});
