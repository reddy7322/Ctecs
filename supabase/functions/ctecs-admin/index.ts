// =============================================================================
// CTECS Edge Function: ctecs-admin
// Secure backend-verified Admin authentication (pbkdf2_sha256), installation
// analytics, installation source attribution, testing device exclusion, and
// individual & bulk device deletion with tombstone enforcement.
// =============================================================================

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

const responseHeaders: Record<string, string> = {
  "Content-Type": "application/json",
  "Cache-Control": "no-store",
};

function jsonResponse(body: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: responseHeaders });
}

function getServiceClient(): SupabaseClient {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey =
    Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ??
    Deno.env.get("SUPABASE_SECRET_KEY") ??
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ??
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

async function sha256Hex(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return toHex(new Uint8Array(digest));
}

async function derivePbkdf2Sha256Hex(
  passcode: string,
  saltHex: string,
  iterations = 210000,
): Promise<string> {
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
      salt: fromHex(saltHex),
      iterations,
      hash: "SHA-256",
    },
    keyMaterial,
    256,
  );
  return toHex(new Uint8Array(bits));
}

async function hashPasscodeRecord(passcode: string, iterations = 210000): Promise<string> {
  const saltHex = toHex(crypto.getRandomValues(new Uint8Array(16)));
  const digestHex = await derivePbkdf2Sha256Hex(passcode, saltHex, iterations);
  return `pbkdf2_sha256$${iterations}$${saltHex}$${digestHex}`;
}

async function verifyPasscodeRecord(passcode: string, encodedHash: string): Promise<boolean> {
  const parts = encodedHash.split("$");
  if (parts.length !== 4 || parts[0] !== "pbkdf2_sha256") return false;
  const iterations = Number(parts[1]) || 210000;
  const saltHex = parts[2];
  const expectedHex = parts[3];
  const computedHex = await derivePbkdf2Sha256Hex(passcode, saltHex, iterations);
  return timingSafeEqualHex(computedHex, expectedHex);
}

function timingSafeEqualHex(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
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
    .select("id")
    .eq("username", "admin")
    .maybeSingle();

  if (existing) return;

  const initialPasscode = (Deno.env.get("CTECS_ADMIN_INITIAL_PASSCODE") ?? "").trim();
  if (!initialPasscode) return;

  const encodedHash = await hashPasscodeRecord(initialPasscode);
  await supabase.from("admin_accounts").insert({
    username: "admin",
    passcode_hash: encodedHash,
    must_change_passcode: true,
    failed_attempts: 0,
  });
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

  await supabase.rpc("purge_expired_admin_sessions").catch(() => null);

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

      if (
        adminAcc.locked_until &&
        new Date(adminAcc.locked_until).getTime() > Date.now()
      ) {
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

      const isValid = await verifyPasscodeRecord(passcode, adminAcc.passcode_hash);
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

      await supabase
        .from("admin_accounts")
        .update({
          failed_attempts: 0,
          locked_until: null,
          updated_at: new Date().toISOString(),
        })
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
    // 2. Logout
    // -------------------------------------------------------------------------
    if (action === "logout") {
      const rawToken =
        req.headers.get("x-admin-session")?.trim() ||
        String(body.session_token ?? "").trim();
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
    // 3. Change Passcode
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

      const matches = await verifyPasscodeRecord(currentPasscode, adminAcc.passcode_hash);
      if (!matches) {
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

      await supabase.rpc("purge_expired_device_locations").catch(() => null);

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
        )
        .catch(() => null);

      return jsonResponse({
        ok: true,
        cleared_count: allIds.length,
        reset_at: nowIso,
        synced_at: nowIso,
      });
    }

    // -------------------------------------------------------------------------
    // 9. Publish Release Channel Metadata (GitHub Actions Release Webhook)
    // -------------------------------------------------------------------------
    if (action === "publish_release_channel") {
      const auth = await requireAdminSession(supabase, req, body);
      if (auth instanceof Response) return auth;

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

    return jsonResponse({ ok: false, error: `Unknown admin action: ${action}` }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Unexpected server error.";
    return jsonResponse({ ok: false, error: message }, 500);
  }
});
