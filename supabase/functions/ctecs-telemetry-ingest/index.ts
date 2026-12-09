// Supabase Edge Function: ctecs-telemetry-ingest
// Anonymous CTECS installation, device model, permission-based coarse location,
// usage event, and sanitized error/crash ingestion (ZERO normal-user registration).
//
// Privacy & Security Guarantees:
// - Never accepts or stores camera media, gallery items, GPS route histories,
//   private project data, survey/DPR contents, contacts, IMEI, or serial numbers.
// - Coarsens latitude/longitude to ~1.1 km precision (2 decimal places) by default.
// - Prevents duplicate installation records via idempotent upsert on installation_id.

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const RATE_WINDOW_MS = 60_000;
const MAX_HITS_PER_WINDOW = 60;
const hitWindow = new Map<string, { count: number; resetAt: number }>();

const ALLOWED_CHANNELS = new Set(["stable", "beta"]);
const ALLOWED_LOCATION_STATUSES = new Set([
  "LOCATION_ENABLED",
  "LOCATION_PERMISSION_DENIED",
  "LOCATION_UNAVAILABLE",
  "LOCATION_NOT_UPDATED",
]);
const ALLOWED_EVENTS = new Set([
  "app_launch",
  "session_start",
  "session_end",
  "tab_home",
  "tab_camera",
  "tab_photos",
  "tab_routes",
  "tab_survey",
  "tab_tools",
  "tab_notes",
  "tab_weather",
  "tab_settings",
  "tab_projects",
  "update_checked",
  "update_available",
  "location_permission_granted",
  "location_permission_denied",
  "location_permission_revoked",
]);
const FORBIDDEN_METADATA_KEYS = new Set([
  "imei",
  "serial",
  "phone",
  "email",
  "contacts",
  "passcode",
  "password",
  "token",
  "project_data",
  "route_points",
  "kmz",
  "dpr",
  "survey_points",
  "photo",
  "video",
  "gallery",
]);

const JSON_HEADERS: Record<string, string> = {
  "Content-Type": "application/json",
  "X-Content-Type-Options": "nosniff",
};

function jsonResponse(payload: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(payload), { status, headers: JSON_HEADERS });
}

