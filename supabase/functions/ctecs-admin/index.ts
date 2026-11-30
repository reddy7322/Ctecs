// Supabase Edge Function: ctecs-admin
// Server-side administrator authentication (PBKDF2-SHA256 salted hashing, expiring
// revocable sessions, passcode change) and authenticated Admin Dashboard queries.
//
// Security:
// - NEVER uses wildcard CORS on authenticated responses.
// - Initial administrator passcode is bootstrapped exclusively on the server via
//   Supabase secret CTECS_ADMIN_INITIAL_PASSCODE (never hardcoded in Android code or APK).
// - Every admin data action strictly verifies the Bearer session token in admin_sessions.

import { createClient, SupabaseClient } from "https://esm.sh/@supabase/supabase-js@2";

const PBKDF2_ITERATIONS = 100_000;
const SESSION_TTL_MS = 12 * 60 * 60 * 1000; // 12 hours
const MAX_FAILED_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000; // 15 minutes
const LOGIN_WINDOW_MS = 5 * 60 * 1000;
const MAX_LOGIN_HITS_PER_WINDOW = 15;
const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const MAX_RATE_LIMIT_ENTRIES = 10_000;
const loginHits = new Map<string, { count: number; resetAt: number }>();

function pruneRateLimitMap(
  map: Map<string, { count: number; resetAt: number }>,
  now: number
) {
  if (map.size <= MAX_RATE_LIMIT_ENTRIES / 2) return;
  for (const [k, v] of map) {
    if (now >= v.resetAt) map.delete(k);
  }
  while (map.size >= MAX_RATE_LIMIT_ENTRIES) {
    const oldestKey = map.keys().next().value;
    if (oldestKey === undefined) break;
    map.delete(oldestKey);
  }
}

function jsonResponse(body: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}

