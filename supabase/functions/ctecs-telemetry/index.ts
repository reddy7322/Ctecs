// =============================================================================
// CTECS Edge Function: ctecs-telemetry
// Handles privacy-compliant installation registration, installation source
// attribution, update history, testing/emulator device exclusion, deleted
// device tombstone enforcement, and optional permission-based GPS location sync.
// =============================================================================

import { createClient } from "npm:@supabase/supabase-js@2";

const responseHeaders: Record<string, string> = {
  "Content-Type": "application/json",
};

function jsonResponse(body: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: responseHeaders });
}

const MAX_RATE_LIMIT_ENTRIES = 10_000;
const RATE_LIMIT_WINDOW_MS = 60_000;
const MAX_REQUESTS_PER_MINUTE = 120;
const telemetryRateMap = new Map<string, { count: number; resetAt: number }>();

function checkTelemetryRateLimit(clientKey: string): boolean {
  const now = Date.now();
  if (telemetryRateMap.size > MAX_RATE_LIMIT_ENTRIES / 2) {
    for (const [k, v] of telemetryRateMap) {
      if (now >= v.resetAt) telemetryRateMap.delete(k);
    }
    while (telemetryRateMap.size >= MAX_RATE_LIMIT_ENTRIES) {
      const oldest = telemetryRateMap.keys().next().value;
      if (oldest === undefined) break;
      telemetryRateMap.delete(oldest);
    }
  }
  const entry = telemetryRateMap.get(clientKey);
  if (!entry || now >= entry.resetAt) {
    telemetryRateMap.set(clientKey, { count: 1, resetAt: now + RATE_LIMIT_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_REQUESTS_PER_MINUTE) {
    return false;
  }
  entry.count += 1;
  return true;
}

function getServiceClient() {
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

async function sha256Hex(input: string): Promise<string> {
  const bytes = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const CANONICAL_SOURCES = new Set([
  "Google Play Store",
  "GitHub / Direct APK",
  "CTECS Built-in Updater",
  "Shared APK",
  "Other Installer",
  "Unknown / Sideloaded",
]);

function normalizeInstallationSource(
  rawSource: unknown,
  rawInstallerPkg: unknown,
): string {
  const src = String(rawSource ?? "").trim();
  if (CANONICAL_SOURCES.has(src)) {
    return src;
  }
  const lowerSrc = src.toLowerCase();
  const pkg = String(rawInstallerPkg ?? "").trim().toLowerCase();

  if (
    lowerSrc.includes("play store") ||
    pkg === "com.android.vending" ||
    pkg === "com.google.android.feedback"
  ) {
    return "Google Play Store";
  }
  if (
    lowerSrc.includes("built-in updater") ||
    lowerSrc.includes("ctecs updater") ||
    pkg.startsWith("com.aistudio.") ||
    pkg.startsWith("com.ctecs") ||
    pkg.startsWith("com.example")
  ) {
    return "CTECS Built-in Updater";
  }
  if (
    lowerSrc.includes("shared apk") ||
    lowerSrc.includes("whatsapp") ||
    lowerSrc.includes("telegram") ||
    lowerSrc.includes("bluetooth") ||
    pkg.includes("whatsapp") ||
    pkg.includes("telegram") ||
    pkg.includes("challegram") ||
    pkg.includes("bluetooth") ||
    pkg.includes("sharelive") ||
    pkg.includes("quickshare")
  ) {
    return "Shared APK";
  }
  if (
    lowerSrc.includes("github") ||
    lowerSrc.includes("direct apk") ||
    pkg.includes("chrome") ||
    pkg.includes("firefox") ||
    pkg.includes("brave") ||
    pkg.includes("emmx") ||
    pkg.includes("sbrowser") ||
    pkg.includes("opera") ||
    pkg === "com.github.android" ||
    pkg.includes("providers.downloads")
  ) {
    return "GitHub / Direct APK";
  }
  if (
    lowerSrc.includes("other installer") ||
    pkg.includes("documentsui") ||
    pkg.includes("fileexplorer") ||
    pkg.includes("myfiles") ||
    pkg.includes("filemanager") ||
    pkg === "com.amazon.venezia" ||
    pkg === "com.sec.android.app.samsungapps" ||
    pkg === "org.fdroid.fdroid"
  ) {
    return "Other Installer";
  }
  return "Unknown / Sideloaded";
}

function isTestingOrEmulatorPayload(body: Record<string, unknown>): boolean {
  if (body.is_testing_device === true || body.is_physical_device === false) {
    return true;
  }
  const devObj = (body.device as Record<string, unknown> | undefined) ?? body;
  const manufacturer = String(
    devObj.manufacturer ?? body.device_manufacturer ?? "",
  ).trim().toLowerCase();
  const model = String(
    devObj.model ?? body.device_model ?? "",
  ).trim().toLowerCase();
  const brand = String(
    devObj.brand ?? body.device_brand ?? "",
  ).trim().toLowerCase();
  const device = String(
    devObj.device ?? body.device_name ?? "",
  ).trim().toLowerCase();
  const product = String(
    devObj.product ?? body.device_product ?? "",
  ).trim().toLowerCase();
  const hardware = String(
    devObj.hardware ?? body.device_hardware ?? "",
  ).trim().toLowerCase();
  const fingerprint = String(
    devObj.fingerprint ?? body.device_fingerprint ?? "",
  ).trim().toLowerCase();

  const allFields = [manufacturer, model, brand, device, product, hardware, fingerprint];
  if (allFields.some((f) => f.includes("robolectric"))) {
    return true;
  }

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
    device.startsWith("generic")
  ) {
    return true;
  }

  if (
    hardware === "goldfish" ||
    hardware === "ranchu" ||
    hardware === "vbox86" ||
    hardware.includes("nox") ||
    manufacturer === "genymotion" ||
    (brand.startsWith("generic") && device.startsWith("generic")) ||
    fingerprint.includes("sdk_gphone") ||
    fingerprint.includes("generic/sdk") ||
    fingerprint.includes("vbox86p")
  ) {
    return true;
  }

  return false;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { status: 200 });
  }
  if (req.method === "GET") {
    return jsonResponse({ ok: true, service: "ctecs-telemetry" }, 200);
  }
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  try {
    const body = (await req.json()) as Record<string, unknown>;
    const action = String(body.action ?? "sync_installation").trim();
    if (action === "health") {
      return jsonResponse({ ok: true, service: "ctecs-telemetry" }, 200);
    }

    const clientIp =
      req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
    if (!checkTelemetryRateLimit(clientIp)) {
      return jsonResponse({ ok: false, error: "Rate limit exceeded." }, 429);
    }

    const supabase = getServiceClient();

    if (action === "publish_release_channel") {
      const authHeader = req.headers.get("authorization") ?? "";
      const bearerToken = authHeader.toLowerCase().startsWith("bearer ")
        ? authHeader.slice(7).trim()
        : "";
      const allowedKeys = [
        Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ?? "",
        Deno.env.get("SUPABASE_SECRET_KEY") ?? "",
        Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
      ].filter((k) => k.length > 0);

      if (!bearerToken || !allowedKeys.includes(bearerToken)) {
        return jsonResponse({ ok: false, error: "Unauthorized." }, 401);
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

      const nowIso = new Date().toISOString();
      await supabase
        .from("release_channels")
        .update({ is_latest: false, updated_at: nowIso })
        .eq("channel", channel);

      await supabase.from("release_channels").upsert(
        {
          channel,
          version_name: versionName,
          version_code: versionCode,
          tag_name: tagName,
          release_url: releaseUrl,
          is_latest: true,
          published_at: nowIso,
          updated_at: nowIso,
        },
        { onConflict: "channel,version_name" },
      );

      return jsonResponse({ ok: true, channel, version_name: versionName });
    }

    if (isTestingOrEmulatorPayload(body)) {
      return jsonResponse({
        ok: true,
        excluded: true,
        reason: "testing_device_excluded",
      });
    }

    if (action === "sync_installation") {
      const installationId = String(body.installation_id ?? "").trim();
      const installToken =
        req.headers.get("x-install-token")?.trim() ||
        String(body.install_token ?? "").trim();

      if (!UUID_REGEX.test(installationId)) {
        return jsonResponse({ ok: false, error: "Invalid installation_id UUID." }, 400);
      }
      if (!installToken || installToken.length < 16) {
        return jsonResponse({ ok: false, error: "Missing or invalid install_token." }, 400);
      }

      // Check deleted_installations tombstone table
      const { data: deletedTombstone } = await supabase
        .from("deleted_installations")
        .select("installation_id, deleted_at")
        .eq("installation_id", installationId)
        .maybeSingle();

      if (deletedTombstone) {
        return jsonResponse(
          {
            ok: false,
            error: "Installation record was permanently deleted by an administrator.",
            code: "INSTALLATION_DELETED",
            installation_id: installationId,
          },
          410,
        );
      }

      const tokenHash = await sha256Hex(`${installationId}:${installToken}`);
      const nowIso = new Date().toISOString();

      const appVersion = String(body.app_version ?? "1.0.0").slice(0, 48);
      const appVersionCode = Number(body.app_version_code ?? 1) || 1;
      const rawChannel = String(body.release_channel ?? "stable").toLowerCase();
      const releaseChannel = rawChannel === "beta" ? "beta" : "stable";

      const installerPackage = body.installer_package
        ? String(body.installer_package).slice(0, 160)
        : null;
      const installationSource = normalizeInstallationSource(
        body.installation_source,
        installerPackage,
      );

      const devObj = (body.device as Record<string, unknown> | undefined) ?? body;
      const manufacturer = String(
        devObj.manufacturer ?? body.device_manufacturer ?? "Unknown",
      ).slice(0, 64);
      const model = String(
        devObj.model ?? body.device_model ?? "Unknown",
      ).slice(0, 80);
      const brand = String(
        devObj.brand ?? body.device_brand ?? manufacturer,
      ).slice(0, 64);
      const deviceName = String(
        devObj.device ?? body.device_name ?? "Unknown",
      ).slice(0, 64);
      const product = String(
        devObj.product ?? body.device_product ?? "Unknown",
      ).slice(0, 64);
      const hardware = String(
        devObj.hardware ?? body.device_hardware ?? "Unknown",
      ).slice(0, 64);
      const androidVersion = String(
        devObj.android_version ?? body.android_version ?? "Unknown",
      ).slice(0, 32);
      const androidSdkInt = Number(
        devObj.android_sdk_int ?? body.android_sdk_int ?? 34,
      ) || 34;

      try {
        await supabase.rpc("purge_expired_device_locations");
      } catch {
        // Ignore housekeeping error
      }

      const { data: latestChannelRelease } = await supabase
        .from("release_channels")
        .select("version_name, version_code")
        .eq("channel", releaseChannel)
        .eq("is_latest", true)
        .order("published_at", { ascending: false })
        .limit(1)
        .maybeSingle();

      const { data: existingInstall, error: lookupError } = await supabase
        .from("app_installations")
        .select("*")
        .eq("installation_id", installationId)
        .maybeSingle();

      if (lookupError) {
        return jsonResponse({ ok: false, error: "Database lookup failed." }, 500);
      }

      let resolvedEventType: "install" | "upgrade" | "channel_change" | "active" = "active";
      let updateStatus = "up_to_date";

      if (
        latestChannelRelease &&
        latestChannelRelease.version_name &&
        latestChannelRelease.version_name !== appVersion &&
        Number(latestChannelRelease.version_code ?? 0) > appVersionCode
      ) {
        updateStatus = "update_available";
      }

      if (!existingInstall) {
        resolvedEventType = "install";
        if (updateStatus === "up_to_date") {
          updateStatus = "new_install";
        }

        const { data: trackingState } = await supabase
          .from("installation_tracking_state")
          .select("reset_at")
          .eq("state_key", "global")
          .maybeSingle();

        const resetAtMs =
          trackingState &&
          typeof trackingState.reset_at === "string" &&
          !Number.isNaN(Date.parse(trackingState.reset_at))
            ? Date.parse(trackingState.reset_at)
            : 0;

        const clientInstalledAt = String(body.installed_at ?? "").trim();
        const clientInstalledMs =
          clientInstalledAt && !Number.isNaN(Date.parse(clientInstalledAt))
            ? Date.parse(clientInstalledAt)
            : Date.parse(nowIso);

        // Enforce "start from now only": never allow a newly registered installation
        // to backdate installed_at before the global stats reset timestamp.
        const effectiveInstalledMs =
          resetAtMs > 0 && clientInstalledMs < resetAtMs
            ? Date.parse(nowIso)
            : clientInstalledMs;
        const installedAtIso = new Date(effectiveInstalledMs).toISOString();

        const { error: insertError } = await supabase.from("app_installations").insert({
          installation_id: installationId,
          install_token_hash: tokenHash,
          app_version: appVersion,
          app_version_code: appVersionCode,
          release_channel: releaseChannel,
          previous_app_version: null,
          previous_app_version_code: null,
          update_status: updateStatus,
          installation_source: installationSource,
          previous_installation_source: null,
          installer_package: installerPackage,
          update_count: 0,
          update_history: [],
          is_testing_device: false,
          installed_at: installedAtIso,
          last_active_at: nowIso,
          last_updated_at: null,
          created_at: nowIso,
          updated_at: nowIso,
        });

        if (insertError) {
          return jsonResponse({ ok: false, error: "Failed to register installation." }, 500);
        }
      } else {
        if (existingInstall.install_token_hash !== tokenHash) {
          return jsonResponse({ ok: false, error: "Invalid installation credentials." }, 403);
        }

        const existingVersionCode = Number(existingInstall.app_version_code ?? 0);
        const versionChanged =
          existingInstall.app_version !== appVersion ||
          (existingVersionCode > 0 && existingVersionCode !== appVersionCode);
        const channelChanged = existingInstall.release_channel !== releaseChannel;

        if (versionChanged) {
          resolvedEventType = "upgrade";
          if (updateStatus !== "update_available") {
            updateStatus = "updated";
          }
        } else if (channelChanged) {
          resolvedEventType = "channel_change";
        } else {
          resolvedEventType = "active";
        }

        const existingHistory = Array.isArray(existingInstall.update_history)
          ? existingInstall.update_history
          : [];

        const updatedHistory = versionChanged
          ? [
              {
                previous_version: existingInstall.app_version,
                previous_version_code: existingVersionCode || null,
                new_version: appVersion,
                new_version_code: appVersionCode,
                release_channel: releaseChannel,
                installation_source: installationSource,
                previous_installation_source:
                  existingInstall.installation_source ?? "Unknown / Sideloaded",
                updated_at: nowIso,
              },
              ...existingHistory,
            ].slice(0, 25)
          : existingHistory;

        const nextUpdateCount = versionChanged
          ? Number(existingInstall.update_count ?? 0) + 1
          : Number(existingInstall.update_count ?? 0);

        const nextInstallationSource =
          installationSource !== "Unknown / Sideloaded" ||
          !existingInstall.installation_source
            ? installationSource
            : existingInstall.installation_source;

        const { error: updateError } = await supabase
          .from("app_installations")
          .update({
            app_version: appVersion,
            app_version_code: appVersionCode,
            release_channel: releaseChannel,
            previous_app_version: versionChanged
              ? existingInstall.app_version
              : existingInstall.previous_app_version,
            previous_app_version_code: versionChanged
              ? existingVersionCode || existingInstall.previous_app_version_code
              : existingInstall.previous_app_version_code,
            update_status: updateStatus,
            installation_source: nextInstallationSource,
            previous_installation_source: versionChanged
              ? existingInstall.installation_source
              : existingInstall.previous_installation_source,
            installer_package: installerPackage ?? existingInstall.installer_package,
            update_count: nextUpdateCount,
            update_history: updatedHistory,
            is_testing_device: false,
            last_active_at: nowIso,
            last_updated_at: versionChanged ? nowIso : existingInstall.last_updated_at,
            updated_at: nowIso,
          })
          .eq("installation_id", installationId);

        if (updateError) {
          return jsonResponse({ ok: false, error: "Failed to update installation." }, 500);
        }
      }

      // Upsert device_information using exact schema columns
      await supabase.from("device_information").upsert(
        {
          installation_id: installationId,
          manufacturer,
          model,
          brand,
          device: deviceName,
          product,
          hardware,
          is_physical_device: true,
          android_version: androidVersion,
          android_sdk_int: androidSdkInt,
          updated_at: nowIso,
        },
        { onConflict: "installation_id" },
      );

      // Deduplicated installation_activity insert
      const eventId =
        typeof body.event_id === "string" && UUID_REGEX.test(body.event_id)
          ? body.event_id
          : null;

      try {
        await supabase
          .from("installation_activity")
          .upsert(
            {
              ...(eventId ? { event_id: eventId } : {}),
              installation_id: installationId,
              event_type: resolvedEventType,
              app_version: appVersion,
              release_channel: releaseChannel,
              installation_source: installationSource,
              previous_app_version:
                resolvedEventType === "upgrade" ? existingInstall?.app_version ?? null : null,
              occurred_at: nowIso,
            },
            eventId ? { onConflict: "event_id" } : undefined,
          );
      } catch {
        // Ignore non-fatal activity log error
      }

      // Optional permission-based foreground location sync
      let locationUpdated = false;
      const locationPayload = body.location as Record<string, unknown> | undefined;
      if (
        locationPayload &&
        locationPayload.consent_granted === true &&
        typeof locationPayload.latitude === "number" &&
        typeof locationPayload.longitude === "number" &&
        Number.isFinite(locationPayload.latitude) &&
        Number.isFinite(locationPayload.longitude) &&
        Math.abs(locationPayload.latitude) <= 90 &&
        Math.abs(locationPayload.longitude) <= 180
      ) {
        const retentionDays = Math.min(
          365,
          Math.max(1, Number(locationPayload.retention_days ?? 30) || 30),
        );
        const expiresAt = new Date(
          Date.now() + retentionDays * 86400 * 1000,
        ).toISOString();
        const accuracyMeters =
          typeof locationPayload.accuracy_meters === "number" &&
          Number.isFinite(locationPayload.accuracy_meters) &&
          locationPayload.accuracy_meters >= 0
            ? locationPayload.accuracy_meters
            : null;
        const approximateLocation = locationPayload.approximate_location
          ? String(locationPayload.approximate_location).slice(0, 140)
          : null;

        const { error: locError } = await supabase.from("device_locations").upsert(
          {
            installation_id: installationId,
            latitude: locationPayload.latitude,
            longitude: locationPayload.longitude,
            approximate_location: approximateLocation,
            accuracy_meters: accuracyMeters,
            location_captured_at: String(locationPayload.captured_at ?? nowIso),
            retention_days: retentionDays,
            expires_at: expiresAt,
            updated_at: nowIso,
          },
          { onConflict: "installation_id" },
        );
        locationUpdated = !locError;
      }

      return jsonResponse({
        ok: true,
        installation_id: installationId,
        event_type: resolvedEventType,
        update_status: updateStatus,
        release_channel: releaseChannel,
        installation_source: installationSource,
        location_updated: locationUpdated,
        synced_at: nowIso,
      });
    }

    if (action === "delete_location") {
      const installationId = String(body.installation_id ?? "").trim();
      const installToken =
        req.headers.get("x-install-token")?.trim() ||
        String(body.install_token ?? "").trim();

      if (!UUID_REGEX.test(installationId) || !installToken) {
        return jsonResponse({ ok: false, error: "Invalid credentials." }, 400);
      }

      const tokenHash = await sha256Hex(`${installationId}:${installToken}`);
      const { data: existingInstall } = await supabase
        .from("app_installations")
        .select("install_token_hash")
        .eq("installation_id", installationId)
        .maybeSingle();

      if (!existingInstall || existingInstall.install_token_hash !== tokenHash) {
        return jsonResponse({ ok: false, error: "Unauthorized." }, 403);
      }

      await supabase
        .from("device_locations")
        .delete()
        .eq("installation_id", installationId);

      return jsonResponse({ ok: true, deleted: true });
    }

    return jsonResponse({ ok: false, error: `Unsupported action: ${action}` }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Unexpected server error.";
    return jsonResponse({ ok: false, error: message }, 500);
  }
});
