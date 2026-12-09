// Supabase Edge Function: ctecs-admin-auth
// Passcode-only Admin Dashboard authentication backed exclusively by CTECS_ADMIN_PASSCODE.
// - No admin registration, no username/email, no initial passcode setup.
// - Constant-time SHA-256 comparison to prevent timing side-channels.
// - Database-persisted rate limiting & lockout against brute-force attacks.
// - Opaque 256-bit session tokens stored only as SHA-256 hashes with sliding inactivity expiry.

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const MAX_FAILED_ATTEMPTS = 5;
const ATTEMPT_WINDOW_MS = 15 * 60 * 1000; // 15 minutes
const LOCKOUT_DURATION_MS = 15 * 60 * 1000; // 15 minutes
const INACTIVITY_EXPIRY_MS = 30 * 60 * 1000; // 30 minutes sliding expiry
const ABSOLUTE_SESSION_MAX_MS = 8 * 60 * 60 * 1000; // 8 hours hard cap

const JSON_HEADERS: Record<string, string> = {
  "Content-Type": "application/json",
  "Cache-Control": "no-store, no-cache, must-revalidate",
  "Pragma": "no-cache",
  "X-Content-Type-Options": "nosniff",
};

function jsonResponse(payload: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(payload), { status, headers: JSON_HEADERS });
}

async function sha256Bytes(value: string): Promise<Uint8Array> {
  const data = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return new Uint8Array(digest);
}

async function sha256Hex(value: string): Promise<string> {
  const bytes = await sha256Bytes(value);
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function constantTimeEquals(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a[i] ^ b[i];
  }
  return diff === 0;
}