function checkLoginRateLimit(clientIp: string): boolean {
  const now = Date.now();
  pruneRateLimitMap(loginHits, now);
  const entry = loginHits.get(clientIp);
  if (!entry || now >= entry.resetAt) {
    loginHits.set(clientIp, { count: 1, resetAt: now + LOGIN_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_LOGIN_HITS_PER_WINDOW) {
    return false;
  }
  entry.count += 1;
  return true;
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

function base64ToBytes(b64: string): Uint8Array {
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function bytesToBase64Url(bytes: Uint8Array): string {
  return bytesToBase64(bytes)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
}

function constantTimeBytesEqual(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a[i] ^ b[i];
  }
  return diff === 0;
}

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(value)
  );
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function derivePbkdf2(
  passcode: string,
  salt: Uint8Array,
  iterations: number
): Promise<Uint8Array> {
  const keyMaterial = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(passcode),
    { name: "PBKDF2" },
    false,
    ["deriveBits"]
  );
  const bits = await crypto.subtle.deriveBits(
    {
      name: "PBKDF2",
      salt,
      iterations,
      hash: "SHA-256",
    },
    keyMaterial,
    256
  );
  return new Uint8Array(bits);
}

async function hashPasscode(passcode: string): Promise<string> {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const derived = await derivePbkdf2(passcode, salt, PBKDF2_ITERATIONS);
  return `pbkdf2_sha256$${PBKDF2_ITERATIONS}$${bytesToBase64(salt)}$${bytesToBase64(derived)}`;
}

async function verifyPasscode(
  passcode: string,
  storedHash: string
): Promise<boolean> {
  const parts = storedHash.split("$");
  if (parts.length !== 4 || parts[0] !== "pbkdf2_sha256") {
    return false;
  }
  const iterations = Number(parts[1]);
  if (!Number.isFinite(iterations) || iterations < 10_000) {
    return false;
  }
  const salt = base64ToBytes(parts[2]);
  const expected = base64ToBytes(parts[3]);
  const derived = await derivePbkdf2(passcode, salt, iterations);
  return constantTimeBytesEqual(derived, expected);
}

function getServiceClient(): SupabaseClient {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  // Prefer Supabase's built-in SUPABASE_SERVICE_ROLE_KEY for PostgREST/Storage compatibility,
  // falling back to CTECS_SUPABASE_SECRET_KEY / SUPABASE_SECRET_KEY.
  const serviceKey =
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ||
    Deno.env.get("SUPABASE_SECRET_KEY") ||
    "";
  if (!supabaseUrl || !serviceKey) {
    throw new Error("Supabase server configuration is incomplete.");
  }
  return createClient(supabaseUrl, serviceKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

async function ensureBootstrapAdminAccount(client: SupabaseClient) {
  const { data: existing, error } = await client
    .from("admin_accounts")
    .select("*")
    .eq("username", "admin")
    .maybeSingle();

  if (error) {
    throw new Error(error.message);
  }

  const bootstrapPasscode = (
    Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? ""
  ).trim();

  if (existing) {
    // If admin has not yet changed passcode in-app and bootstrap secret was updated, sync hash cleanly
    if (
      !existing.passcode_changed_at &&
      bootstrapPasscode.length > 0 &&
      !(await verifyPasscode(bootstrapPasscode, String(existing.passcode_hash)))
    ) {
      const updatedHash = await hashPasscode(bootstrapPasscode);
      const { data: synced } = await client
        .from("admin_accounts")
        .update({
          passcode_hash: updatedHash,
          failed_attempts: 0,
          locked_until: null,
          updated_at: new Date().toISOString(),
        })
        .eq("id", existing.id)
        .select("*")
        .single();
      return synced ?? { ...existing, passcode_hash: updatedHash };
    }
    return existing;
  }

  if (!bootstrapPasscode) {
    throw new Error(
      "Admin bootstrap credential is not configured on the server. Set CTECS_ADMIN_INITIAL_PASSCODE in Supabase Edge Function secrets."
    );
  }

  const hashed = await hashPasscode(bootstrapPasscode);
  const { data: inserted, error: insertErr } = await client
    .from("admin_accounts")
    .insert({
      username: "admin",
      passcode_hash: hashed,
      must_change_passcode: true,
    })
    .select("*")
    .single();

  if (insertErr || !inserted) {
    throw new Error(insertErr?.message ?? "Failed to initialize admin account");
  }
  return inserted;
}

async function requireAdminSession(
  req: Request,
  client: SupabaseClient
): Promise<
  | {
      ok: true;
      sessionId: string;
      adminId: string;
      expiresAt: string;
    }
  | { ok: false; response: Response }
> {
  const authHeader = req.headers.get("Authorization") ?? "";
  const token = authHeader.startsWith("Bearer ")
    ? authHeader.slice("Bearer ".length).trim()
    : "";

  if (token.length < 24) {
    return {
      ok: false,
      response: jsonResponse({ ok: false, error: "Authentication required" }, 401),
    };
  }

  const tokenHash = await sha256Hex(token);
  const nowIso = new Date().toISOString();

  const { data: session, error } = await client
    .from("admin_sessions")
    .select("id, admin_id, expires_at, revoked_at")
    .eq("token_hash", tokenHash)
    .is("revoked_at", null)
    .gt("expires_at", nowIso)
    .maybeSingle();

  if (error || !session) {
    return {
      ok: false,
      response: jsonResponse(
        { ok: false, error: "Session invalid or expired" },
        401
      ),
    };
  }

  await client
    .from("admin_sessions")
    .update({ last_used_at: nowIso })
    .eq("id", session.id);

  return {
    ok: true,
    sessionId: session.id,
    adminId: session.admin_id,
    expiresAt: session.expires_at,
  };
}

function getDateCutoffIso(dateRange: string): string | null {
  const now = Date.now();
  switch (dateRange) {
    case "24h":
      return new Date(now - 24 * 60 * 60 * 1000).toISOString();
    case "7d":
      return new Date(now - 7 * 24 * 60 * 60 * 1000).toISOString();
    case "30d":
      return new Date(now - 30 * 24 * 60 * 60 * 1000).toISOString();
    default:
      return null;
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "GET") {
    return jsonResponse({ ok: true, service: "ctecs-admin" }, 200);
  }
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid JSON payload" }, 400);
  }

  const action = String(body.action ?? "").trim();
  if (action === "health") {
    return jsonResponse({ ok: true, service: "ctecs-admin" }, 200);
  }

  let client: SupabaseClient;
  try {
    client = getServiceClient();
  } catch (err) {
    console.error("[ctecs-admin] service client init failed:", err);
    return jsonResponse({ ok: false, error: "Service configuration unavailable" }, 503);
  }

  const now = Date.now();
  const nowIso = new Date(now).toISOString();

  // 1. Admin Login (server-side salted PBKDF2 verification + expiring session token)
  if (action === "login") {
    const clientIp =
      req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
    if (!checkLoginRateLimit(clientIp)) {
      return jsonResponse(
        { ok: false, error: "Too many login attempts. Try again later." },
        429
      );
    }

    const passcode = typeof body.passcode === "string" ? body.passcode.trim() : "";
    if (!passcode) {
      return jsonResponse({ ok: false, error: "Passcode is required" }, 400);
    }

    let adminAccount: Record<string, unknown>;
    try {
      adminAccount = await ensureBootstrapAdminAccount(client);
    } catch (err) {
      console.error("[ctecs-admin] bootstrap account error:", err);
      return jsonResponse({ ok: false, error: "Authentication service temporarily unavailable" }, 503);
    }

    if (
      adminAccount.locked_until &&
      new Date(String(adminAccount.locked_until)).getTime() > now
    ) {
      return jsonResponse(
        {
          ok: false,
          error: "Account temporarily locked due to repeated failed attempts.",
        },
        423
      );
    }

    const valid = await verifyPasscode(
      passcode,
      String(adminAccount.passcode_hash)
    );
    if (!valid) {
      const nextFailed = Number(adminAccount.failed_attempts ?? 0) + 1;
      const lockedUntil =
        nextFailed >= MAX_FAILED_ATTEMPTS
          ? new Date(now + LOCKOUT_MS).toISOString()
          : null;
      await client
        .from("admin_accounts")
        .update({
          failed_attempts: nextFailed,
          locked_until: lockedUntil,
          updated_at: nowIso,
        })
        .eq("id", adminAccount.id);

      return jsonResponse({ ok: false, error: "Invalid administrator passcode" }, 401);
    }

    await client
      .from("admin_accounts")
      .update({
        failed_attempts: 0,
        locked_until: null,
        updated_at: nowIso,
      })
      .eq("id", adminAccount.id);
    await client.rpc("purge_expired_admin_sessions");

    const rawToken = bytesToBase64Url(crypto.getRandomValues(new Uint8Array(32)));
    const tokenHash = await sha256Hex(rawToken);
    const expiresAt = new Date(now + SESSION_TTL_MS).toISOString();

    const { error: sessionErr } = await client.from("admin_sessions").insert({
      admin_id: adminAccount.id,
      token_hash: tokenHash,
      expires_at: expiresAt,
      last_used_at: nowIso,
    });

    if (sessionErr) {
      console.error("[ctecs-admin] session insert error:", sessionErr);
      return jsonResponse({ ok: false, error: "Unable to create admin session" }, 500);
    }

    return jsonResponse({
      ok: true,
      session_token: rawToken,
      expires_at: expiresAt,
      must_change_passcode: Boolean(adminAccount.must_change_passcode),
    });
  }

  // All remaining actions strictly require a valid, unexpired server session
  const authCheck = await requireAdminSession(req, client);
  if (!authCheck.ok) {
    return authCheck.response;
  }

  // 2. Validate session
  if (action === "validate_session") {
    const { data: acct } = await client
      .from("admin_accounts")
      .select("must_change_passcode")
      .eq("id", authCheck.adminId)
      .maybeSingle();

    return jsonResponse({
      ok: true,
      expires_at: authCheck.expiresAt,
      must_change_passcode: Boolean(acct?.must_change_passcode),
    });
  }

  // 3. Logout (revoke current server session)
  if (action === "logout") {
    await client
      .from("admin_sessions")
      .update({ revoked_at: nowIso })
      .eq("id", authCheck.sessionId);

    return jsonResponse({ ok: true, logged_out: true });
  }

  // 4. Change Passcode (verify current passcode, store new PBKDF2-SHA256 hash, revoke other sessions)
  if (action === "change_passcode") {
    const currentPasscode =
      typeof body.current_passcode === "string" ? body.current_passcode.trim() : "";
    const newPasscode =
      typeof body.new_passcode === "string" ? body.new_passcode.trim() : "";

    if (!currentPasscode || newPasscode.length < 6) {
      return jsonResponse(
        {
          ok: false,
          error: "Current passcode and a new passcode (minimum 6 characters) are required.",
        },
        400
      );
    }
    if (currentPasscode === newPasscode) {
      return jsonResponse(
        { ok: false, error: "New passcode must be different from the current passcode." },
        400
      );
    }

    const { data: adminAccount, error: acctErr } = await client
      .from("admin_accounts")
      .select("id, passcode_hash")
      .eq("id", authCheck.adminId)
      .single();

    if (acctErr || !adminAccount) {
      return jsonResponse({ ok: false, error: "Admin account not found" }, 404);
    }

    const currentValid = await verifyPasscode(
      currentPasscode,
      adminAccount.passcode_hash
    );
    if (!currentValid) {
      return jsonResponse({ ok: false, error: "Current passcode is incorrect" }, 401);
    }

    const nextHash = await hashPasscode(newPasscode);
    const { error: updateErr } = await client
      .from("admin_accounts")
      .update({
        passcode_hash: nextHash,
        must_change_passcode: false,
        passcode_changed_at: nowIso,
        updated_at: nowIso,
      })
      .eq("id", authCheck.adminId);

    if (updateErr) {
      console.error("[ctecs-admin] passcode update error:", updateErr);
      return jsonResponse({ ok: false, error: "Unable to update administrator passcode" }, 500);
    }

    await client
      .from("admin_sessions")
      .update({ revoked_at: nowIso })
      .eq("admin_id", authCheck.adminId)
      .neq("id", authCheck.sessionId)
      .is("revoked_at", null);

    return jsonResponse({ ok: true, passcode_changed: true, updated_at: nowIso });
  }

  await client.rpc("purge_expired_device_locations");

  // 5. Dashboard Overview Statistics + Separate Stable & Beta Tracking
  if (action === "dashboard_overview") {
    const dateRange = String(body.date_range ?? "all").toLowerCase();
    const channelFilter = String(body.channel ?? "all").toLowerCase();
    const cutoffIso = getDateCutoffIso(dateRange);
    const cutoffMs = cutoffIso ? new Date(cutoffIso).getTime() : null;
    const recent24hMs = now - 24 * 60 * 60 * 1000;
    const active30dMs = now - 30 * 24 * 60 * 60 * 1000;

    const [{ data: installations, error: instErr }, { data: locations }, { data: releases }] =
      await Promise.all([
        client
          .from("app_installations")
          .select(
            "installation_id, app_version, release_channel, update_status, installed_at, last_active_at"
          ),
        client
          .from("device_locations")
          .select("installation_id, expires_at")
          .gt("expires_at", nowIso),
        client
          .from("release_channels")
          .select("channel, version_name, version_code, tag_name, is_latest, published_at")
          .order("published_at", { ascending: false }),
      ]);

    if (instErr) {
      console.error("[ctecs-admin] overview query error:", instErr);
      return jsonResponse({ ok: false, error: "Unable to load dashboard overview" }, 500);
    }

    const allInstalls = installations ?? [];
    const locationSet = new Set(
      (locations ?? []).map((l) => String(l.installation_id))
    );

    const filteredInstalls = allInstalls.filter((row) => {
      if (channelFilter === "stable" && row.release_channel !== "stable") {
        return false;
      }
      if (channelFilter === "beta" && row.release_channel !== "beta") {
        return false;
      }
      return true;
    });

    const activeThresholdMs = cutoffMs ?? active30dMs;
    const newThresholdMs = cutoffMs ?? recent24hMs;

    const totalInstallations = filteredInstalls.length;
    const activeDevices = filteredInstalls.filter(
      (r) => new Date(r.last_active_at).getTime() >= activeThresholdMs
    ).length;
    const stableInstallations = allInstalls.filter(
      (r) => r.release_channel === "stable"
    ).length;
    const betaInstallations = allInstalls.filter(
      (r) => r.release_channel === "beta"
    ).length;
    const newInstallations = filteredInstalls.filter(
      (r) => new Date(r.installed_at).getTime() >= newThresholdMs
    ).length;
    const recentlyActiveDevices = filteredInstalls.filter(
      (r) => new Date(r.last_active_at).getTime() >= recent24hMs
    ).length;
    const devicesWithAvailableLocation = filteredInstalls.filter((r) =>
      locationSet.has(String(r.installation_id))
    ).length;

    const buildChannelSummary = (channel: "stable" | "beta") => {
      const subset = allInstalls.filter((r) => r.release_channel === channel);
      const latestRelease =
        (releases ?? []).find((r) => r.channel === channel && r.is_latest) ??
        (releases ?? []).find((r) => r.channel === channel) ??
        null;

      const versionMap = new Map<string, number>();
      for (const row of subset) {
        const v = String(row.app_version || "Unknown");
        versionMap.set(v, (versionMap.get(v) ?? 0) + 1);
      }

      return {
        channel,
        latest_published_version: latestRelease?.version_name ?? null,
        latest_published_tag: latestRelease?.tag_name ?? null,
        latest_published_at: latestRelease?.published_at ?? null,
        total_installations: subset.length,
        new_installations: subset.filter(
          (r) => new Date(r.installed_at).getTime() >= newThresholdMs
        ).length,
        active_devices: subset.filter(
          (r) => new Date(r.last_active_at).getTime() >= activeThresholdMs
        ).length,
        up_to_date_count: subset.filter(
          (r) =>
            r.update_status === "up_to_date" ||
            r.update_status === "updated" ||
            r.update_status === "new_install"
        ).length,
        update_available_count: subset.filter(
          (r) => r.update_status === "update_available"
        ).length,
        version_breakdown: Array.from(versionMap.entries())
          .sort((a, b) => b[1] - a[1])
          .map(([version, count]) => ({ version, count })),
      };
    };

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      date_range: dateRange,
      channel: channelFilter,
      stats: {
        total_installations: totalInstallations,
        active_devices: activeDevices,
        stable_installations: stableInstallations,
        beta_installations: betaInstallations,
        new_installations: newInstallations,
        recently_active_devices: recentlyActiveDevices,
        devices_with_available_location: devicesWithAvailableLocation,
      },
      stable_tracking: buildChannelSummary("stable"),
      beta_tracking: buildChannelSummary("beta"),
    });
  }

  // 6. Searchable / Filterable Installations List
  if (action === "installations") {
    const dateRange = String(body.date_range ?? "all").toLowerCase();
    const channelFilter = String(body.channel ?? "all").toLowerCase();
    const search = String(body.search ?? "").trim().toLowerCase();
    const limit = Math.min(200, Math.max(1, Number(body.limit ?? 100) || 100));
    const cutoffIso = getDateCutoffIso(dateRange);

    let query = client
      .from("app_installations")
      .select(
        `
        installation_id,
        app_version,
        app_version_code,
        release_channel,
        previous_app_version,
        update_status,
        installed_at,
        last_active_at,
        last_updated_at,
        device_information (
          manufacturer,
          model,
          android_version,
          android_sdk_int
        ),
        device_locations (
          latitude,
          longitude,
          approximate_location,
          accuracy_meters,
          location_captured_at,
          expires_at
        )
      `
      )
      .order("last_active_at", { ascending: false })
      .limit(limit);

    if (channelFilter === "stable" || channelFilter === "beta") {
      query = query.eq("release_channel", channelFilter);
    }
    if (cutoffIso) {
      query = query.gte("last_active_at", cutoffIso);
    }

    const { data, error } = await query;
    if (error) {
      console.error("[ctecs-admin] installations query error:", error);
      return jsonResponse({ ok: false, error: "Unable to load installation records" }, 500);
    }

    const mapped = (data ?? [])
      .map((row: Record<string, unknown>) => {
        const devRaw = Array.isArray(row.device_information)
          ? row.device_information[0]
          : row.device_information;
        const dev = (devRaw as Record<string, unknown> | null) ?? {};

        const locRaw = Array.isArray(row.device_locations)
          ? row.device_locations[0]
          : row.device_locations;
        const loc = locRaw as Record<string, unknown> | null;
        const validLoc =
          loc &&
          loc.expires_at &&
          new Date(String(loc.expires_at)).getTime() > now
            ? {
                latitude: Number(loc.latitude),
                longitude: Number(loc.longitude),
                approximate_location: loc.approximate_location ?? null,
                accuracy_meters: loc.accuracy_meters ?? null,
                location_captured_at: loc.location_captured_at ?? null,
              }
            : null;

        return {
          installation_id: String(row.installation_id),
          app_version: String(row.app_version),
          app_version_code: Number(row.app_version_code ?? 0),
          release_channel: String(row.release_channel),
          previous_app_version: row.previous_app_version ?? null,
          update_status: String(row.update_status ?? "unknown"),
          installed_at: String(row.installed_at),
          last_active_at: String(row.last_active_at),
          last_updated_at: row.last_updated_at ?? null,
          device_manufacturer: String(dev.manufacturer ?? "Unknown"),
          device_model: String(dev.model ?? "Unknown"),
          android_version: String(dev.android_version ?? "Unknown"),
          android_sdk_int: dev.android_sdk_int ?? null,
          has_location: validLoc !== null,
          location: validLoc,
        };
      })
      .filter((item) => {
        if (!search) return true;
        return (
          item.installation_id.toLowerCase().includes(search) ||
          item.app_version.toLowerCase().includes(search) ||
          item.release_channel.toLowerCase().includes(search) ||
          item.device_manufacturer.toLowerCase().includes(search) ||
          item.device_model.toLowerCase().includes(search) ||
          item.android_version.toLowerCase().includes(search) ||
          item.update_status.toLowerCase().includes(search)
        );
      });

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      count: mapped.length,
      installations: mapped,
    });
  }

  // 7. Device Detail + Recent Activity
  if (action === "device_detail") {
    const installationId = String(body.installation_id ?? "").trim();
    if (!UUID_REGEX.test(installationId)) {
      return jsonResponse({ ok: false, error: "Invalid installation_id" }, 400);
    }

    const [{ data: row, error }, { data: activity }] = await Promise.all([
      client
        .from("app_installations")
        .select(
          `
          installation_id,
          app_version,
          app_version_code,
          release_channel,
          previous_app_version,
          update_status,
          installed_at,
          last_active_at,
          last_updated_at,
          device_information (
            manufacturer,
            model,
            android_version,
            android_sdk_int
          ),
          device_locations (
            latitude,
            longitude,
            approximate_location,
            accuracy_meters,
            location_captured_at,
            retention_days,
            expires_at
          )
        `
        )
        .eq("installation_id", installationId)
        .maybeSingle(),
      client
        .from("installation_activity")
        .select("event_type, app_version, release_channel, occurred_at")
        .eq("installation_id", installationId)
        .order("occurred_at", { ascending: false })
        .limit(20),
    ]);

    if (error || !row) {
      return jsonResponse({ ok: false, error: "Installation not found" }, 404);
    }

    const devRaw = Array.isArray(row.device_information)
      ? row.device_information[0]
      : row.device_information;
    const dev = (devRaw as Record<string, unknown> | null) ?? {};

    const locRaw = Array.isArray(row.device_locations)
      ? row.device_locations[0]
      : row.device_locations;
    const loc = locRaw as Record<string, unknown> | null;
    const validLoc =
      loc &&
      loc.expires_at &&
      new Date(String(loc.expires_at)).getTime() > now
        ? {
            latitude: Number(loc.latitude),
            longitude: Number(loc.longitude),
            approximate_location: loc.approximate_location ?? null,
            accuracy_meters: loc.accuracy_meters ?? null,
            location_captured_at: loc.location_captured_at ?? null,
            retention_days: loc.retention_days ?? 30,
          }
        : null;

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      device: {
        installation_id: String(row.installation_id),
        app_version: String(row.app_version),
        app_version_code: Number(row.app_version_code ?? 0),
        release_channel: String(row.release_channel),
        previous_app_version: row.previous_app_version ?? null,
        update_status: String(row.update_status ?? "unknown"),
        installed_at: String(row.installed_at),
        last_active_at: String(row.last_active_at),
        last_updated_at: row.last_updated_at ?? null,
        device_manufacturer: String(dev.manufacturer ?? "Unknown"),
        device_model: String(dev.model ?? "Unknown"),
        android_version: String(dev.android_version ?? "Unknown"),
        android_sdk_int: dev.android_sdk_int ?? null,
        has_location: validLoc !== null,
        location: validLoc,
        recent_activity: activity ?? [],
      },
    });
  }

  // 8. Admin-initiated Location Deletion for a Device
  if (action === "delete_device_location") {
    const installationId = String(body.installation_id ?? "").trim();
    if (!UUID_REGEX.test(installationId)) {
      return jsonResponse({ ok: false, error: "Invalid installation_id" }, 400);
    }

    const { error: delErr } = await client
      .from("device_locations")
      .delete()
      .eq("installation_id", installationId);

    if (delErr) {
      console.error("[ctecs-admin] delete location error:", delErr);
      return jsonResponse({ ok: false, error: "Unable to remove device location" }, 500);
    }

    return jsonResponse({
      ok: true,
      deleted: true,
      installation_id: installationId,
      synced_at: nowIso,
    });
  }

  // =========================================================================
  // 9. ADMIN CHAT MANAGEMENT (strictly authenticated via requireAdminSession)
  // =========================================================================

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
  const CHAT_MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024;
  const CHAT_TYPING_TTL_MS = 8_000;

  // Run opportunistic 48h purge + storage cleanup before Admin chat queries
  const runChatPurge = async () => {
    const { data: purgeRes } = await client.rpc("purge_expired_chat_data");
    const paths = Array.isArray((purgeRes as Record<string, unknown> | null)?.deleted_storage_paths)
      ? ((purgeRes as Record<string, unknown>).deleted_storage_paths as string[]).filter(Boolean)
      : [];
    if (paths.length > 0) {
      await client.storage.from("chat-attachments").remove(paths);
    }
    return purgeRes;
  };

  const chatAttachSignedUrls = async (attachments: Array<Record<string, unknown>>) => {
    const out: Array<Record<string, unknown>> = [];
    for (const att of attachments) {
      const path = String(att.storage_path ?? "");
      let signedUrl: string | null = null;
      if (path) {
        const { data } = await client.storage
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
  };

  const chatUploadOptionalAttachment = async (
    scope: "public" | "private",
    messageId: string,
    expiresAtIso: string,
    rawAttachment: unknown
  ): Promise<Record<string, unknown> | null> => {
    if (!rawAttachment || typeof rawAttachment !== "object") return null;
    const att = rawAttachment as Record<string, unknown>;
    const base64Data = typeof att.base64_data === "string" ? att.base64_data.trim() : "";
    const mimeType = typeof att.mime_type === "string" ? att.mime_type.trim().toLowerCase() : "";
    const fileName = typeof att.file_name === "string"
      ? att.file_name.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 80)
      : "attachment";
    if (!base64Data || !CHAT_ALLOWED_MIME_TYPES.has(mimeType)) return null;
    let bytes: Uint8Array;
    try {
      bytes = base64ToBytes(base64Data);
    } catch {
      return null;
    }
    if (bytes.byteLength === 0 || bytes.byteLength > CHAT_MAX_ATTACHMENT_BYTES) return null;

    const storagePath = `${scope}/${messageId}/${crypto.randomUUID()}_${fileName}`;
    const { error: upErr } = await client.storage
      .from("chat-attachments")
      .upload(storagePath, bytes, { contentType: mimeType, upsert: false });
    if (upErr) return null;

    const row: Record<string, unknown> = {
      scope,
      storage_bucket: "chat-attachments",
      storage_path: storagePath,
      file_name: fileName,
      mime_type: mimeType,
      size_bytes: bytes.byteLength,
      expires_at: expiresAtIso,
    };
    if (scope === "public") row.public_message_id = messageId;
    else row.private_message_id = messageId;

    const { data: inserted, error: dbErr } = await client
      .from("chat_attachments")
      .insert(row)
      .select("id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
      .single();
    if (dbErr || !inserted) {
      await client.storage.from("chat-attachments").remove([storagePath]);
      return null;
    }
    const signed = await chatAttachSignedUrls([inserted]);
    return signed[0] ?? null;
  };

  const chatFetchTyping = async (
    scope: "public" | "private",
    conversationId: string | null,
    excludeKey: string
  ) => {
    const cutoffIso = new Date(now - CHAT_TYPING_TTL_MS).toISOString();
    let q = client
      .from("chat_typing_status")
      .select("typer_key, display_name, sender_role")
      .eq("scope", scope)
      .gte("updated_at", cutoffIso)
      .neq("typer_key", excludeKey);
    if (scope === "private" && conversationId) {
      q = q.eq("conversation_id", conversationId);
    }
    const { data } = await q.limit(6);
    return (data ?? []).map((r) => ({
      display_name: String(r.display_name ?? ""),
      sender_role: String(r.sender_role ?? "user"),
    }));
  };

  if (action === "chat_set_typing") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const isTyping = Boolean(body.is_typing);
    const convId = UUID_REGEX.test(String(body.conversation_id ?? ""))
      ? String(body.conversation_id)
      : null;
    const typerKey = scope === "public" ? "admin:public" : `admin:${convId ?? "none"}`;

    if (!isTyping || (scope === "private" && !convId)) {
      await client.from("chat_typing_status").delete().eq("typer_key", typerKey);
      return jsonResponse({ ok: true, typing: false });
    }
    await client.from("chat_typing_status").upsert(
      {
        typer_key: typerKey,
        scope,
        conversation_id: scope === "private" ? convId : null,
        display_name: "Admin",
        sender_role: "admin",
        updated_at: nowIso,
      },
      { onConflict: "typer_key" }
    );
    return jsonResponse({ ok: true, typing: true });
  }

  if (action === "chat_overview") {
    await runChatPurge().catch(() => {});
    const [{ data: convs }, { count: publicCount }, { count: openReports }, { count: onlineUsers }] =
      await Promise.all([
        client
          .from("chat_private_conversations")
          .select("id, status, is_pinned, unread_by_admin"),
        client
          .from("chat_public_messages")
          .select("id", { count: "exact", head: true }),
        client
          .from("chat_reports")
          .select("id", { count: "exact", head: true })
          .eq("status", "open"),
        client
          .from("chat_users")
          .select("installation_id", { count: "exact", head: true })
          .gte("last_seen_at", new Date(now - 10 * 60 * 1000).toISOString()),
      ]);

    const list = convs ?? [];
    const totalUnreadAdmin = list.reduce((sum, c) => sum + Number(c.unread_by_admin ?? 0), 0);
    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      overview: {
        total_private_conversations: list.length,
        unread_private_messages: totalUnreadAdmin,
        pinned_conversations: list.filter((c) => Boolean(c.is_pinned)).length,
        open_conversations: list.filter((c) => c.status === "open").length,
        in_progress_conversations: list.filter((c) => c.status === "in_progress").length,
        resolved_conversations: list.filter((c) => c.status === "resolved").length,
        total_public_messages: publicCount ?? 0,
        open_reports: openReports ?? 0,
        online_users: onlineUsers ?? 0,
      },
    });
  }

  if (action === "chat_public_messages") {
    await runChatPurge().catch(() => {});
    const search = String(body.search ?? "").trim().toLowerCase();
    const [{ data: messages, error }, typingUsers] = await Promise.all([
      client
        .from("chat_public_messages")
        .select(`
          id, client_message_id, sender_installation_id, sender_name, sender_role,
          content, reply_to_id, reply_preview_sender, reply_preview_text,
          forwarded_from_sender,
          is_announcement, is_pinned, pinned_at, is_edited, edited_at,
          is_deleted, deleted_at, deleted_by_role, created_at, expires_at,
          chat_attachments ( id, storage_bucket, storage_path, file_name, mime_type, size_bytes )
        `)
        .order("created_at", { ascending: true })
        .limit(250),
      chatFetchTyping("public", null, "admin:public").catch(() => []),
    ]);

    if (error) {
      console.error("[ctecs-admin] chat public messages error:", error);
      return jsonResponse({ ok: false, error: "Unable to load public messages" }, 500);
    }
    const hydrated = [];
    for (const m of messages ?? []) {
      if (search) {
        const hay = `${m.sender_name ?? ""} ${m.content ?? ""}`.toLowerCase();
        if (!hay.includes(search)) continue;
      }
      const atts = Array.isArray(m.chat_attachments)
        ? await chatAttachSignedUrls(m.chat_attachments as Array<Record<string, unknown>>)
        : [];
      hydrated.push({ ...m, attachments: atts, chat_attachments: undefined });
    }
    return jsonResponse({ ok: true, synced_at: nowIso, typing_users: typingUsers, messages: hydrated });
  }

  if (action === "chat_send_public_announcement") {
    const content = typeof body.content === "string" ? body.content.trim().slice(0, 2000) : "";
    const hasAttachment = body.attachment && typeof body.attachment === "object";
    if (!content && !hasAttachment) {
      return jsonResponse({ ok: false, error: "Message content or attachment is required." }, 400);
    }
    const isAnnouncement = body.is_announcement !== false;
    const isPinned = Boolean(body.is_pinned);
    const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? "")) ? String(body.reply_to_id) : null;
    const forwardedFrom = typeof body.forwarded_from_sender === "string"
      ? body.forwarded_from_sender.trim().slice(0, 40) || null
      : null;

    let replyPreviewSender: string | null = null;
    let replyPreviewText: string | null = null;
    if (replyToId) {
      const { data: parent } = await client
        .from("chat_public_messages")
        .select("sender_name, content, is_deleted")
        .eq("id", replyToId)
        .maybeSingle();
      if (parent) {
        replyPreviewSender = String(parent.sender_name);
        replyPreviewText = parent.is_deleted ? "Message deleted" : String(parent.content).slice(0, 120);
      }
    }

    const expiresAtIso = new Date(now + 48 * 60 * 60 * 1000).toISOString();
    const { data: inserted, error } = await client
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

    if (error || !inserted) {
      if (error) console.error("[ctecs-admin] post announcement error:", error);
      return jsonResponse({ ok: false, error: "Failed to post announcement" }, 500);
    }
    await client.from("chat_typing_status").delete().eq("typer_key", "admin:public").catch(() => {});
    const uploaded = await chatUploadOptionalAttachment("public", String(inserted.id), expiresAtIso, body.attachment);
    return jsonResponse({
      ok: true,
      message: { ...inserted, attachments: uploaded ? [uploaded] : [] },
      synced_at: nowIso,
    });
  }

  if (action === "chat_private_conversations") {
    await runChatPurge().catch(() => {});
    const filter = String(body.filter ?? "all").toLowerCase();
    const search = String(body.search ?? "").trim().toLowerCase();

    const { data: convs, error } = await client
      .from("chat_private_conversations")
      .select("*")
      .order("is_pinned", { ascending: false })
      .order("last_message_at", { ascending: false })
      .limit(200);

    if (error) {
      console.error("[ctecs-admin] private conversations query error:", error);
      return jsonResponse({ ok: false, error: "Unable to load conversations" }, 500);
    }

    const filtered = (convs ?? []).filter((c) => {
      if (filter === "unread" && Number(c.unread_by_admin ?? 0) <= 0) return false;
      if (filter === "pinned" && !Boolean(c.is_pinned)) return false;
      if (filter === "active" && c.status === "resolved") return false;
      if (filter === "resolved" && c.status !== "resolved") return false;
      if (search) {
        const hay = `${c.user_display_name ?? ""} ${c.last_message_preview ?? ""} ${c.user_installation_id ?? ""}`.toLowerCase();
        if (!hay.includes(search)) return false;
      }
      return true;
    });

    return jsonResponse({ ok: true, synced_at: nowIso, conversations: filtered });
  }

  if (action === "chat_private_messages") {
    await runChatPurge().catch(() => {});
    const conversationId = String(body.conversation_id ?? "").trim();
    if (!UUID_REGEX.test(conversationId)) {
      return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
    }

    const [{ data: conv }, { data: messages, error }, typingUsers] = await Promise.all([
      client
        .from("chat_private_conversations")
        .select("*")
        .eq("id", conversationId)
        .maybeSingle(),
      client
        .from("chat_private_messages")
        .select(`
          id, client_message_id, conversation_id, sender_installation_id, sender_name, sender_role,
          content, reply_to_id, reply_preview_sender, reply_preview_text,
          forwarded_from_sender, read_at,
          is_pinned, pinned_at, is_edited, edited_at,
          is_deleted, deleted_at, deleted_by_role, created_at, expires_at,
          chat_attachments ( id, storage_bucket, storage_path, file_name, mime_type, size_bytes )
        `)
        .eq("conversation_id", conversationId)
        .order("created_at", { ascending: true })
        .limit(250),
      chatFetchTyping("private", conversationId, `admin:${conversationId}`).catch(() => []),
    ]);

    if (error || !conv) {
      if (error) console.error("[ctecs-admin] private messages query error:", error);
      return jsonResponse({ ok: false, error: "Conversation not found" }, 404);
    }

    if (Number(conv.unread_by_admin ?? 0) > 0) {
      await client
        .from("chat_private_conversations")
        .update({ unread_by_admin: 0, updated_at: nowIso })
        .eq("id", conversationId);
      conv.unread_by_admin = 0;
    }
    await client
      .from("chat_private_messages")
      .update({ read_at: nowIso })
      .eq("conversation_id", conversationId)
      .eq("sender_role", "user")
      .is("read_at", null);

    const hydrated = [];
    for (const row of messages ?? []) {
      const atts = Array.isArray(row.chat_attachments)
        ? await chatAttachSignedUrls(row.chat_attachments as Array<Record<string, unknown>>)
        : [];
      hydrated.push({ ...row, attachments: atts, chat_attachments: undefined });
    }

    return jsonResponse({
      ok: true,
      conversation: conv,
      typing_users: typingUsers,
      messages: hydrated,
      synced_at: nowIso,
    });
  }

  if (action === "chat_reply_private") {
    const conversationId = String(body.conversation_id ?? "").trim();
    const content = typeof body.content === "string" ? body.content.trim().slice(0, 2000) : "";
    const hasAttachment = body.attachment && typeof body.attachment === "object";
    if (!UUID_REGEX.test(conversationId) || (!content && !hasAttachment)) {
      return jsonResponse({ ok: false, error: "Valid conversation_id and content or attachment are required." }, 400);
    }

    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id, unread_by_user, status")
      .eq("id", conversationId)
      .maybeSingle();
    if (!conv) return jsonResponse({ ok: false, error: "Conversation not found" }, 404);

    const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? "")) ? String(body.reply_to_id) : null;
    const forwardedFrom = typeof body.forwarded_from_sender === "string"
      ? body.forwarded_from_sender.trim().slice(0, 40) || null
      : null;
    let replyPreviewSender: string | null = null;
    let replyPreviewText: string | null = null;
    if (replyToId) {
      const { data: parent } = await client
        .from("chat_private_messages")
        .select("sender_name, content, is_deleted")
        .eq("id", replyToId)
        .eq("conversation_id", conversationId)
        .maybeSingle();
      if (parent) {
        replyPreviewSender = String(parent.sender_name);
        replyPreviewText = parent.is_deleted ? "Message deleted" : String(parent.content).slice(0, 120);
      }
    }

    const expiresAtIso = new Date(now + 48 * 60 * 60 * 1000).toISOString();
    const { data: inserted, error: insErr } = await client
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
      if (insErr) console.error("[ctecs-admin] reply private error:", insErr);
      return jsonResponse({ ok: false, error: "Failed to send reply" }, 500);
    }
    await client.from("chat_typing_status").delete().eq("typer_key", `admin:${conversationId}`).catch(() => {});
    const uploaded = await chatUploadOptionalAttachment("private", String(inserted.id), expiresAtIso, body.attachment);

    const nextStatus = conv.status === "open" ? "in_progress" : conv.status;
    await client
      .from("chat_private_conversations")
      .update({
        status: nextStatus,
        unread_by_user: Number(conv.unread_by_user ?? 0) + 1,
        unread_by_admin: 0,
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

  if (action === "chat_edit_message") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const messageId = String(body.message_id ?? "").trim();
    const content = typeof body.content === "string" ? body.content.trim().slice(0, 2000) : "";
    if (!UUID_REGEX.test(messageId) || !content) {
      return jsonResponse({ ok: false, error: "Valid message_id and content are required." }, 400);
    }

    const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
    const { data: updated, error } = await client
      .from(table)
      .update({ content, is_edited: true, edited_at: nowIso })
      .eq("id", messageId)
      .select("*")
      .single();

    if (error) {
      console.error("[ctecs-admin] edit message error:", error);
      return jsonResponse({ ok: false, error: "Unable to edit message" }, 500);
    }
    return jsonResponse({ ok: true, message: updated, synced_at: nowIso });
  }

  if (action === "chat_delete_message") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const messageId = String(body.message_id ?? "").trim();
    if (!UUID_REGEX.test(messageId)) {
      return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
    }

    const fkCol = scope === "private" ? "private_message_id" : "public_message_id";
    const { data: atts } = await client
      .from("chat_attachments")
      .select("storage_path")
      .eq(fkCol, messageId);
    const paths = (atts ?? []).map((a) => String(a.storage_path)).filter(Boolean);
    if (paths.length > 0) {
      await client.storage.from("chat-attachments").remove(paths);
    }

    const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
    const { error } = await client.from(table).delete().eq("id", messageId);
    if (error) {
      console.error("[ctecs-admin] delete message error:", error);
      return jsonResponse({ ok: false, error: "Unable to delete message" }, 500);
    }
    return jsonResponse({ ok: true, deleted: true, message_id: messageId, synced_at: nowIso });
  }

  if (action === "chat_toggle_pin_message") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const messageId = String(body.message_id ?? "").trim();
    const pinned = Boolean(body.is_pinned);
    if (!UUID_REGEX.test(messageId)) {
      return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
    }

    const table = scope === "private" ? "chat_private_messages" : "chat_public_messages";
    // IMPORTANT: Never modify expires_at when unpinning — original 48h expiry always applies!
    const { data: updated, error } = await client
      .from(table)
      .update({
        is_pinned: pinned,
        pinned_at: pinned ? nowIso : null,
      })
      .eq("id", messageId)
      .select("*")
      .single();

    if (error) {
      console.error("[ctecs-admin] toggle pin error:", error);
      return jsonResponse({ ok: false, error: "Unable to update pin state" }, 500);
    }
    // If unpinned and original 48h expiry already passed, purge immediately
    if (!pinned) {
      await runChatPurge().catch(() => {});
    }
    return jsonResponse({ ok: true, message: updated, synced_at: nowIso });
  }

  if (action === "chat_update_conversation") {
    const conversationId = String(body.conversation_id ?? "").trim();
    if (!UUID_REGEX.test(conversationId)) {
      return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
    }
    const updates: Record<string, unknown> = { updated_at: nowIso };
    if (typeof body.is_pinned === "boolean") {
      updates.is_pinned = body.is_pinned;
      updates.pinned_at = body.is_pinned ? nowIso : null;
    }
    if (typeof body.status === "string" && ["open", "in_progress", "resolved"].includes(body.status)) {
      updates.status = body.status;
    }

    const { data: updated, error } = await client
      .from("chat_private_conversations")
      .update(updates)
      .eq("id", conversationId)
      .select("*")
      .single();

    if (error) {
      console.error("[ctecs-admin] update conversation error:", error);
      return jsonResponse({ ok: false, error: "Unable to update conversation" }, 500);
    }
    // If conversation was unpinned, immediately purge any messages whose original 48h expiry passed
    if (body.is_pinned === false) {
      await runChatPurge().catch(() => {});
    }
    return jsonResponse({ ok: true, conversation: updated, synced_at: nowIso });
  }

  // Admin authority: Permanently delete ANY conversation, INCLUDING pinned conversations!
  if (action === "chat_delete_conversation") {
    const conversationId = String(body.conversation_id ?? "").trim();
    if (!UUID_REGEX.test(conversationId)) {
      return jsonResponse({ ok: false, error: "Valid conversation_id is required." }, 400);
    }

    const { data: msgs } = await client
      .from("chat_private_messages")
      .select("id")
      .eq("conversation_id", conversationId);
    const msgIds = (msgs ?? []).map((m) => String(m.id));
    if (msgIds.length > 0) {
      const { data: atts } = await client
        .from("chat_attachments")
        .select("storage_path")
        .in("private_message_id", msgIds);
      const paths = (atts ?? []).map((a) => String(a.storage_path)).filter(Boolean);
      if (paths.length > 0) {
        await client.storage.from("chat-attachments").remove(paths);
      }
    }

    const { error } = await client
      .from("chat_private_conversations")
      .delete()
      .eq("id", conversationId);
    if (error) {
      console.error("[ctecs-admin] delete conversation error:", error);
      return jsonResponse({ ok: false, error: "Unable to delete conversation" }, 500);
    }
    return jsonResponse({ ok: true, deleted: true, conversation_id: conversationId, synced_at: nowIso });
  }

  // Admin action: Clear all eligible unpinned chats (preserves pinned items)
  if (action === "chat_clear_eligible") {
    const scope = String(body.scope ?? "all").toLowerCase();
    const removedPaths: string[] = [];

    if (scope === "all" || scope === "public") {
      const { data: pubMsgs } = await client
        .from("chat_public_messages")
        .select("id")
        .eq("is_pinned", false);
      const ids = (pubMsgs ?? []).map((m) => String(m.id));
      if (ids.length > 0) {
        const { data: atts } = await client
          .from("chat_attachments")
          .select("storage_path")
          .in("public_message_id", ids);
        removedPaths.push(...(atts ?? []).map((a) => String(a.storage_path)).filter(Boolean));
        await client.from("chat_public_messages").delete().in("id", ids);
      }
    }

    if (scope === "all" || scope === "private") {
      const { data: convs } = await client
        .from("chat_private_conversations")
        .select("id")
        .eq("is_pinned", false);
      const convIds = (convs ?? []).map((c) => String(c.id));
      if (convIds.length > 0) {
        const { data: privMsgs } = await client
          .from("chat_private_messages")
          .select("id")
          .in("conversation_id", convIds)
          .eq("is_pinned", false);
        const mIds = (privMsgs ?? []).map((m) => String(m.id));
        if (mIds.length > 0) {
          const { data: atts } = await client
            .from("chat_attachments")
            .select("storage_path")
            .in("private_message_id", mIds);
          removedPaths.push(...(atts ?? []).map((a) => String(a.storage_path)).filter(Boolean));
          await client.from("chat_private_messages").delete().in("id", mIds);
        }
        // Delete unpinned conversations that have no pinned messages left
        for (const cid of convIds) {
          const { count } = await client
            .from("chat_private_messages")
            .select("id", { count: "exact", head: true })
            .eq("conversation_id", cid);
          if ((count ?? 0) === 0) {
            await client.from("chat_private_conversations").delete().eq("id", cid);
          }
        }
      }
    }

    if (removedPaths.length > 0) {
      await client.storage.from("chat-attachments").remove(removedPaths);
    }
    return jsonResponse({ ok: true, cleared: true, scope, synced_at: nowIso });
  }

  if (action === "chat_reports") {
    const { data: reports, error } = await client
      .from("chat_reports")
      .select("*")
      .order("created_at", { ascending: false })
      .limit(100);
    if (error) {
      console.error("[ctecs-admin] chat reports error:", error);
      return jsonResponse({ ok: false, error: "Unable to load chat reports" }, 500);
    }
    return jsonResponse({ ok: true, reports: reports ?? [], synced_at: nowIso });
  }

  if (action === "chat_resolve_report") {
    const reportId = String(body.report_id ?? "").trim();
    const nextStatus = String(body.status ?? "reviewed");
    const deleteReportedMessage = Boolean(body.delete_message);
    const muteSender = Boolean(body.mute_sender);

    if (!UUID_REGEX.test(reportId) || !["reviewed", "dismissed", "actioned"].includes(nextStatus)) {
      return jsonResponse({ ok: false, error: "Valid report_id and status are required." }, 400);
    }

    const { data: report } = await client
      .from("chat_reports")
      .select("*")
      .eq("id", reportId)
      .maybeSingle();

    if (report && (deleteReportedMessage || muteSender)) {
      const table = report.scope === "private" ? "chat_private_messages" : "chat_public_messages";
      const { data: msg } = await client
        .from(table)
        .select("id, sender_installation_id")
        .eq("id", report.message_id)
        .maybeSingle();

      if (muteSender && msg?.sender_installation_id) {
        await client
          .from("chat_users")
          .update({ is_muted: true, updated_at: nowIso })
          .eq("installation_id", msg.sender_installation_id);
      }
      if (deleteReportedMessage && msg) {
        await client.from(table).delete().eq("id", msg.id);
      }
    }

    await client
      .from("chat_reports")
      .update({ status: nextStatus, resolved_at: nowIso })
      .eq("id", reportId);

    return jsonResponse({ ok: true, resolved: true, report_id: reportId, synced_at: nowIso });
  }

  return jsonResponse({ ok: false, error: "Unsupported admin action" }, 400);
});
