// Supabase Edge Function: ctecs-chat
// Powers CTECS Built-in Public Chat, isolated Private User<->Admin Chat,
// attachments, spam/abuse reporting, and server-authenticated 48-hour retention cleanup.
//
// Security:
// - Public & Private user operations authenticate via per-install UUID + secret chat_token
//   (SHA-256 verified against chat_users.chat_token_hash), preventing impersonation and
//   unauthorized editing/deletion of other users' messages.
// - Private conversations are strictly isolated to the owner installation_id.
// - run_scheduled_cleanup requires Authorization: Bearer <SUPABASE_SECRET_KEY>.

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const RETENTION_MS = 48 * 60 * 60 * 1000;
const MAX_MESSAGE_LEN = 2000;
const MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024; // 2 MB inline upload cap
const ALLOWED_MIME_TYPES = new Set([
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
const TYPING_TTL_MS = 8_000;
const RESERVED_ADMIN_NAMES = new Set([
  "admin",
  "administrator",
  "ctecs admin",
  "ctecsadmin",
  "ctecs support",
  "support admin",
  "system",
  "moderator",
  "mod",
  "root",
  "official admin",
  "staff",
]);

function isReservedAdminName(name: string): boolean {
  const normalized = name.toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
  const compact = normalized.replace(/\s+/g, "");
  if (RESERVED_ADMIN_NAMES.has(normalized) || RESERVED_ADMIN_NAMES.has(compact)) {
    return true;
  }
  return (
    normalized === "admin" ||
    normalized.startsWith("admin ") ||
    normalized.endsWith(" admin") ||
    normalized.includes("ctecs admin") ||
    normalized.includes("administrator")
  );
}

const SPAM_WINDOW_MS = 60_000;
const MAX_MESSAGES_PER_MINUTE = 15;
const MAX_RATE_LIMIT_ENTRIES = 10_000;
const userSendHits = new Map<string, { count: number; resetAt: number }>();

function pruneSpamMap(now: number) {
  if (userSendHits.size <= MAX_RATE_LIMIT_ENTRIES / 2) return;
  for (const [k, v] of userSendHits) {
    if (now >= v.resetAt) userSendHits.delete(k);
  }
  while (userSendHits.size >= MAX_RATE_LIMIT_ENTRIES) {
    const oldestKey = userSendHits.keys().next().value;
    if (oldestKey === undefined) break;
    userSendHits.delete(oldestKey);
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

function checkSpamLimit(userKey: string): boolean {
  const now = Date.now();
  pruneSpamMap(now);
  const entry = userSendHits.get(userKey);
  if (!entry || now >= entry.resetAt) {
    userSendHits.set(userKey, { count: 1, resetAt: now + SPAM_WINDOW_MS });
    return true;
  }
  if (entry.count >= MAX_MESSAGES_PER_MINUTE) {
    return false;
  }
  entry.count += 1;
  return true;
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

function constantTimeEquals(a: string, b: string): boolean {
  const ba = new TextEncoder().encode(a);
  const bb = new TextEncoder().encode(b);
  if (ba.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ba.length; i++) {
    diff |= ba[i] ^ bb[i];
  }
  return diff === 0;
}

function base64ToUint8Array(b64: string): Uint8Array {
  const binary = atob(b64);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

function sanitizeDisplayName(raw: unknown): string {
  const cleaned = typeof raw === "string"
    ? raw.replace(/\s+/g, " ").trim().slice(0, 40)
    : "";
  return cleaned;
}

function sanitizeContent(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().slice(0, MAX_MESSAGE_LEN) : "";
}

function getServiceClient() {
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  // Prefer Supabase's built-in SUPABASE_SERVICE_ROLE_KEY for PostgREST/Storage compatibility,
  // while still accepting CTECS_SUPABASE_SECRET_KEY for webhook/cron authentication.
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

async function runPurgeAndStorageCleanup(client: SupabaseClient) {
  const { data, error } = await client.rpc("purge_expired_chat_data");
  if (error) {
    throw new Error(error.message);
  }
  const result = (data as Record<string, unknown>) ?? {};
  const paths = Array.isArray(result.deleted_storage_paths)
    ? (result.deleted_storage_paths as string[]).filter(
        (p) => typeof p === "string" && p.length > 0
      )
    : [];

  let storageDeleted = 0;
  if (paths.length > 0) {
    const { error: rmErr } = await client.storage
      .from("chat-attachments")
      .remove(paths);
    if (!rmErr) {
      storageDeleted = paths.length;
    }
  }

  return {
    ...result,
    deleted_storage_objects: storageDeleted,
  };
}

async function runPurgeSafely(client: SupabaseClient) {
  try {
    await runPurgeAndStorageCleanup(client);
  } catch {
    // Non-fatal opportunistic retention cleanup
  }
}

async function attachSignedUrls(
  client: SupabaseClient,
  attachments: Array<Record<string, unknown>>
) {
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
}

async function fetchActiveTypingUsers(
  client: SupabaseClient,
  scope: "public" | "private",
  conversationId: string | null,
  excludeTyperKey: string
) {
  try {
    const cutoffIso = new Date(Date.now() - TYPING_TTL_MS).toISOString();
    let q = client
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

async function uploadOptionalAttachment(
  client: SupabaseClient,
  scope: "public" | "private",
  messageId: string,
  expiresAtIso: string,
  rawAttachment: unknown
): Promise<Record<string, unknown> | null> {
  if (!rawAttachment || typeof rawAttachment !== "object") return null;
  const att = rawAttachment as Record<string, unknown>;
  const base64Data = typeof att.base64_data === "string" ? att.base64_data.trim() : "";
  const mimeType = typeof att.mime_type === "string" ? att.mime_type.trim().toLowerCase() : "";
  const fileName = typeof att.file_name === "string"
    ? att.file_name.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 80)
    : "attachment";

  if (!base64Data || !ALLOWED_MIME_TYPES.has(mimeType)) return null;

  let bytes: Uint8Array;
  try {
    bytes = base64ToUint8Array(base64Data);
  } catch {
    return null;
  }
  if (bytes.byteLength === 0 || bytes.byteLength > MAX_ATTACHMENT_BYTES) {
    return null;
  }

  const storagePath = `${scope}/${messageId}/${crypto.randomUUID()}_${fileName}`;
  const { error: uploadErr } = await client.storage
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

  const { data: inserted, error: dbErr } = await client
    .from("chat_attachments")
    .insert(insertRow)
    .select("id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
    .single();

  if (dbErr || !inserted) {
    await client.storage.from("chat-attachments").remove([storagePath]);
    return null;
  }

  const signed = await attachSignedUrls(client, [inserted]);
  return signed[0] ?? null;
}

async function verifyOrRegisterUser(
  client: SupabaseClient,
  installationId: string,
  chatToken: string,
  displayName?: string
): Promise<
  | { ok: true; user: Record<string, unknown> }
  | { ok: false; response: Response }
> {
  if (!UUID_REGEX.test(installationId) || chatToken.length < 24) {
    return {
      ok: false,
      response: jsonResponse(
        { ok: false, error: "Valid installation_id and chat_token are required." },
        400
      ),
    };
  }

  const tokenHash = await sha256Hex(chatToken);
  const nowIso = new Date().toISOString();

  const { data: existing, error } = await client
    .from("chat_users")
    .select("*")
    .eq("installation_id", installationId)
    .maybeSingle();

  if (error) {
    console.error("[ctecs-chat] user lookup error:", error);
    return { ok: false, response: jsonResponse({ ok: false, error: "Unable to verify chat identity" }, 500) };
  }

  if (existing) {
    if (!constantTimeEquals(String(existing.chat_token_hash), tokenHash)) {
      return {
        ok: false,
        response: jsonResponse({ ok: false, error: "Chat identity verification failed." }, 403),
      };
    }

    const cleanName = displayName ? sanitizeDisplayName(displayName) : "";
    if (cleanName.length >= 2 && isReservedAdminName(cleanName)) {
      return {
        ok: false,
        response: jsonResponse(
          { ok: false, error: "This display name is reserved for Administrators." },
          400
        ),
      };
    }
    const updates: Record<string, unknown> = {
      last_seen_at: nowIso,
      updated_at: nowIso,
    };
    if (cleanName.length >= 2 && cleanName !== existing.display_name) {
      updates.display_name = cleanName;
      await client
        .from("chat_private_conversations")
        .update({ user_display_name: cleanName, updated_at: nowIso })
        .eq("user_installation_id", installationId);
    }

    const { data: updated } = await client
      .from("chat_users")
      .update(updates)
      .eq("installation_id", installationId)
      .select("*")
      .single();

    return { ok: true, user: updated ?? existing };
  }

  const cleanName = sanitizeDisplayName(displayName);
  if (cleanName.length < 2) {
    return {
      ok: false,
      response: jsonResponse(
        { ok: false, error: "Display name (2–40 characters) is required." },
        400
      ),
    };
  }
  if (isReservedAdminName(cleanName)) {
    return {
      ok: false,
      response: jsonResponse(
        { ok: false, error: "This display name is reserved for Administrators." },
        400
      ),
    };
  }

  const { data: created, error: createErr } = await client
    .from("chat_users")
    .insert({
      installation_id: installationId,
      chat_token_hash: tokenHash,
      display_name: cleanName,
      last_seen_at: nowIso,
      updated_at: nowIso,
    })
    .select("*")
    .single();

  if (createErr || !created) {
    if (createErr) console.error("[ctecs-chat] create chat user error:", createErr);
    return {
      ok: false,
      response: jsonResponse({ ok: false, error: "Failed to create chat profile" }, 500),
    };
  }

  return { ok: true, user: created };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { status: 200 });
  }
  if (req.method === "GET") {
    return jsonResponse({ ok: true, service: "ctecs-chat" }, 200);
  }
  if (req.method !== "POST") {
    return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
  }

  try {
  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return jsonResponse({ ok: false, error: "Invalid JSON payload" }, 400);
  }

  const action = String(body.action ?? "").trim();
  if (action === "health") {
    return jsonResponse({ ok: true, service: "ctecs-chat" }, 200);
  }

  let bundle: ReturnType<typeof getServiceClient>;
  try {
    bundle = getServiceClient();
  } catch (err) {
    console.error("[ctecs-chat] service client init error:", err);
    return jsonResponse({ ok: false, error: "Service configuration unavailable" }, 503);
  }

  const { client, serviceKey } = bundle;
  const nowMs = Date.now();
  const nowIso = new Date(nowMs).toISOString();

  // 1. Server-Authenticated Scheduled 48-Hour Cleanup (GitHub Actions cron / backend trigger)
  if (action === "run_scheduled_cleanup") {
    const authHeader = req.headers.get("Authorization") ?? "";
    const bearer = authHeader.startsWith("Bearer ")
      ? authHeader.slice("Bearer ".length).trim()
      : "";
    const configuredSecret =
      Deno.env.get("CTECS_SUPABASE_SECRET_KEY") ??
      Deno.env.get("SUPABASE_SECRET_KEY") ??
      "";
    const configuredServiceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

    const authorized =
      bearer.length > 0 &&
      ((configuredSecret.length > 0 && constantTimeEquals(bearer, configuredSecret)) ||
        (configuredServiceRole.length > 0 && constantTimeEquals(bearer, configuredServiceRole)) ||
        constantTimeEquals(bearer, serviceKey));

    if (!authorized) {
      return jsonResponse({ ok: false, error: "Unauthorized" }, 401);
    }

    try {
      const cleanupResult = await runPurgeAndStorageCleanup(client);
      return jsonResponse({ ok: true, cleanup: cleanupResult });
    } catch (err) {
      console.error("[ctecs-chat] scheduled cleanup error:", err);
      return jsonResponse({ ok: false, error: "Scheduled cleanup failed" }, 500);
    }
  }

  // Opportunistic purge so expired unpinned messages disappear immediately on read/write too
  await runPurgeSafely(client);

  const installationId = String(body.installation_id ?? "").trim();
  const chatToken = String(body.chat_token ?? "").trim();
  const displayNameInput = typeof body.display_name === "string" ? body.display_name : undefined;

  const auth = await verifyOrRegisterUser(client, installationId, chatToken, displayNameInput);
  if (!auth.ok) {
    return auth.response;
  }
  const user = auth.user;

  // 2. Register / Update User Profile
  if (action === "register_user") {
    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id, unread_by_user, status, is_pinned")
      .eq("user_installation_id", installationId)
      .maybeSingle();

    return jsonResponse({
      ok: true,
      user: {
        installation_id: user.installation_id,
        display_name: user.display_name,
        is_muted: Boolean(user.is_muted),
      },
      unread_private_count: Number(conv?.unread_by_user ?? 0),
      synced_at: nowIso,
    });
  }

  // 3. Lightweight Unread & Online Activity Poll (for notifications & badges)
  if (action === "poll_unread") {
    const onlineCutoff = new Date(nowMs - 10 * 60 * 1000).toISOString();
    const [{ data: conv }, { count: onlineCount }] = await Promise.all([
      client
        .from("chat_private_conversations")
        .select("id, unread_by_user, last_message_preview, last_message_at")
        .eq("user_installation_id", installationId)
        .maybeSingle(),
      client
        .from("chat_users")
        .select("installation_id", { count: "exact", head: true })
        .gte("last_seen_at", onlineCutoff),
    ]);

    let latestAdminMessage: Record<string, unknown> | null = null;
    if (conv && Number(conv.unread_by_user ?? 0) > 0) {
      const { data: msg } = await client
        .from("chat_private_messages")
        .select("id, sender_name, content, created_at")
        .eq("conversation_id", conv.id)
        .eq("sender_role", "admin")
        .eq("is_deleted", false)
        .order("created_at", { ascending: false })
        .limit(1)
        .maybeSingle();
      latestAdminMessage = msg ?? null;
    }

    return jsonResponse({
      ok: true,
      unread_private_count: Number(conv?.unread_by_user ?? 0),
      latest_admin_reply: latestAdminMessage,
      online_users_count: onlineCount ?? 1,
      synced_at: nowIso,
    });
  }

  // 4. Fetch Public Chat Messages (STRICTLY public messages only)
  if (action === "get_public_messages") {
    const limit = Math.min(200, Math.max(10, Number(body.limit ?? 100) || 100));
    const search = String(body.search ?? "").trim().toLowerCase();
    const onlineCutoff = new Date(nowMs - 10 * 60 * 1000).toISOString();

    const [{ data: messages, error }, { count: onlineCount }, { data: conv }, typingUsers] = await Promise.all([
      client
        .from("chat_public_messages")
        .select("*")
        .or(`is_pinned.eq.true,expires_at.gt.${nowIso}`)
        .order("created_at", { ascending: false })
        .limit(limit),
      client
        .from("chat_users")
        .select("installation_id", { count: "exact", head: true })
        .gte("last_seen_at", onlineCutoff),
      client
        .from("chat_private_conversations")
        .select("*")
        .eq("user_installation_id", installationId)
        .maybeSingle(),
      fetchActiveTypingUsers(client, "public", null, `user:${installationId}`),
    ]);

    if (error) {
      console.error("[ctecs-chat] get public messages error:", error);
      return jsonResponse({ ok: false, error: "Unable to load public messages" }, 500);
    }

    const ordered = (messages ?? []).slice().reverse().filter((row) => {
      if (!search) return true;
      const hay = `${row.sender_name ?? ""} ${row.content ?? ""}`.toLowerCase();
      return hay.includes(search);
    });

    const msgIds = ordered.map((m) => String(m.id));
    const attMap = new Map<string, Array<Record<string, unknown>>>();
    if (msgIds.length > 0) {
      const { data: atts } = await client
        .from("chat_attachments")
        .select("id, public_message_id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
        .in("public_message_id", msgIds);
      const signedAll = await attachSignedUrls(
        client,
        (atts ?? []) as Array<Record<string, unknown>>
      );
      (atts ?? []).forEach((raw, idx) => {
        const mid = String(raw.public_message_id ?? "");
        if (!mid) return;
        const list = attMap.get(mid) ?? [];
        list.push(signedAll[idx]);
        attMap.set(mid, list);
      });
    }

    const hydrated = ordered.map((row) => ({
      ...row,
      attachments: attMap.get(String(row.id)) ?? [],
    }));

    return jsonResponse({
      ok: true,
      online_users_count: Math.max(1, onlineCount ?? 1),
      unread_private_count: Number(conv?.unread_by_user ?? 0),
      private_conversation: conv ?? null,
      typing_users: typingUsers,
      messages: hydrated,
      synced_at: nowIso,
    });
  }

  // 5. Send Public Message
  if (action === "send_public_message") {
    if (Boolean(user.is_muted)) {
      return jsonResponse({ ok: false, error: "You have been muted by an administrator." }, 403);
    }
    if (!checkSpamLimit(installationId)) {
      return jsonResponse({ ok: false, error: "Slow down — too many messages sent in a minute." }, 429);
    }

    const content = sanitizeContent(body.content);
    const hasAttachment = body.attachment && typeof body.attachment === "object";
    if (!content && !hasAttachment) {
      return jsonResponse({ ok: false, error: "Message text or attachment is required." }, 400);
    }

    const clientMessageId = UUID_REGEX.test(String(body.client_message_id ?? ""))
      ? String(body.client_message_id)
      : crypto.randomUUID();
    const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? ""))
      ? String(body.reply_to_id)
      : null;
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

    const expiresAtIso = new Date(nowMs + RETENTION_MS).toISOString();
    const { data: inserted, error: insErr } = await client
      .from("chat_public_messages")
      .upsert(
        {
          client_message_id: clientMessageId,
          sender_installation_id: installationId,
          sender_name: String(user.display_name),
          sender_role: "user",
          content: content || "[Attachment]",
          reply_to_id: replyToId,
          reply_preview_sender: replyPreviewSender,
          reply_preview_text: replyPreviewText,
          forwarded_from_sender: forwardedFrom,
          created_at: nowIso,
          expires_at: expiresAtIso,
        },
        { onConflict: "client_message_id" }
      )
      .select("*")
      .single();

    if (insErr || !inserted) {
      if (insErr) console.error("[ctecs-chat] send public message error:", insErr);
      return jsonResponse({ ok: false, error: "Failed to send message" }, 500);
    }

    try {
      await client
        .from("chat_typing_status")
        .delete()
        .eq("typer_key", `user:${installationId}`);
    } catch {
      // Ignore non-fatal typing indicator cleanup failures
    }

    const uploaded = await uploadOptionalAttachment(
      client,
      "public",
      String(inserted.id),
      String(inserted.expires_at),
      body.attachment
    );

    return jsonResponse({
      ok: true,
      message: { ...inserted, attachments: uploaded ? [uploaded] : [] },
      synced_at: nowIso,
    });
  }

  // 6. Edit Own Public Message
  if (action === "edit_public_message") {
    const messageId = String(body.message_id ?? "").trim();
    const content = sanitizeContent(body.content);
    if (!UUID_REGEX.test(messageId) || !content) {
      return jsonResponse({ ok: false, error: "Valid message_id and content are required." }, 400);
    }

    const { data: msg } = await client
      .from("chat_public_messages")
      .select("id, sender_installation_id, sender_role, is_deleted")
      .eq("id", messageId)
      .maybeSingle();

    if (!msg) return jsonResponse({ ok: false, error: "Message not found" }, 404);
    if (msg.sender_role !== "user" || msg.sender_installation_id !== installationId) {
      return jsonResponse({ ok: false, error: "You can only edit your own messages." }, 403);
    }
    if (msg.is_deleted) {
      return jsonResponse({ ok: false, error: "Deleted messages cannot be edited." }, 400);
    }

    const { data: updated, error: updErr } = await client
      .from("chat_public_messages")
      .update({ content, is_edited: true, edited_at: nowIso })
      .eq("id", messageId)
      .select("*")
      .single();

    if (updErr) {
      console.error("[ctecs-chat] edit public message error:", updErr);
      return jsonResponse({ ok: false, error: "Unable to edit message" }, 500);
    }
    return jsonResponse({ ok: true, message: updated, synced_at: nowIso });
  }

  // 7. Delete Own Public Message
  if (action === "delete_public_message") {
    const messageId = String(body.message_id ?? "").trim();
    if (!UUID_REGEX.test(messageId)) {
      return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
    }

    const { data: msg } = await client
      .from("chat_public_messages")
      .select("id, sender_installation_id, sender_role")
      .eq("id", messageId)
      .maybeSingle();

    if (!msg) return jsonResponse({ ok: false, error: "Message not found" }, 404);
    if (msg.sender_role !== "user" || msg.sender_installation_id !== installationId) {
      return jsonResponse({ ok: false, error: "You can only delete your own messages." }, 403);
    }

    const { data: atts } = await client
      .from("chat_attachments")
      .select("storage_path")
      .eq("public_message_id", messageId);
    const paths = (atts ?? []).map((a) => String(a.storage_path)).filter(Boolean);
    if (paths.length > 0) {
      await client.storage.from("chat-attachments").remove(paths);
      await client.from("chat_attachments").delete().eq("public_message_id", messageId);
    }

    const { error: delErr } = await client
      .from("chat_public_messages")
      .update({
        content: "This message was deleted",
        is_deleted: true,
        deleted_at: nowIso,
        deleted_by_role: "user",
      })
      .eq("id", messageId);

    if (delErr) {
      console.error("[ctecs-chat] delete public message error:", delErr);
      return jsonResponse({ ok: false, error: "Unable to delete message" }, 500);
    }
    return jsonResponse({ ok: true, deleted: true, message_id: messageId, synced_at: nowIso });
  }

  // 8. Report Message (Spam / Abuse)
  if (action === "report_message") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const messageId = String(body.message_id ?? "").trim();
    const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 400) : "";

    if (!UUID_REGEX.test(messageId) || reason.length < 3) {
      return jsonResponse({ ok: false, error: "Valid message_id and reason are required." }, 400);
    }

    const { error: repErr } = await client.from("chat_reports").upsert(
      {
        scope,
        message_id: messageId,
        reporter_installation_id: installationId,
        reason,
        status: "open",
      },
      { onConflict: "message_id,reporter_installation_id", ignoreDuplicates: true }
    );

    if (repErr) {
      console.error("[ctecs-chat] report message error:", repErr);
      return jsonResponse({ ok: false, error: "Unable to submit report" }, 500);
    }
    return jsonResponse({ ok: true, reported: true, synced_at: nowIso });
  }

  // 9. Get Own Private Conversation with Admin (STRICT owner isolation)
  if (action === "get_private_conversation") {
    const markRead = body.mark_read !== false;
    const { data: conv, error: convErr } = await client
      .from("chat_private_conversations")
      .select("*")
      .eq("user_installation_id", installationId)
      .maybeSingle();

    if (convErr) {
      console.error("[ctecs-chat] get private conversation error:", convErr);
      return jsonResponse({ ok: false, error: "Unable to load conversation" }, 500);
    }

    if (!conv) {
      return jsonResponse({
        ok: true,
        conversation: null,
        typing_users: [],
        messages: [],
        synced_at: nowIso,
      });
    }

    if (markRead) {
      if (Number(conv.unread_by_user ?? 0) > 0) {
        await client
          .from("chat_private_conversations")
          .update({ unread_by_user: 0, updated_at: nowIso })
          .eq("id", conv.id);
        conv.unread_by_user = 0;
      }
      await client
        .from("chat_private_messages")
        .update({ read_at: nowIso })
        .eq("conversation_id", conv.id)
        .eq("sender_role", "admin")
        .is("read_at", null);
    }

    let msgQuery = client
      .from("chat_private_messages")
      .select("*")
      .eq("conversation_id", conv.id)
      .order("created_at", { ascending: false })
      .limit(200);

    if (!conv.is_pinned) {
      msgQuery = msgQuery.or(`is_pinned.eq.true,expires_at.gt.${nowIso}`);
    }

    const [{ data: messages, error: msgErr }, typingUsers] = await Promise.all([
      msgQuery,
      fetchActiveTypingUsers(client, "private", String(conv.id), `user:${installationId}`),
    ]);
    if (msgErr) {
      console.error("[ctecs-chat] get private messages error:", msgErr);
      return jsonResponse({ ok: false, error: "Unable to load private messages" }, 500);
    }

    const ordered = (messages ?? []).slice().reverse();
    const msgIds = ordered.map((m) => String(m.id));
    const attMap = new Map<string, Array<Record<string, unknown>>>();
    if (msgIds.length > 0) {
      const { data: atts } = await client
        .from("chat_attachments")
        .select("id, private_message_id, storage_bucket, storage_path, file_name, mime_type, size_bytes")
        .in("private_message_id", msgIds);
      const signedAll = await attachSignedUrls(
        client,
        (atts ?? []) as Array<Record<string, unknown>>
      );
      (atts ?? []).forEach((raw, idx) => {
        const mid = String(raw.private_message_id ?? "");
        if (!mid) return;
        const list = attMap.get(mid) ?? [];
        list.push(signedAll[idx]);
        attMap.set(mid, list);
      });
    }

    const hydrated = ordered.map((row) => ({
      ...row,
      attachments: attMap.get(String(row.id)) ?? [],
    }));

    return jsonResponse({
      ok: true,
      conversation: conv,
      typing_users: typingUsers,
      messages: hydrated,
      synced_at: nowIso,
    });
  }

  // 10. Send Private Message to Admin (strictly inside caller's own conversation)
  if (action === "send_private_message") {
    if (Boolean(user.is_muted)) {
      return jsonResponse({ ok: false, error: "You have been muted by an administrator." }, 403);
    }
    if (!checkSpamLimit(`priv:${installationId}`)) {
      return jsonResponse({ ok: false, error: "Slow down — too many messages sent in a minute." }, 429);
    }

    const content = sanitizeContent(body.content);
    const hasAttachment = body.attachment && typeof body.attachment === "object";
    if (!content && !hasAttachment) {
      return jsonResponse({ ok: false, error: "Message text or attachment is required." }, 400);
    }

    // Ensure owner's private conversation exists
    const { data: existingConv } = await client
      .from("chat_private_conversations")
      .select("*")
      .eq("user_installation_id", installationId)
      .maybeSingle();

    let conv = existingConv;
    if (!conv) {
      const { data: createdConv, error: createConvErr } = await client
        .from("chat_private_conversations")
        .insert({
          user_installation_id: installationId,
          user_display_name: String(user.display_name),
          status: "open",
          unread_by_admin: 0,
          unread_by_user: 0,
          last_message_preview: (content || "[Attachment]").slice(0, 120),
          last_message_at: nowIso,
          updated_at: nowIso,
        })
        .select("*")
        .single();
      if (createConvErr || !createdConv) {
        if (createConvErr) console.error("[ctecs-chat] create private conversation error:", createConvErr);
        return jsonResponse({ ok: false, error: "Failed to start private conversation" }, 500);
      }
      conv = createdConv;
    }

    const clientMessageId = UUID_REGEX.test(String(body.client_message_id ?? ""))
      ? String(body.client_message_id)
      : crypto.randomUUID();
    const replyToId = UUID_REGEX.test(String(body.reply_to_id ?? ""))
      ? String(body.reply_to_id)
      : null;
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
        .eq("conversation_id", conv.id)
        .maybeSingle();
      if (parent) {
        replyPreviewSender = String(parent.sender_name);
        replyPreviewText = parent.is_deleted ? "Message deleted" : String(parent.content).slice(0, 120);
      }
    }

    const expiresAtIso = new Date(nowMs + RETENTION_MS).toISOString();
    const { data: inserted, error: insErr } = await client
      .from("chat_private_messages")
      .upsert(
        {
          client_message_id: clientMessageId,
          conversation_id: conv.id,
          sender_installation_id: installationId,
          sender_name: String(user.display_name),
          sender_role: "user",
          content: content || "[Attachment]",
          reply_to_id: replyToId,
          reply_preview_sender: replyPreviewSender,
          reply_preview_text: replyPreviewText,
          forwarded_from_sender: forwardedFrom,
          created_at: nowIso,
          expires_at: expiresAtIso,
        },
        { onConflict: "client_message_id" }
      )
      .select("*")
      .single();

    if (insErr || !inserted) {
      if (insErr) console.error("[ctecs-chat] send private message error:", insErr);
      return jsonResponse({ ok: false, error: "Failed to send private message" }, 500);
    }

    try {
      await client
        .from("chat_typing_status")
        .delete()
        .eq("typer_key", `user:${installationId}`);
    } catch {
      // Ignore non-fatal typing indicator cleanup failures
    }

    const uploaded = await uploadOptionalAttachment(
      client,
      "private",
      String(inserted.id),
      String(inserted.expires_at),
      body.attachment
    );

    // Reopen resolved query if user sends a new follow-up message
    const nextStatus = conv.status === "resolved" ? "open" : conv.status;
    await client
      .from("chat_private_conversations")
      .update({
        user_display_name: String(user.display_name),
        status: nextStatus,
        unread_by_admin: Number(conv.unread_by_admin ?? 0) + 1,
        last_message_preview: (content || "[Attachment]").slice(0, 120),
        last_message_at: nowIso,
        updated_at: nowIso,
      })
      .eq("id", conv.id);

    return jsonResponse({
      ok: true,
      conversation_id: conv.id,
      message: { ...inserted, attachments: uploaded ? [uploaded] : [] },
      synced_at: nowIso,
    });
  }

  // 11. Edit Own Private Message
  if (action === "edit_private_message") {
    const messageId = String(body.message_id ?? "").trim();
    const content = sanitizeContent(body.content);
    if (!UUID_REGEX.test(messageId) || !content) {
      return jsonResponse({ ok: false, error: "Valid message_id and content are required." }, 400);
    }

    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id")
      .eq("user_installation_id", installationId)
      .maybeSingle();
    if (!conv) return jsonResponse({ ok: false, error: "Conversation not found" }, 404);

    const { data: msg } = await client
      .from("chat_private_messages")
      .select("id, conversation_id, sender_installation_id, sender_role, is_deleted")
      .eq("id", messageId)
      .eq("conversation_id", conv.id)
      .maybeSingle();

    if (!msg) return jsonResponse({ ok: false, error: "Message not found" }, 404);
    if (msg.sender_role !== "user" || msg.sender_installation_id !== installationId) {
      return jsonResponse({ ok: false, error: "You can only edit your own messages." }, 403);
    }
    if (msg.is_deleted) {
      return jsonResponse({ ok: false, error: "Deleted messages cannot be edited." }, 400);
    }

    const { data: updated, error: updErr } = await client
      .from("chat_private_messages")
      .update({ content, is_edited: true, edited_at: nowIso })
      .eq("id", messageId)
      .select("*")
      .single();

    if (updErr) {
      console.error("[ctecs-chat] edit private message error:", updErr);
      return jsonResponse({ ok: false, error: "Unable to edit message" }, 500);
    }
    return jsonResponse({ ok: true, message: updated, synced_at: nowIso });
  }

  // 12. Delete Own Private Message
  if (action === "delete_private_message") {
    const messageId = String(body.message_id ?? "").trim();
    if (!UUID_REGEX.test(messageId)) {
      return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
    }

    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id")
      .eq("user_installation_id", installationId)
      .maybeSingle();
    if (!conv) return jsonResponse({ ok: false, error: "Conversation not found" }, 404);

    const { data: msg } = await client
      .from("chat_private_messages")
      .select("id, conversation_id, sender_installation_id, sender_role")
      .eq("id", messageId)
      .eq("conversation_id", conv.id)
      .maybeSingle();

    if (!msg) return jsonResponse({ ok: false, error: "Message not found" }, 404);
    if (msg.sender_role !== "user" || msg.sender_installation_id !== installationId) {
      return jsonResponse({ ok: false, error: "You can only delete your own messages." }, 403);
    }

    const { data: atts } = await client
      .from("chat_attachments")
      .select("storage_path")
      .eq("private_message_id", messageId);
    const paths = (atts ?? []).map((a) => String(a.storage_path)).filter(Boolean);
    if (paths.length > 0) {
      await client.storage.from("chat-attachments").remove(paths);
      await client.from("chat_attachments").delete().eq("private_message_id", messageId);
    }

    const { error: delErr } = await client
      .from("chat_private_messages")
      .update({
        content: "This message was deleted",
        is_deleted: true,
        deleted_at: nowIso,
        deleted_by_role: "user",
      })
      .eq("id", messageId);

    if (delErr) {
      console.error("[ctecs-chat] delete private message error:", delErr);
      return jsonResponse({ ok: false, error: "Unable to delete message" }, 500);
    }
    return jsonResponse({ ok: true, deleted: true, message_id: messageId, synced_at: nowIso });
  }

  // 13. Delete Own Unpinned Private Conversation
  if (action === "delete_own_private_conversation") {
    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id, is_pinned")
      .eq("user_installation_id", installationId)
      .maybeSingle();

    if (!conv) return jsonResponse({ ok: true, deleted: false, synced_at: nowIso });
    if (conv.is_pinned) {
      return jsonResponse(
        { ok: false, error: "This conversation is pinned by Admin and cannot be deleted by users." },
        403
      );
    }

    const { data: msgIds } = await client
      .from("chat_private_messages")
      .select("id")
      .eq("conversation_id", conv.id);
    const ids = (msgIds ?? []).map((m) => String(m.id));
    if (ids.length > 0) {
      const { data: atts } = await client
        .from("chat_attachments")
        .select("storage_path")
        .in("private_message_id", ids);
      const paths = (atts ?? []).map((a) => String(a.storage_path)).filter(Boolean);
      if (paths.length > 0) {
        await client.storage.from("chat-attachments").remove(paths);
      }
    }

    await client.from("chat_private_conversations").delete().eq("id", conv.id);
    return jsonResponse({ ok: true, deleted: true, synced_at: nowIso });
  }

  // 14. Pin / Unpin Personal Message inside caller's OWN Private Conversation
  if (action === "toggle_pin_own_private_message") {
    const messageId = String(body.message_id ?? "").trim();
    const pinned = Boolean(body.is_pinned);
    if (!UUID_REGEX.test(messageId)) {
      return jsonResponse({ ok: false, error: "Valid message_id is required." }, 400);
    }

    const { data: conv } = await client
      .from("chat_private_conversations")
      .select("id")
      .eq("user_installation_id", installationId)
      .maybeSingle();
    if (!conv) return jsonResponse({ ok: false, error: "Conversation not found" }, 404);

    const { data: msg } = await client
      .from("chat_private_messages")
      .select("id, conversation_id, is_deleted")
      .eq("id", messageId)
      .eq("conversation_id", conv.id)
      .maybeSingle();
    if (!msg) return jsonResponse({ ok: false, error: "Message not found" }, 404);
    if (msg.is_deleted) {
      return jsonResponse({ ok: false, error: "Deleted messages cannot be pinned." }, 400);
    }

    // Never alter expires_at — original 48h timer always applies upon unpinning
    const { data: updated, error: pinErr } = await client
      .from("chat_private_messages")
      .update({ is_pinned: pinned, pinned_at: pinned ? nowIso : null })
      .eq("id", messageId)
      .select("*")
      .single();
    if (pinErr) {
      console.error("[ctecs-chat] pin private message error:", pinErr);
      return jsonResponse({ ok: false, error: "Unable to update pin state" }, 500);
    }
    if (!pinned) {
      await runPurgeSafely(client);
    }
    return jsonResponse({ ok: true, message: updated, synced_at: nowIso });
  }

  // 15. Real-time Typing Indicator (server-backed, expires automatically after 8 seconds)
  if (action === "set_typing") {
    const scope = String(body.scope ?? "public") === "private" ? "private" : "public";
    const isTyping = Boolean(body.is_typing);
    const typerKey = `user:${installationId}`;

    if (!isTyping) {
      await client.from("chat_typing_status").delete().eq("typer_key", typerKey);
      return jsonResponse({ ok: true, typing: false });
    }

    let conversationId: string | null = null;
    if (scope === "private") {
      const { data: conv } = await client
        .from("chat_private_conversations")
        .select("id")
        .eq("user_installation_id", installationId)
        .maybeSingle();
      conversationId = conv?.id ? String(conv.id) : null;
      if (!conversationId) {
        return jsonResponse({ ok: true, typing: false });
      }
    }

    await client.from("chat_typing_status").upsert(
      {
        typer_key: typerKey,
        scope,
        conversation_id: conversationId,
        display_name: String(user.display_name),
        sender_role: "user",
        updated_at: nowIso,
      },
      { onConflict: "typer_key" }
    );
    return jsonResponse({ ok: true, typing: true });
  }

  return jsonResponse({ ok: false, error: "Unsupported chat action" }, 400);
  } catch (err) {
    console.error("[ctecs-chat] unhandled error:", err);
    const message = err instanceof Error ? err.message : "Unexpected server error.";
    return jsonResponse({ ok: false, error: message }, 500);
  }
});
