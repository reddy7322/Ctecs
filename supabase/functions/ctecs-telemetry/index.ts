// Supabase Edge Function: ctecs-telemetry
// Handles privacy-preserving installation registration, activity sync, optional
// permission-based foreground location updates/deletions, and server-authenticated
// GitHub Actions release channel publication.
//
// Security:
// - Android clients call sync_installation / delete_location using ONLY the Publishable Key
//   plus their per-installation random UUID and per-installation secret write token.
// - Clients can NEVER read other devices' records or write arbitrary installation IDs.
// - publish_release_channel requires Authorization: Bearer <SUPABASE_SECRET_KEY> and NEVER
//   inserts into app_installations (publishing a release is never counted as an installation).

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const RATE_LIMIT_WINDOW_MS = 60_000;
const MAX_REQUESTS_PER_WINDOW = 60;
const MAX_RATE_LIMIT_ENTRIES = 10_000;
const ipHits = new Map<string, { count: number; resetAt: number }>();

function pruneRateLimitMap(now: number) {
  if (ipHits.size <= MAX_RATE_LIMIT_ENTRIES / 2) return;
  for (const [k, v] of ipHits) {
    if (now >= v.resetAt) ipHits.delete(k);
  }
  while (ipHits.size >= MAX_RATE_LIMIT_ENTRIES) {
    const oldestKey = ipHits.keys().next().value;
    if (oldestKey === undefined) break;
    ipHits.delete(oldestKey);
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

function checkRateLimit(clientIp: string): boolean {
  const now = Date.now();
  pruneRateLimitMap(now);
  const entry = ipHits.get(clientIp);
  if (!entry || now >= entry.resetAt) {
    ipHits.set(clientIp, { count: 1, resetAt: now + RATE_LIMIT_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_REQUESTS_PER_WINDOW) {
    return false;
  }
  entry.count += 1;
  return true;
}

async function sha256Hex(value: string): Promise<string> {
  const data = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function constantTimeEquals(a: string, b: string): boolean {
  const bytesA = new TextEncoder().encode(a);
  const bytesB = new TextEncoder().encode(b);
  if (bytesA.length !== bytesB.length) return false;
  let diff = 0;
  for (let i = 0; i < bytesA.length; i++) {
    diff |= bytesA[i] ^ bytesB[i];
  }
  return diff === 0;
}

function sanitizeText(value: unknown, fallback: string, maxLen = 120): string {
  const s = typeof value === "string" ? value.trim() : "";
  if (!s) return fallback;
  return s.slice(0, maxLen);
}

function normalizeChannel(value: unknown): "stable" | "beta" {
  const raw = typeof value === "string" ? value.trim().toLowerCase() : "";
  return raw === "beta" ? "beta" : "stable";
}

function safeIsoDate(value: unknown, fallbackIso: string): string {
  if (typeof value === "string" && value.trim().length > 0) {
    const parsed = new Date(value);
    if (!Number.isNaN(parsed.getTime())) {
      return parsed.toISOString();
    }
  }
  return fallbackIso;
}

function getServiceClient() {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  // Prefer Supabase's built-in SUPABASE_SERVICE_ROLE_KEY for PostgREST compatibility,
  // while still verifying CTECS_SUPABASE_SECRET_KEY on publish_release_channel.
  const serviceKey =
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ||
    Deno.env.get("SUPABASE_SECRET_KEY") ||
    "";
  if (!supabaseUrl || !serviceKey) {
    throw new Error("Supabase server configuration is incomplete.");
  }
  return {
    serviceKey,
    client: createClient(supabaseUrl, serviceKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    }),
  };
}

Deno.serve(async (req: Request) => {
  if (req.method === "GET") {
    return jsonResponse({ ok: true, service: "ctecs-telemetry" }, 200);
  }

  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  const clientIp =
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  if (!checkRateLimit(clientIp)) {
    return jsonResponse({ ok: false, error: "Rate limit exceeded" }, 429);
  }

  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid JSON payload" }, 400);
  }

  const action = String(body.action ?? "").trim();
  if (action === "health") {
    return jsonResponse({ ok: true, service: "ctecs-telemetry" }, 200);
  }

  let serviceBundle: ReturnType<typeof getServiceClient>;
  try {
    serviceBundle = getServiceClient();
  } catch (err) {
    console.error("[ctecs-telemetry] service client init failed:", err);
    return jsonResponse({ ok: false, error: "Service configuration unavailable" }, 503);
  }

  const { client, serviceKey } = serviceBundle;
  const nowIso = new Date().toISOString();

  // 1. Privileged CI Action: Record published Stable/Beta release metadata (never counts as installation)
  if (action === "publish_release_channel") {
    const authHeader = req.headers.get("Authorization") ?? "";
    const bearer = authHeader.startsWith("Bearer ")
      ? authHeader.slice("Bearer ".length).trim()
      : "";
    const configuredSecret =
      Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ??
      Deno.env.get("SUPABASE_SECRET_KEY") ??
      "";
    const configuredServiceRole =
      Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

    const authorized =
      bearer.length > 0 &&
      ((configuredSecret.length > 0 &&
        constantTimeEquals(bearer, configuredSecret)) ||
        (configuredServiceRole.length > 0 &&
          constantTimeEquals(bearer, configuredServiceRole)) ||
        constantTimeEquals(bearer, serviceKey));

    if (!authorized) {
      return jsonResponse({ ok: false, error: "Unauthorized" }, 401);
    }

    const channel = normalizeChannel(body.channel);
    const versionName = sanitizeText(body.version_name, "", 64);
    const tagName = sanitizeText(body.tag_name, versionName, 80);
    const versionCode = Number.isFinite(Number(body.version_code))
      ? Math.max(0, Math.floor(Number(body.version_code)))
      : 0;
    const releaseUrl = sanitizeText(body.release_url, "", 300) || null;
    const publishedAt = safeIsoDate(body.published_at, nowIso);

    if (!versionName) {
      return jsonResponse({ ok: false, error: "version_name is required" }, 400);
    }

    await client
      .from("release_channels")
      .update({ is_latest: false, updated_at: nowIso })
      .eq("channel", channel)
      .eq("is_latest", true);

    const { error: upsertErr } = await client.from("release_channels").upsert(
      {
        channel,
        version_name: versionName,
        version_code: versionCode,
        tag_name: tagName,
        release_url: releaseUrl,
        is_latest: true,
        published_at: publishedAt,
        updated_at: nowIso,
      },
      { onConflict: "channel,version_name" }
    );

    if (upsertErr) {
      console.error("[ctecs-telemetry] release channel upsert error:", upsertErr);
      return jsonResponse({ ok: false, error: "Unable to publish release channel metadata" }, 500);
    }

    return jsonResponse({
      ok: true,
      action: "publish_release_channel",
      channel,
      version_name: versionName,
      recorded_at: nowIso,
    });
  }

  // Validate per-installation identity for device-originated telemetry actions
  const installationId = sanitizeText(body.installation_id, "", 64);
  const installToken = sanitizeText(body.install_token, "", 256);

  if (!UUID_REGEX.test(installationId)) {
    return jsonResponse(
      { ok: false, error: "Valid installation_id UUID is required" },
      400
    );
  }
  if (installToken.length < 24) {
    return jsonResponse(
      { ok: false, error: "Valid install_token is required" },
      400
    );
  }

  const incomingTokenHash = await sha256Hex(installToken);

  const { data: existingInstall, error: lookupErr } = await client
    .from("app_installations")
    .select(
      "installation_id, install_token_hash, app_version, release_channel, installed_at"
    )
    .eq("installation_id", installationId)
    .maybeSingle();

  if (lookupErr) {
    console.error("[ctecs-telemetry] installation lookup error:", lookupErr);
    return jsonResponse({ ok: false, error: "Unable to verify installation" }, 500);
  }

  if (
    existingInstall &&
    !constantTimeEquals(existingInstall.install_token_hash, incomingTokenHash)
  ) {
    return jsonResponse(
      { ok: false, error: "Installation token mismatch" },
      403
    );
  }

  // 2. Delete caller's own stored location data on demand
  if (action === "delete_location") {
    if (!existingInstall) {
      return jsonResponse({ ok: true, deleted: false, synced_at: nowIso });
    }

    const { error: delErr } = await client
      .from("device_locations")
      .delete()
      .eq("installation_id", installationId);

    if (delErr) {
      console.error("[ctecs-telemetry] delete location error:", delErr);
      return jsonResponse({ ok: false, error: "Unable to delete location data" }, 500);
    }

    const eventId = UUID_REGEX.test(String(body.event_id ?? ""))
      ? String(body.event_id)
      : crypto.randomUUID();

    await client.from("installation_activity").upsert(
      {
        event_id: eventId,
        installation_id: installationId,
        event_type: "location_deleted",
        app_version: existingInstall.app_version,
        release_channel: existingInstall.release_channel,
        occurred_at: nowIso,
      },
      { onConflict: "event_id", ignoreDuplicates: true }
    );

    return jsonResponse({ ok: true, deleted: true, synced_at: nowIso });
  }

  // 3. Register or sync installation, device info, activity, and optional foreground location
  if (action === "sync_installation") {
    const appVersion = sanitizeText(body.app_version, "", 64);
    if (!appVersion) {
      return jsonResponse({ ok: false, error: "app_version is required" }, 400);
    }
    const appVersionCode = Number.isFinite(Number(body.app_version_code))
      ? Math.max(0, Math.floor(Number(body.app_version_code)))
      : 0;
    const releaseChannel = normalizeChannel(body.release_channel);
    const installedAt = existingInstall?.installed_at
      ? existingInstall.installed_at
      : safeIsoDate(body.installed_at, nowIso);
    const lastActiveAt = safeIsoDate(body.last_active_at, nowIso);

    const { data: latestRelease } = await client
      .from("release_channels")
      .select("version_name")
      .eq("channel", releaseChannel)
      .eq("is_latest", true)
      .order("published_at", { ascending: false })
      .limit(1)
      .maybeSingle();

    let updateStatus: "new_install" | "up_to_date" | "update_available" | "updated" =
      "up_to_date";
    let previousAppVersion: string | null = null;
    let lastUpdatedAt: string | null = null;
    let derivedEventType: "install" | "active" | "upgrade" | "channel_change" =
      "active";

    if (!existingInstall) {
      updateStatus =
        latestRelease?.version_name &&
        latestRelease.version_name !== appVersion
          ? "update_available"
          : "new_install";
      derivedEventType = "install";
    } else if (existingInstall.app_version !== appVersion) {
      previousAppVersion = existingInstall.app_version;
      lastUpdatedAt = nowIso;
      updateStatus =
        latestRelease?.version_name &&
        latestRelease.version_name !== appVersion
          ? "update_available"
          : "updated";
      derivedEventType = "upgrade";
    } else if (existingInstall.release_channel !== releaseChannel) {
      lastUpdatedAt = nowIso;
      updateStatus =
        latestRelease?.version_name &&
        latestRelease.version_name !== appVersion
          ? "update_available"
          : "updated";
      derivedEventType = "channel_change";
    } else if (
      latestRelease?.version_name &&
      latestRelease.version_name !== appVersion
    ) {
      updateStatus = "update_available";
    } else {
      updateStatus = "up_to_date";
    }

    const installRow: Record<string, unknown> = {
      installation_id: installationId,
      install_token_hash: existingInstall
        ? existingInstall.install_token_hash
        : incomingTokenHash,
      app_version: appVersion,
      app_version_code: appVersionCode,
      release_channel: releaseChannel,
      update_status: updateStatus,
      installed_at: installedAt,
      last_active_at: lastActiveAt,
      updated_at: nowIso,
    };
    if (previousAppVersion !== null) {
      installRow.previous_app_version = previousAppVersion;
    }
    if (lastUpdatedAt !== null) {
      installRow.last_updated_at = lastUpdatedAt;
    }

    const { error: installErr } = await client
      .from("app_installations")
      .upsert(installRow, { onConflict: "installation_id" });

    if (installErr) {
      console.error("[ctecs-telemetry] installation upsert error:", installErr);
      return jsonResponse({ ok: false, error: "Unable to sync installation record" }, 500);
    }

    const manufacturer = sanitizeText(body.device_manufacturer, "Unknown", 80);
    const model = sanitizeText(body.device_model, "Unknown", 100);
    const androidVersion = sanitizeText(body.android_version, "Unknown", 40);
    const androidSdkInt = Number.isFinite(Number(body.android_sdk_int))
      ? Math.max(1, Math.floor(Number(body.android_sdk_int)))
      : null;

    const { error: deviceErr } = await client
      .from("device_information")
      .upsert(
        {
          installation_id: installationId,
          manufacturer,
          model,
          android_version: androidVersion,
          android_sdk_int: androidSdkInt,
          updated_at: nowIso,
        },
        { onConflict: "installation_id" }
      );

    if (deviceErr) {
      console.error("[ctecs-telemetry] device info upsert error:", deviceErr);
      return jsonResponse({ ok: false, error: "Unable to sync device details" }, 500);
    }

    const eventId = UUID_REGEX.test(String(body.event_id ?? ""))
      ? String(body.event_id)
      : crypto.randomUUID();
    await client.from("installation_activity").upsert(
      {
        event_id: eventId,
        installation_id: installationId,
        event_type: derivedEventType,
        app_version: appVersion,
        release_channel: releaseChannel,
        occurred_at: lastActiveAt,
      },
      { onConflict: "event_id", ignoreDuplicates: true }
    );

    const locationObj =
      body.location && typeof body.location === "object"
        ? (body.location as Record<string, unknown>)
        : null;

    if (locationObj && locationObj.consent_granted === true) {
      const lat = Number(locationObj.latitude);
      const lng = Number(locationObj.longitude);
      if (
        Number.isFinite(lat) &&
        Number.isFinite(lng) &&
        lat >= -90 &&
        lat <= 90 &&
        lng >= -180 &&
        lng <= 180
      ) {
        const retentionDaysRaw = Number(locationObj.retention_days ?? 30);
        const retentionDays = Number.isFinite(retentionDaysRaw)
          ? Math.min(365, Math.max(1, Math.floor(retentionDaysRaw)))
          : 30;
        const capturedAt = safeIsoDate(locationObj.captured_at, nowIso);
        const expiresAt = new Date(
          new Date(capturedAt).getTime() + retentionDays * 86_400_000
        ).toISOString();
        const approx =
          sanitizeText(locationObj.approximate_location, "", 160) || null;
        const accuracyMeters =
          Number.isFinite(Number(locationObj.accuracy_meters)) &&
          Number(locationObj.accuracy_meters) >= 0
            ? Number(locationObj.accuracy_meters)
            : null;

        await client.from("device_locations").upsert(
          {
            installation_id: installationId,
            latitude: lat,
            longitude: lng,
            approximate_location: approx,
            accuracy_meters: accuracyMeters,
            location_captured_at: capturedAt,
            retention_days: retentionDays,
            expires_at: expiresAt,
            updated_at: nowIso,
          },
          { onConflict: "installation_id" }
        );
      }
    }

    await client.rpc("purge_expired_device_locations");

    return jsonResponse({
      ok: true,
      installation_id: installationId,
      update_status: updateStatus,
      synced_at: nowIso,
    });
  }

  return jsonResponse({ ok: false, error: "Unsupported action" }, 400);
});