function checkRateLimit(key: string): boolean {
  const now = Date.now();
  const entry = hitWindow.get(key);
  if (!entry || now >= entry.resetAt) {
    hitWindow.set(key, { count: 1, resetAt: now + RATE_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_HITS_PER_WINDOW) return false;
  entry.count += 1;
  return true;
}

function cleanText(val: unknown, fallback: string, maxLen = 64): string {
  const s = typeof val === "string" ? val.trim() : "";
  if (!s) return fallback;
  return s.replace(/[\r\n\t]+/g, " ").slice(0, maxLen);
}

function cleanOptionalText(val: unknown, maxLen = 80): string | null {
  const s = typeof val === "string" ? val.trim() : "";
  if (!s) return null;
  return s.replace(/[\r\n\t]+/g, " ").slice(0, maxLen);
}

function validateInstallationId(raw: unknown): string | null {
  const id = typeof raw === "string" ? raw.trim() : "";
  // Standard random UUID or 16..64 char alphanumeric/hyphen anonymous identifier
  if (!/^[a-zA-Z0-9-]{16,64}$/.test(id)) return null;
  return id;
}

function coarsenCoord(val: unknown, min: number, max: number): number | null {
  if (typeof val !== "number" || !Number.isFinite(val)) return null;
  if (val < min || val > max) return null;
  // Round to 2 decimal places (~1.1 km coarse grid) so exact coordinates are never stored
  return Math.round(val * 100) / 100;
}

function sanitizeMetadata(raw: unknown): Record<string, string | number | boolean> {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return {};
  const out: Record<string, string | number | boolean> = {};
  const entries = Object.entries(raw as Record<string, unknown>).slice(0, 12);
  for (const [k, v] of entries) {
    const key = k.trim().toLowerCase().slice(0, 32);
    if (!key || FORBIDDEN_METADATA_KEYS.has(key)) continue;
    if (typeof v === "string") out[key] = v.trim().slice(0, 100);
    else if (typeof v === "number" && Number.isFinite(v)) out[key] = v;
    else if (typeof v === "boolean") out[key] = v;
  }
  return out;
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

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed." }, 405);
  }

  const clientIp = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  if (!checkRateLimit(clientIp)) {
    return jsonResponse({ ok: false, error: "Rate limit exceeded." }, 429);
  }

  let supabase;
  try {
    supabase = getServiceClient();
  } catch {
    return jsonResponse({ ok: false, error: "Telemetry backend not configured." }, 503);
  }

  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid JSON payload." }, 400);
  }

  const action = cleanText(body.action, "register_heartbeat", 40).toLowerCase();
  const installationId = validateInstallationId(body.installation_id);
  if (!installationId) {
    return jsonResponse({ ok: false, error: "Valid anonymous installation_id is required." }, 400);
  }

  const rawChannel = cleanText(body.app_channel, "stable", 16).toLowerCase();
  const appChannel = ALLOWED_CHANNELS.has(rawChannel) ? rawChannel : "stable";
  const appVersion = cleanText(body.app_version, "1.0", 40);
  const buildNumber = Math.max(0, Math.min(2_000_000_000, Number(body.build_number ?? 0) || 0));
  const nowIso = new Date().toISOString();

  // ------------------------------------------------------------------
  // 1. Register / Update Anonymous Installation & Device Telemetry
  // ------------------------------------------------------------------
  if (action === "register_heartbeat") {
    const androidVersion = cleanText(body.android_version, "Unknown", 32);
    const androidApiLevel = Math.max(0, Math.min(100, Number(body.android_api_level ?? 0) || 0));
    const manufacturer = cleanText(body.device_manufacturer, "Unknown", 64);
    const brand = cleanText(body.device_brand, manufacturer, 64);
    const model = cleanText(body.device_model, "Unknown", 64);
    const cpuArch = cleanText(body.cpu_architecture, "Unknown", 32);
    const screenCategory = cleanText(body.screen_resolution_category, "Standard", 32);
    const updateAvailable = Boolean(body.update_available);
    const rawLocStatus = cleanText(body.location_permission_status, "LOCATION_NOT_UPDATED", 40);
    const locationStatus = ALLOWED_LOCATION_STATUSES.has(rawLocStatus)
      ? rawLocStatus
      : "LOCATION_NOT_UPDATED";

    const { data: existing } = await supabase
      .from("app_installations")
      .select("installation_id, app_version, build_number, session_count, first_installed_at")
      .eq("installation_id", installationId)
      .maybeSingle();

    const nextSessionCount = existing
      ? Number(existing.session_count ?? 0) + (body.is_new_session === true ? 1 : 0)
      : 1;

    const { error: upsertErr } = await supabase.from("app_installations").upsert(
      {
        installation_id: installationId,
        app_channel: appChannel,
        app_version: appVersion,
        build_number: buildNumber,
        first_installed_at: existing?.first_installed_at ?? nowIso,
        last_active_at: nowIso,
        last_sync_at: nowIso,
        installation_status: "ACTIVE",
        android_version: androidVersion,
        android_api_level: androidApiLevel,
        device_manufacturer: manufacturer,
        device_brand: brand,
        device_model: model,
        cpu_architecture: cpuArch,
        screen_resolution_category: screenCategory,
        update_available: updateAvailable,
        location_permission_status: locationStatus,
        session_count: nextSessionCount,
        updated_at: nowIso,
      },
      { onConflict: "installation_id" }
    );

    if (upsertErr) {
      return jsonResponse({ ok: false, error: "Could not register installation." }, 500);
    }

    // Keep normalized device_analytics table in sync
    await supabase.from("device_analytics").upsert(
      {
        installation_id: installationId,
        device_manufacturer: manufacturer,
        device_brand: brand,
        device_model: model,
        android_version: androidVersion,
        android_api_level: androidApiLevel,
        cpu_architecture: cpuArch,
        screen_resolution_category: screenCategory,
        app_channel: appChannel,
        app_version: appVersion,
        build_number: buildNumber,
        first_seen_at: existing?.first_installed_at ?? nowIso,
        last_active_at: nowIso,
        updated_at: nowIso,
      },
      { onConflict: "installation_id" }
    );

    // Record version transition when new installation or version/build upgraded
    if (
      !existing ||
      existing.app_version !== appVersion ||
      Number(existing.build_number) !== buildNumber
    ) {
      await supabase.from("app_version_history").insert({
        installation_id: installationId,
        app_channel: appChannel,
        previous_version: existing?.app_version ?? null,
        previous_build_number: existing ? Number(existing.build_number) : null,
        new_version: appVersion,
        new_build_number: buildNumber,
        detected_at: nowIso,
      });
    }

    if (body.is_new_session === true) {
      await supabase.from("app_sessions").insert({
        installation_id: installationId,
        app_channel: appChannel,
        app_version: appVersion,
        build_number: buildNumber,
        started_at: nowIso,
        duration_seconds: Math.max(0, Math.min(86400, Number(body.previous_session_seconds ?? 0) || 0)),
      });
    }

    // Best-effort rollup update
    await supabase.rpc("ctecs_refresh_daily_analytics");

    return jsonResponse({ ok: true, installation_id: installationId, synced_at: nowIso });
  }

  // ------------------------------------------------------------------
  // 2. Permission-Based Coarse Location Analytics Update
  // ------------------------------------------------------------------
  if (action === "log_location") {
    const rawLocStatus = cleanText(body.permission_status, "LOCATION_NOT_UPDATED", 40);
    const permissionStatus = ALLOWED_LOCATION_STATUSES.has(rawLocStatus)
      ? rawLocStatus
      : "LOCATION_NOT_UPDATED";

    const isGranted = permissionStatus === "LOCATION_ENABLED";
    const country = isGranted ? cleanOptionalText(body.country, 64) : null;
    const stateRegion = isGranted ? cleanOptionalText(body.state_region, 64) : null;
    const cityDistrict = isGranted ? cleanOptionalText(body.city_district, 64) : null;
    const approxLat = isGranted ? coarsenCoord(body.approx_latitude, -90, 90) : null;
    const approxLng = isGranted ? coarsenCoord(body.approx_longitude, -180, 180) : null;
    const accuracyMeters =
      isGranted && typeof body.location_accuracy_meters === "number" && Number.isFinite(body.location_accuracy_meters)
        ? Math.max(0, Math.min(100_000, body.location_accuracy_meters))
        : null;

    await supabase
      .from("app_installations")
      .update({
        location_permission_status: permissionStatus,
        approx_country: isGranted ? country : null,
        approx_state: isGranted ? stateRegion : null,
        approx_city: isGranted ? cityDistrict : null,
        last_location_updated_at: isGranted ? nowIso : null,
        last_sync_at: nowIso,
        updated_at: nowIso,
      })
      .eq("installation_id", installationId);

    if (isGranted && (country || stateRegion || cityDistrict || (approxLat !== null && approxLng !== null))) {
      await supabase.from("installation_locations").insert({
        installation_id: installationId,
        app_channel: appChannel,
        app_version: appVersion,
        permission_status: permissionStatus,
        country,
        state_region: stateRegion,
        city_district: cityDistrict,
        approx_latitude: approxLat,
        approx_longitude: approxLng,
        location_accuracy_meters: accuracyMeters,
        captured_at: nowIso,
      });
    }

    return jsonResponse({ ok: true, permission_status: permissionStatus, synced_at: nowIso });
  }

  // ------------------------------------------------------------------
  // 3. Delete Location Records when User Revokes Analytics Location Consent
  // ------------------------------------------------------------------
  if (action === "delete_installation_location") {
    await supabase
      .from("installation_locations")
      .delete()
      .eq("installation_id", installationId);

    await supabase
      .from("app_installations")
      .update({
        location_permission_status: "LOCATION_PERMISSION_DENIED",
        approx_country: null,
        approx_state: null,
        approx_city: null,
        last_location_updated_at: null,
        updated_at: nowIso,
      })
      .eq("installation_id", installationId);

    return jsonResponse({ ok: true, deleted: true });
  }

  // ------------------------------------------------------------------
  // 4. Privacy-Safe Usage Events Batch (queued offline events supported)
  // ------------------------------------------------------------------
  if (action === "log_events") {
    const rawEvents = Array.isArray(body.events) ? body.events.slice(0, 30) : [];
    const rows = rawEvents
      .map((ev) => {
        if (!ev || typeof ev !== "object") return null;
        const rec = ev as Record<string, unknown>;
        const eventName = cleanText(rec.event_name, "", 48).toLowerCase();
        if (!ALLOWED_EVENTS.has(eventName)) return null;
        return {
          installation_id: installationId,
          app_channel: appChannel,
          app_version: appVersion,
          build_number: buildNumber,
          event_name: eventName,
          feature_area: cleanText(rec.feature_area, "general", 32).toLowerCase(),
          metadata: sanitizeMetadata(rec.metadata),
          client_timestamp:
            typeof rec.client_timestamp === "string" && rec.client_timestamp.length <= 40
              ? rec.client_timestamp
              : null,
          created_at: nowIso,
        };
      })
      .filter((r): r is NonNullable<typeof r> => r !== null);

    if (rows.length > 0) {
      await supabase.from("app_events").insert(rows);
      await supabase
        .from("app_installations")
        .update({ last_active_at: nowIso, last_sync_at: nowIso, installation_status: "ACTIVE" })
        .eq("installation_id", installationId);
    }

    return jsonResponse({ ok: true, accepted: rows.length, synced_at: nowIso });
  }

  // ------------------------------------------------------------------
  // 5. Sanitized Non-PII Error & Crash Logging
  // ------------------------------------------------------------------
  if (action === "log_error") {
    const rawSeverity = cleanText(body.severity, "ERROR", 16).toUpperCase();
    const severity = ["WARNING", "ERROR", "CRASH"].includes(rawSeverity) ? rawSeverity : "ERROR";
    const errorType = cleanText(body.error_type, "RuntimeException", 80);
    const errorMessage = cleanText(body.error_message, "Unhandled application error", 240);
    const stackSummary = cleanOptionalText(body.stack_summary, 600);
    const deviceModel = cleanText(body.device_model, "Unknown", 64);
    const androidVersion = cleanText(body.android_version, "Unknown", 32);

    await supabase.from("app_error_logs").insert({
      installation_id: installationId,
      app_channel: appChannel,
      app_version: appVersion,
      build_number: buildNumber,
      severity,
      error_type: errorType,
      error_message: errorMessage,
      stack_summary: stackSummary,
      device_model: deviceModel,
      android_version: androidVersion,
      occurred_at: nowIso,
    });

    await supabase.rpc("ctecs_refresh_daily_analytics");

    return jsonResponse({ ok: true, logged: true, synced_at: nowIso });
  }

  return jsonResponse({ ok: false, error: "Unsupported telemetry action." }, 400);
});