function generateSecureToken(): string {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function getServiceClient() {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const secretKey =
    Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ??
    Deno.env.get("SUPABASE_SECRET_KEY") ??
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ??
    "";
  if (!supabaseUrl || !secretKey) {
    throw new Error("Server database configuration is unavailable.");
  }
  return createClient(supabaseUrl, secretKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

async function resolveClientFingerprint(req: Request): Promise<string> {
  const rawIp =
    req.headers.get("cf-connecting-ip") ??
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ??
    req.headers.get("x-real-ip") ??
    "unknown";
  const ua = (req.headers.get("user-agent") ?? "").slice(0, 80);
  return (await sha256Hex(`${rawIp}|${ua}`)).slice(0, 32);
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed." }, 405);
  }

  let supabase;
  try {
    supabase = getServiceClient();
  } catch {
    return jsonResponse({ ok: false, error: "Admin backend is not configured." }, 503);
  }

  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid request payload." }, 400);
  }

  const action = String(body.action ?? "login").trim().toLowerCase();
  const clientKey = await resolveClientFingerprint(req);

  // ------------------------------------------------------------------
  // Action: LOGOUT
  // ------------------------------------------------------------------
  if (action === "logout") {
    const authHeader = req.headers.get("Authorization") ?? "";
    const rawToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
    if (rawToken.length >= 32) {
      const tokenHash = await sha256Hex(rawToken);
      const { data: sessionRow } = await supabase
        .from("admin_sessions")
        .update({ revoked_at: new Date().toISOString() })
        .eq("token_hash", tokenHash)
        .is("revoked_at", null)
        .select("id")
        .maybeSingle();

      await supabase.from("admin_audit_logs").insert({
        session_id: sessionRow?.id ?? null,
        action: "ADMIN_LOGOUT",
        target_resource: "admin_sessions",
        client_fingerprint: clientKey,
        details: { revoked: Boolean(sessionRow?.id) },
      });
    }
    return jsonResponse({ ok: true, message: "Signed out." }, 200);
  }

  // ------------------------------------------------------------------
  // Action: VALIDATE SESSION
  // ------------------------------------------------------------------
  if (action === "validate") {
    const authHeader = req.headers.get("Authorization") ?? "";
    const rawToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
    if (rawToken.length < 32) {
      return jsonResponse({ ok: false, valid: false, error: "Session required." }, 401);
    }
    const tokenHash = await sha256Hex(rawToken);
    const nowIso = new Date().toISOString();
    const { data: sessionRow } = await supabase
      .from("admin_sessions")
      .select("id, expires_at, absolute_expires_at, revoked_at")
      .eq("token_hash", tokenHash)
      .maybeSingle();

    if (
      !sessionRow ||
      sessionRow.revoked_at ||
      sessionRow.expires_at <= nowIso ||
      sessionRow.absolute_expires_at <= nowIso
    ) {
      return jsonResponse({ ok: false, valid: false, error: "Session expired." }, 401);
    }

    const nextExpires = new Date(
      Math.min(Date.now() + INACTIVITY_EXPIRY_MS, Date.parse(sessionRow.absolute_expires_at))
    ).toISOString();

    await supabase
      .from("admin_sessions")
      .update({ last_activity_at: nowIso, expires_at: nextExpires })
      .eq("id", sessionRow.id);

    return jsonResponse({
      ok: true,
      valid: true,
      expires_at: nextExpires,
      inactivity_timeout_seconds: Math.floor(INACTIVITY_EXPIRY_MS / 1000),
    });
  }

  // ------------------------------------------------------------------
  // Action: LOGIN (Passcode-Only via CTECS_ADMIN_PASSCODE)
  // ------------------------------------------------------------------
  if (action !== "login") {
    return jsonResponse({ ok: false, error: "Unsupported auth action." }, 400);
  }

  const expectedPasscode = (Deno.env.get("CTECS_ADMIN_PASSCODE") ?? "").trim();
  if (!expectedPasscode) {
    return jsonResponse(
      { ok: false, error: "Admin passcode secret is not configured on the server." },
      503
    );
  }

  // 1. Check DB-persisted brute-force lockout before validating passcode
  const nowMs = Date.now();
  const nowIso = new Date(nowMs).toISOString();
  const { data: attemptRow } = await supabase
    .from("admin_login_attempts")
    .select("*")
    .eq("client_key", clientKey)
    .maybeSingle();

  if (attemptRow?.locked_until && Date.parse(attemptRow.locked_until) > nowMs) {
    const retryAfterSeconds = Math.max(
      1,
      Math.ceil((Date.parse(attemptRow.locked_until) - nowMs) / 1000)
    );
    await supabase.from("admin_audit_logs").insert({
      action: "ADMIN_LOGIN_LOCKED",
      target_resource: "admin_auth",
      client_fingerprint: clientKey,
      details: { retry_after_seconds: retryAfterSeconds },
    });
    return jsonResponse(
      {
        ok: false,
        locked: true,
        retry_after_seconds: retryAfterSeconds,
        error: `Too many failed attempts. Try again in ${Math.ceil(retryAfterSeconds / 60)} min.`,
      },
      429
    );
  }

  const submittedPasscode = typeof body.passcode === "string" ? body.passcode.trim() : "";
  if (!submittedPasscode || submittedPasscode.length > 256) {
    return jsonResponse({ ok: false, error: "Passcode is required." }, 400);
  }

  // 2. Constant-time SHA-256 comparison (both hashed to fixed 32-byte digests so length cannot leak)
  const [expectedHash, submittedHash] = await Promise.all([
    sha256Bytes(expectedPasscode),
    sha256Bytes(submittedPasscode),
  ]);
  const isValid = constantTimeEquals(expectedHash, submittedHash);

  if (!isValid) {
    const windowExpired =
      !attemptRow || nowMs - Date.parse(attemptRow.first_failed_at) > ATTEMPT_WINDOW_MS;
    const nextCount = windowExpired ? 1 : Number(attemptRow.failed_count ?? 0) + 1;
    const shouldLock = nextCount >= MAX_FAILED_ATTEMPTS;
    const lockedUntilIso = shouldLock
      ? new Date(nowMs + LOCKOUT_DURATION_MS).toISOString()
      : null;

    await supabase.from("admin_login_attempts").upsert({
      client_key: clientKey,
      failed_count: nextCount,
      first_failed_at: windowExpired ? nowIso : attemptRow.first_failed_at,
      last_failed_at: nowIso,
      locked_until: lockedUntilIso,
    });

    await supabase.from("admin_audit_logs").insert({
      action: shouldLock ? "ADMIN_LOGIN_LOCKOUT_TRIGGERED" : "ADMIN_LOGIN_FAILED",
      target_resource: "admin_auth",
      client_fingerprint: clientKey,
      details: { attempt_count: nextCount, locked: shouldLock },
    });

    if (shouldLock) {
      return jsonResponse(
        {
          ok: false,
          locked: true,
          retry_after_seconds: Math.floor(LOCKOUT_DURATION_MS / 1000),
          error: "Too many failed attempts. Temporarily locked for 15 minutes.",
        },
        429
      );
    }

    const remaining = Math.max(0, MAX_FAILED_ATTEMPTS - nextCount);
    return jsonResponse(
      {
        ok: false,
        remaining_attempts: remaining,
        error: "Invalid passcode.",
      },
      401
    );
  }

  // 3. Passcode verified — clear failed attempts, mint opaque 256-bit token, persist hash only
  await supabase.from("admin_login_attempts").delete().eq("client_key", clientKey);

  const rawToken = generateSecureToken();
  const tokenHash = await sha256Hex(rawToken);
  const expiresAtIso = new Date(nowMs + INACTIVITY_EXPIRY_MS).toISOString();
  const absoluteExpiresAtIso = new Date(nowMs + ABSOLUTE_SESSION_MAX_MS).toISOString();
  const deviceLabel = String(body.device_label ?? "CTECS Android").slice(0, 80);

  const { data: createdSession, error: insertError } = await supabase
    .from("admin_sessions")
    .insert({
      token_hash: tokenHash,
      client_fingerprint: clientKey,
      device_label: deviceLabel,
      created_at: nowIso,
      last_activity_at: nowIso,
      expires_at: expiresAtIso,
      absolute_expires_at: absoluteExpiresAtIso,
    })
    .select("id")
    .single();

  if (insertError || !createdSession) {
    return jsonResponse({ ok: false, error: "Failed to initialize admin session." }, 500);
  }

  await supabase.from("admin_audit_logs").insert({
    session_id: createdSession.id,
    action: "ADMIN_LOGIN_SUCCESS",
    target_resource: "admin_sessions",
    client_fingerprint: clientKey,
    details: { device_label: deviceLabel },
  });

  return jsonResponse({
    ok: true,
    session_token: rawToken,
    expires_at: expiresAtIso,
    absolute_expires_at: absoluteExpiresAtIso,
    inactivity_timeout_seconds: Math.floor(INACTIVITY_EXPIRY_MS / 1000),
  });
});
