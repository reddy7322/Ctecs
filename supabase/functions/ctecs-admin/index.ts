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

const loginHits = new Map<string, { count: number; resetAt: number }>();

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
  const serviceKey =
    Deno.env.get("SUPABASE_SECRET_KEY") ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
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
  if (existing) {
    return existing;
  }

  const bootstrapPasscode = (
    Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? ""
  ).trim();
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
    return jsonResponse({ ok: false, error: String(err) }, 503);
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
      return jsonResponse({ ok: false, error: String(err) }, 503);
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
      return jsonResponse({ ok: false, error: sessionErr.message }, 500);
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
      return jsonResponse({ ok: false, error: updateErr.message }, 500);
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
      return jsonResponse({ ok: false, error: instErr.message }, 500);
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
      return jsonResponse({ ok: false, error: error.message }, 500);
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
      return jsonResponse({ ok: false, error: delErr.message }, 500);
    }

    return jsonResponse({
      ok: true,
      deleted: true,
      installation_id: installationId,
      synced_at: nowIso,
    });
  }

  return jsonResponse({ ok: false, error: "Unsupported admin action" }, 400);
});
