// Supabase Edge Function: ctecs-admin-api
// Server-authoritative Admin Dashboard API serving real Supabase analytics data.
// Every request MUST carry a valid, unexpired Bearer token issued by ctecs-admin-auth.
// Records administrative access & sensitive operations in admin_audit_logs.

import { createClient, SupabaseClient } from "https://esm.sh/@supabase/supabase-js@2";

const INACTIVITY_EXPIRY_MS = 30 * 60 * 1000;

const JSON_HEADERS: Record<string, string> = {
  "Content-Type": "application/json",
  "Cache-Control": "no-store, no-cache, must-revalidate",
  "X-Content-Type-Options": "nosniff",
};

function jsonResponse(payload: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(payload), { status, headers: JSON_HEADERS });
}

async function sha256Hex(value: string): Promise<string> {
  const bytes = new Uint8Array(
    await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value))
  );
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function getServiceClient(): SupabaseClient {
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

interface VerifiedSession {
  id: string;
  clientFingerprint: string;
  expiresAt: string;
}

async function requireAdminSession(
  supabase: SupabaseClient,
  req: Request
): Promise<VerifiedSession | null> {
  const authHeader = req.headers.get("Authorization") ?? "";
  const rawToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
  if (rawToken.length < 32) return null;

  const tokenHash = await sha256Hex(rawToken);
  const nowIso = new Date().toISOString();

  const { data: session } = await supabase
    .from("admin_sessions")
    .select("id, client_fingerprint, expires_at, absolute_expires_at, revoked_at")
    .eq("token_hash", tokenHash)
    .maybeSingle();

  if (
    !session ||
    session.revoked_at ||
    session.expires_at <= nowIso ||
    session.absolute_expires_at <= nowIso
  ) {
    return null;
  }

  const nextExpires = new Date(
    Math.min(Date.now() + INACTIVITY_EXPIRY_MS, Date.parse(session.absolute_expires_at))
  ).toISOString();

  await supabase
    .from("admin_sessions")
    .update({ last_activity_at: nowIso, expires_at: nextExpires })
    .eq("id", session.id);

  return {
    id: session.id,
    clientFingerprint: session.client_fingerprint,
    expiresAt: nextExpires,
  };
}

function countByKey<T>(rows: T[], keyFn: (row: T) => string): Array<{ label: string; count: number }> {
  const map = new Map<string, number>();
  for (const r of rows) {
    const label = keyFn(r).trim() || "Unknown";
    map.set(label, (map.get(label) ?? 0) + 1);
  }
  return Array.from(map.entries())
    .map(([label, count]) => ({ label, count }))
    .sort((a, b) => b.count - a.count);
}

function csvEscape(v: unknown): string {
  const s = v === null || v === undefined ? "" : String(v);
  if (/[",\n\r]/.test(s)) return `"${s.replace(/"/g, '""')}"`;
  return s;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed." }, 405);
  }

  let supabase: SupabaseClient;
  try {
    supabase = getServiceClient();
  } catch {
    return jsonResponse({ ok: false, error: "Admin backend is not configured." }, 503);
  }

  const session = await requireAdminSession(supabase, req);
  if (!session) {
    return jsonResponse({ ok: false, error: "Unauthorized or expired admin session." }, 401);
  }

  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid request payload." }, 400);
  }

  const action = String(body.action ?? "overview").trim().toLowerCase();
  const nowMs = Date.now();
  const nowIso = new Date(nowMs).toISOString();
  const dayAgoIso = new Date(nowMs - 24 * 3600 * 1000).toISOString();
  const weekAgoIso = new Date(nowMs - 7 * 24 * 3600 * 1000).toISOString();
  const monthAgoIso = new Date(nowMs - 30 * 24 * 3600 * 1000).toISOString();
  const todayStartIso = new Date(new Date().setUTCHours(0, 0, 0, 0)).toISOString();

  // Refresh non-destructive installation status buckets before reporting
  await supabase.rpc("ctecs_refresh_installation_statuses");

  // ------------------------------------------------------------------
  // 1. OVERVIEW
  // ------------------------------------------------------------------
  if (action === "overview") {
    const [installRes, releaseRes, errorRes] = await Promise.all([
      supabase.from("app_installations").select("*").order("last_active_at", { ascending: false }).limit(5000),
      supabase.from("app_releases").select("*").order("released_at", { ascending: false }).limit(20),
      supabase.from("app_error_logs").select("*").order("created_at", { ascending: false }).limit(15),
    ]);

    const installs = installRes.data ?? [];
    const releases = releaseRes.data ?? [];
    const recentErrors = errorRes.data ?? [];

    const stableInstalls = installs.filter((i) => i.app_channel === "stable");
    const betaInstalls = installs.filter((i) => i.app_channel === "beta");
    const activeInstalls = installs.filter((i) => i.installation_status === "ACTIVE");
    const newToday = installs.filter((i) => i.first_installed_at >= todayStartIso).length;
    const activeToday = installs.filter((i) => i.last_active_at >= dayAgoIso).length;
    const activeWeek = installs.filter((i) => i.last_active_at >= weekAgoIso).length;
    const activeMonth = installs.filter((i) => i.last_active_at >= monthAgoIso).length;
    const locationEnabled = installs.filter((i) => i.location_permission_status === "LOCATION_ENABLED").length;
    const uniqueModels = new Set(installs.map((i) => `${i.device_manufacturer} ${i.device_model}`)).size;

    const latestStable =
      releases.find((r) => r.app_channel === "stable" && r.is_latest) ??
      releases.find((r) => r.app_channel === "stable") ??
      null;
    const latestBeta =
      releases.find((r) => r.app_channel === "beta" && r.is_latest) ??
      releases.find((r) => r.app_channel === "beta") ??
      null;

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      session_expires_at: session.expiresAt,
      metrics: {
        total_installations: installs.length,
        active_installations: activeInstalls.length,
        stable_installations: stableInstalls.length,
        beta_installations: betaInstalls.length,
        active_devices: activeInstalls.length,
        new_installations_today: newToday,
        active_today: activeToday,
        active_this_week: activeWeek,
        active_this_month: activeMonth,
        location_enabled_installations: locationEnabled,
        unique_device_models: uniqueModels,
      },
      releases: {
        stable_version: latestStable?.version_name ?? "Unavailable",
        stable_build: latestStable?.build_number ?? 0,
        beta_version: latestBeta?.version_name ?? "Unavailable",
        beta_build: latestBeta?.build_number ?? 0,
      },
      stable_vs_beta: {
        stable_total: stableInstalls.length,
        stable_active: stableInstalls.filter((i) => i.installation_status === "ACTIVE").length,
        beta_total: betaInstalls.length,
        beta_active: betaInstalls.filter((i) => i.installation_status === "ACTIVE").length,
      },
      recent_installations: installs.slice(0, 10),
      recent_errors: recentErrors.slice(0, 10),
    });
  }

  // ------------------------------------------------------------------
  // 2. INSTALLATIONS (Search, Filter, Sort, Pagination)
  // ------------------------------------------------------------------
  if (action === "installations") {
    const page = Math.max(0, Number(body.page ?? 0) || 0);
    const pageSize = Math.max(1, Math.min(100, Number(body.page_size ?? 25) || 25));
    const search = typeof body.search === "string" ? body.search.trim() : "";
    const channel = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
    const status = typeof body.status === "string" ? body.status.trim().toUpperCase() : "";
    const manufacturer = typeof body.manufacturer === "string" ? body.manufacturer.trim() : "";
    const model = typeof body.device_model === "string" ? body.device_model.trim() : "";
    const androidVer = typeof body.android_version === "string" ? body.android_version.trim() : "";
    const appVer = typeof body.app_version === "string" ? body.app_version.trim() : "";
    const country = typeof body.country === "string" ? body.country.trim() : "";
    const stateRegion = typeof body.state_region === "string" ? body.state_region.trim() : "";
    const sortBy = String(body.sort_by ?? "last_active_at");
    const allowedSortCols = new Set(["last_active_at", "first_installed_at", "app_version", "build_number"]);
    const orderCol = allowedSortCols.has(sortBy) ? sortBy : "last_active_at";
    const ascending = body.sort_asc === true;

    let q = supabase.from("app_installations").select("*", { count: "exact" });
    if (channel === "stable" || channel === "beta") q = q.eq("app_channel", channel);
    if (["ACTIVE", "INACTIVE", "POTENTIALLY_UNINSTALLED", "SYNC_PENDING"].includes(status)) {
      q = q.eq("installation_status", status);
    }
    if (manufacturer) q = q.ilike("device_manufacturer", `%${manufacturer}%`);
    if (model) q = q.ilike("device_model", `%${model}%`);
    if (androidVer) q = q.eq("android_version", androidVer);
    if (appVer) q = q.eq("app_version", appVer);
    if (country) q = q.ilike("approx_country", `%${country}%`);
    if (stateRegion) q = q.ilike("approx_state", `%${stateRegion}%`);
    if (search) {
      const safeSearch = search.replace(/[%_,()]/g, "");
      if (safeSearch) {
        q = q.or(
          `installation_id.ilike.%${safeSearch}%,device_model.ilike.%${safeSearch}%,device_manufacturer.ilike.%${safeSearch}%,app_version.ilike.%${safeSearch}%,approx_city.ilike.%${safeSearch}%`
        );
      }
    }

    const from = page * pageSize;
    const to = from + pageSize - 1;
    const { data, count, error } = await q.order(orderCol, { ascending }).range(from, to);

    if (error) {
      return jsonResponse({ ok: false, error: "Failed to query installations." }, 500);
    }

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      total_count: count ?? 0,
      page,
      page_size: pageSize,
      items: data ?? [],
    });
  }

  // ------------------------------------------------------------------
  // 3. INSTALLATION DETAIL (Activity History + Version History + Locations)
  // ------------------------------------------------------------------
  if (action === "installation_detail") {
    const installationId = String(body.installation_id ?? "").trim();
    if (!installationId) {
      return jsonResponse({ ok: false, error: "installation_id is required." }, 400);
    }

    const [instRes, eventsRes, versionsRes, locsRes, errorsRes] = await Promise.all([
      supabase.from("app_installations").select("*").eq("installation_id", installationId).maybeSingle(),
      supabase.from("app_events").select("*").eq("installation_id", installationId).order("created_at", { ascending: false }).limit(30),
      supabase.from("app_version_history").select("*").eq("installation_id", installationId).order("detected_at", { ascending: false }).limit(15),
      supabase.from("installation_locations").select("id, permission_status, country, state_region, city_district, approx_latitude, approx_longitude, location_accuracy_meters, captured_at").eq("installation_id", installationId).order("captured_at", { ascending: false }).limit(10),
      supabase.from("app_error_logs").select("*").eq("installation_id", installationId).order("created_at", { ascending: false }).limit(10),
    ]);

    await supabase.from("admin_audit_logs").insert({
      session_id: session.id,
      action: "VIEW_INSTALLATION_DETAIL",
      target_resource: installationId,
      client_fingerprint: session.clientFingerprint,
      details: { included_coarse_location: (locsRes.data?.length ?? 0) > 0 },
    });

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      installation: instRes.data ?? null,
      events: eventsRes.data ?? [],
      version_history: versionsRes.data ?? [],
      locations: locsRes.data ?? [],
      errors: errorsRes.data ?? [],
    });
  }

  // ------------------------------------------------------------------
  // 4. DEVICES ANALYTICS
  // ------------------------------------------------------------------
  if (action === "devices") {
    const channel = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
    const status = typeof body.status === "string" ? body.status.trim().toUpperCase() : "";
    const manufacturer = typeof body.manufacturer === "string" ? body.manufacturer.trim() : "";
    const androidVer = typeof body.android_version === "string" ? body.android_version.trim() : "";

    let q = supabase.from("app_installations").select("*").limit(5000);
    if (channel === "stable" || channel === "beta") q = q.eq("app_channel", channel);
    if (["ACTIVE", "INACTIVE", "POTENTIALLY_UNINSTALLED", "SYNC_PENDING"].includes(status)) {
      q = q.eq("installation_status", status);
    }
    if (manufacturer) q = q.ilike("device_manufacturer", `%${manufacturer}%`);
    if (androidVer) q = q.eq("android_version", androidVer);

    const { data } = await q;
    const rows = data ?? [];

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      total_unique_installations: rows.length,
      active_count: rows.filter((r) => r.installation_status === "ACTIVE").length,
      inactive_count: rows.filter((r) => r.installation_status !== "ACTIVE").length,
      by_model: countByKey(rows, (r) => `${r.device_manufacturer} ${r.device_model}`).slice(0, 25),
      by_manufacturer: countByKey(rows, (r) => r.device_manufacturer).slice(0, 20),
      by_android_version: countByKey(rows, (r) => `Android ${r.android_version}`),
      by_channel: countByKey(rows, (r) => r.app_channel.toUpperCase()),
      by_app_version: countByKey(rows, (r) => `v${r.app_version} (${r.build_number})`).slice(0, 20),
      by_architecture: countByKey(rows, (r) => r.cpu_architecture),
    });
  }

  // ------------------------------------------------------------------
  // 5. LOCATION ANALYTICS (Coarse Clustered Reporting Only by Default)
  // ------------------------------------------------------------------
  if (action === "locations") {
    const channel = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
    let instQ = supabase.from("app_installations").select("*").limit(5000);
    let locQ = supabase
      .from("installation_locations")
      .select("installation_id, app_channel, app_version, country, state_region, city_district, approx_latitude, approx_longitude, captured_at")
      .order("captured_at", { ascending: false })
      .limit(3000);

    if (channel === "stable" || channel === "beta") {
      instQ = instQ.eq("app_channel", channel);
      locQ = locQ.eq("app_channel", channel);
    }

    const [instRes, locRes] = await Promise.all([instQ, locQ]);
    const installs = instRes.data ?? [];
    const locs = locRes.data ?? [];

    // Deduplicate to latest coarse location per installation_id
    const latestByInstall = new Map<string, (typeof locs)[number]>();
    for (const loc of locs) {
      if (!latestByInstall.has(loc.installation_id)) {
        latestByInstall.set(loc.installation_id, loc);
      }
    }
    const uniqueLocs = Array.from(latestByInstall.values());

    // Coarse grid clusters (~11km regional aggregation for safe map markers)
    const clusterMap = new Map<
      string,
      { lat: number; lng: number; count: number; stable: number; beta: number; label: string }
    >();
    for (const loc of uniqueLocs) {
      if (loc.approx_latitude === null || loc.approx_longitude === null) continue;
      const cLat = Math.round(loc.approx_latitude * 10) / 10;
      const cLng = Math.round(loc.approx_longitude * 10) / 10;
      const key = `${cLat},${cLng}`;
      const existing = clusterMap.get(key);
      const regionLabel = [loc.city_district, loc.state_region, loc.country].filter(Boolean).join(", ") || "Region";
      if (existing) {
        existing.count += 1;
        if (loc.app_channel === "beta") existing.beta += 1;
        else existing.stable += 1;
      } else {
        clusterMap.set(key, {
          lat: cLat,
          lng: cLng,
          count: 1,
          stable: loc.app_channel === "beta" ? 0 : 1,
          beta: loc.app_channel === "beta" ? 1 : 0,
          label: regionLabel,
        });
      }
    }

    await supabase.from("admin_audit_logs").insert({
      session_id: session.id,
      action: "VIEW_LOCATION_ANALYTICS",
      target_resource: "installation_locations",
      client_fingerprint: session.clientFingerprint,
      details: { channel: channel || "all", coarse_clusters: clusterMap.size },
    });

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      permission_breakdown: countByKey(installs, (i) => i.location_permission_status),
      by_country: countByKey(uniqueLocs.filter((l) => l.country), (l) => l.country ?? "Unknown"),
      by_state: countByKey(uniqueLocs.filter((l) => l.state_region), (l) => l.state_region ?? "Unknown"),
      by_city: countByKey(uniqueLocs.filter((l) => l.city_district), (l) => l.city_district ?? "Unknown").slice(0, 20),
      last_location_update: uniqueLocs[0]?.captured_at ?? null,
      clusters: Array.from(clusterMap.values()).sort((a, b) => b.count - a.count).slice(0, 80),
    });
  }

  // ------------------------------------------------------------------
  // 6. CHANNEL ANALYTICS (Stable or Beta)
  // ------------------------------------------------------------------
  if (action === "channel_analytics") {
    const channel = String(body.channel ?? "stable").trim().toLowerCase() === "beta" ? "beta" : "stable";
    const [instRes, releaseRes, errRes] = await Promise.all([
      supabase.from("app_installations").select("*").eq("app_channel", channel).limit(5000),
      supabase.from("app_releases").select("*").eq("app_channel", channel).order("released_at", { ascending: false }).limit(10),
      supabase.from("app_error_logs").select("severity, app_version, error_type, created_at").eq("app_channel", channel).order("created_at", { ascending: false }).limit(200),
    ]);

    const installs = instRes.data ?? [];
    const releases = releaseRes.data ?? [];
    const errors = errRes.data ?? [];
    const latest = releases.find((r) => r.is_latest) ?? releases[0] ?? null;
    const latestVer = latest?.version_name ?? installs[0]?.app_version ?? "Unavailable";
    const onLatestCount = latest ? installs.filter((i) => i.app_version === latest.version_name).length : 0;
    const adoptionPercent = installs.length > 0 ? Math.round((onLatestCount * 100) / installs.length) : 0;

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      channel,
      total_installations: installs.length,
      active_installations: installs.filter((i) => i.installation_status === "ACTIVE").length,
      new_today: installs.filter((i) => i.first_installed_at >= todayStartIso).length,
      current_version: latestVer,
      latest_build: latest?.build_number ?? 0,
      update_adoption_percent: adoptionPercent,
      by_version: countByKey(installs, (i) => `v${i.app_version}`),
      by_build: countByKey(installs, (i) => `Build ${i.build_number}`),
      by_device_model: countByKey(installs, (i) => `${i.device_manufacturer} ${i.device_model}`).slice(0, 15),
      by_android_version: countByKey(installs, (i) => `Android ${i.android_version}`),
      by_region: countByKey(installs.filter((i) => i.approx_state || i.approx_country), (i) => i.approx_state ?? i.approx_country ?? "Unknown").slice(0, 15),
      error_count: errors.filter((e) => e.severity === "ERROR").length,
      crash_count: errors.filter((e) => e.severity === "CRASH").length,
    });
  }

  // ------------------------------------------------------------------
  // 7. USAGE ANALYTICS
  // ------------------------------------------------------------------
  if (action === "usage_analytics") {
    const [instRes, dailyRes, eventsRes] = await Promise.all([
      supabase.from("app_installations").select("installation_id, app_channel, first_installed_at, last_active_at, session_count").limit(5000),
      supabase.from("app_analytics_daily").select("*").order("metric_date", { ascending: false }).limit(30),
      supabase.from("app_events").select("event_name, feature_area, created_at").gte("created_at", monthAgoIso).limit(3000),
    ]);

    const installs = instRes.data ?? [];
    const events = eventsRes.data ?? [];
    const dau = installs.filter((i) => i.last_active_at >= dayAgoIso).length;
    const wau = installs.filter((i) => i.last_active_at >= weekAgoIso).length;
    const mau = installs.filter((i) => i.last_active_at >= monthAgoIso).length;
    const newMonth = installs.filter((i) => i.first_installed_at >= monthAgoIso).length;
    const returningMonth = installs.filter((i) => i.last_active_at >= monthAgoIso && i.first_installed_at < monthAgoIso).length;
    const totalSessions = installs.reduce((acc, i) => acc + (Number(i.session_count) || 0), 0);
    const avgSessions = installs.length > 0 ? Math.round((totalSessions / installs.length) * 10) / 10 : 0;

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      dau,
      wau,
      mau,
      new_installations_30d: newMonth,
      returning_installations_30d: returningMonth,
      avg_sessions_per_installation: avgSessions,
      feature_usage: countByKey(events, (e) => e.feature_area).slice(0, 12),
      daily_series: (dailyRes.data ?? []).reverse(),
    });
  }

  // ------------------------------------------------------------------
  // 8. ERRORS & CRASHES
  // ------------------------------------------------------------------
  if (action === "errors") {
    const channel = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
    const severity = typeof body.severity === "string" ? body.severity.trim().toUpperCase() : "";
    let q = supabase.from("app_error_logs").select("*").order("created_at", { ascending: false }).limit(100);
    if (channel === "stable" || channel === "beta") q = q.eq("app_channel", channel);
    if (["WARNING", "ERROR", "CRASH"].includes(severity)) q = q.eq("severity", severity);
    const { data } = await q;
    const rows = data ?? [];
    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      crash_count: rows.filter((r) => r.severity === "CRASH").length,
      error_count: rows.filter((r) => r.severity === "ERROR").length,
      items: rows,
    });
  }

  // ------------------------------------------------------------------
  // 9. ADMIN SETTINGS, RETENTION, AUDIT LOGS & CSV EXPORT
  // ------------------------------------------------------------------
  if (action === "settings_get") {
    const [cfgRes, auditRes] = await Promise.all([
      supabase.from("admin_retention_config").select("*").eq("id", 1).maybeSingle(),
      supabase.from("admin_audit_logs").select("*").order("created_at", { ascending: false }).limit(40),
    ]);
    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      retention: cfgRes.data ?? {
        analytics_retention_days: 180,
        location_retention_days: 90,
        error_log_retention_days: 90,
      },
      audit_logs: auditRes.data ?? [],
    });
  }

  if (action === "settings_update") {
    const analyticsDays = Math.max(7, Math.min(1095, Number(body.analytics_retention_days ?? 180) || 180));
    const locationDays = Math.max(7, Math.min(365, Number(body.location_retention_days ?? 90) || 90));
    const errorDays = Math.max(7, Math.min(365, Number(body.error_log_retention_days ?? 90) || 90));

    await supabase.from("admin_retention_config").upsert({
      id: 1,
      analytics_retention_days: analyticsDays,
      location_retention_days: locationDays,
      error_log_retention_days: errorDays,
      updated_at: nowIso,
    });

    await supabase.from("admin_audit_logs").insert({
      session_id: session.id,
      action: "UPDATE_RETENTION_POLICY",
      target_resource: "admin_retention_config",
      client_fingerprint: session.clientFingerprint,
      details: {
        analytics_retention_days: analyticsDays,
        location_retention_days: locationDays,
        error_log_retention_days: errorDays,
      },
    });

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      retention: {
        analytics_retention_days: analyticsDays,
        location_retention_days: locationDays,
        error_log_retention_days: errorDays,
      },
    });
  }

  if (action === "purge_retention") {
    const { data: result } = await supabase.rpc("ctecs_apply_retention_policies");
    await supabase.from("admin_audit_logs").insert({
      session_id: session.id,
      action: "RUN_RETENTION_PURGE",
      target_resource: "retention_cleanup",
      client_fingerprint: session.clientFingerprint,
      details: (result as Record<string, unknown>) ?? {},
    });
    return jsonResponse({ ok: true, synced_at: nowIso, result: result ?? {} });
  }

  if (action === "export_csv") {
    const channel = typeof body.channel === "string" ? body.channel.trim().toLowerCase() : "";
    let q = supabase.from("app_installations").select("*").order("last_active_at", { ascending: false }).limit(2000);
    if (channel === "stable" || channel === "beta") q = q.eq("app_channel", channel);
    const { data } = await q;
    const rows = data ?? [];

    const header = [
      "installation_id",
      "app_channel",
      "app_version",
      "build_number",
      "installation_status",
      "device_manufacturer",
      "device_brand",
      "device_model",
      "android_version",
      "android_api_level",
      "location_permission_status",
      "approx_country",
      "approx_state",
      "approx_city",
      "first_installed_at",
      "last_active_at",
      "last_sync_at",
    ].join(",");

    const csvLines = rows.map((r) =>
      [
        r.installation_id,
        r.app_channel,
        r.app_version,
        r.build_number,
        r.installation_status,
        r.device_manufacturer,
        r.device_brand,
        r.device_model,
        r.android_version,
        r.android_api_level,
        r.location_permission_status,
        r.approx_country,
        r.approx_state,
        r.approx_city,
        r.first_installed_at,
        r.last_active_at,
        r.last_sync_at,
      ]
        .map(csvEscape)
        .join(",")
    );

    await supabase.from("admin_audit_logs").insert({
      session_id: session.id,
      action: "EXPORT_INSTALLATIONS_CSV",
      target_resource: "app_installations",
      client_fingerprint: session.clientFingerprint,
      details: { row_count: rows.length, channel: channel || "all" },
    });

    return jsonResponse({
      ok: true,
      synced_at: nowIso,
      row_count: rows.length,
      csv: [header, ...csvLines].join("\n"),
    });
  }

  return jsonResponse({ ok: false, error: "Unsupported admin API action." }, 400);
});
