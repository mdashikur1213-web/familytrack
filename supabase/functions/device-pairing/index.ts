import { withSupabase } from "npm:@supabase/server@1";

const CONSENT_VERSION = "2026-12-25-v1";
const ALLOWED_CATEGORIES = new Set([
  "location",
  "location_history",
  "app_usage",
  "screen_events",
  "device_status",
  "alerts",
  "safe_zones",
]);
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function json(data: unknown, status = 200) {
  return Response.json(data, { status });
}

function normalizeCode(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const normalized = value.toUpperCase().replace(/[^A-Z0-9]/g, "");
  return /^[A-HJ-NP-Z2-9]{12}$/.test(normalized) ? normalized : null;
}

async function sha256(value: string): Promise<string> {
  const bytes = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function generateCode(): string {
  const random = crypto.getRandomValues(new Uint8Array(12));
  const raw = Array.from(random, (b) => ALPHABET[b & 31]).join("");
  return raw.match(/.{1,4}/g)!.join("-");
}

export default {
  fetch: withSupabase({ auth: "user" }, async (req, ctx) => {
    if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

    const userId = ctx.userClaims?.id;
    if (!userId) return json({ error: "Authentication required" }, 401);

    let body: Record<string, unknown>;
    try {
      body = await req.json();
    } catch {
      return json({ error: "Invalid JSON body" }, 400);
    }

    if (body.action === "create") {
      const familyId = typeof body.family_id === "string" ? body.family_id : "";
      if (!/^[0-9a-f-]{36}$/i.test(familyId)) {
        return json({ error: "A valid family_id is required" }, 400);
      }

      const { data: membership, error: membershipError } = await ctx.supabase
        .from("family_members")
        .select("family_id")
        .eq("family_id", familyId)
        .eq("user_id", userId)
        .eq("role", "admin")
        .eq("status", "active")
        .maybeSingle();

      if (membershipError || !membership) {
        return json({ error: "You are not an active admin of this family" }, 403);
      }

      const windowStart = new Date(Date.now() - 15 * 60 * 1000).toISOString();
      const { count: recentInvitations, error: rateLimitError } = await ctx.supabaseAdmin
        .from("device_pairing_codes")
        .select("id", { count: "exact", head: true })
        .eq("created_by", userId)
        .gte("created_at", windowStart);

      if (rateLimitError) {
        return json({ error: "Could not verify pairing invitation limits. Try again shortly." }, 503);
      }
      if ((recentInvitations ?? 0) >= 5) {
        return json({ error: "Pairing invitation limit reached. Try again in 15 minutes." }, 429);
      }

      const rawCode = generateCode();
      const normalizedCode = normalizeCode(rawCode);
      if (!normalizedCode) {
        return json({ error: "Could not generate a valid pairing code. Please try again." }, 500);
      }
      const codeHash = await sha256(normalizedCode);
      const expiresAt = new Date(Date.now() + 10 * 60 * 1000).toISOString();

      const { data: invitation, error } = await ctx.supabaseAdmin
        .from("device_pairing_codes")
        .insert({
          family_id: familyId,
          created_by: userId,
          code_hash: codeHash,
          expires_at: expiresAt,
        })
        .select("id, expires_at")
        .single();

      if (error || !invitation) {
        return json({ error: "Could not create a pairing invitation" }, 500);
      }

      return json({
        pairing_code: rawCode,
        expires_at: invitation.expires_at,
        expires_in_seconds: 600,
        message: "Share this code only with the device owner. It can be used once.",
      });
    }

    if (body.action === "status") {
      const deviceId = typeof body.device_id === "string" ? body.device_id : "";
      const batteryPercent = body.battery_percent;
      const batteryCharging = body.battery_charging;
      const locationPermission = body.location_permission;
      const locationServicesEnabled = body.location_services_enabled;
      const connectivityState = body.connectivity_state;

      if (!/^[0-9a-f-]{36}$/i.test(deviceId)) {
        return json({ error: "A valid device_id is required" }, 400);
      }
      if (batteryPercent !== null && (typeof batteryPercent !== "number" || !Number.isInteger(batteryPercent) || batteryPercent < 0 || batteryPercent > 100)) {
        return json({ error: "battery_percent must be null or an integer from 0 to 100" }, 400);
      }
      if (batteryCharging !== null && typeof batteryCharging !== "boolean") {
        return json({ error: "battery_charging must be null or a boolean" }, 400);
      }
      if (typeof locationPermission !== "string" || !["unknown", "granted", "denied", "limited"].includes(locationPermission)) {
        return json({ error: "Invalid location_permission value" }, 400);
      }
      if (typeof locationServicesEnabled !== "boolean") {
        return json({ error: "location_services_enabled must be a boolean" }, 400);
      }
      if (typeof connectivityState !== "string" || !["unknown", "online", "offline"].includes(connectivityState)) {
        return json({ error: "Invalid connectivity_state value" }, 400);
      }

      const { data: device, error: deviceError } = await ctx.supabase
        .from("devices")
         .select("id, family_id")
        .eq("id", deviceId)
        .eq("device_user_id", userId)
        .is("revoked_at", null)
        .maybeSingle();

      if (deviceError || !device) {
        return json({ error: "This device does not belong to the signed-in owner" }, 403);
      }

      const { data: consent, error: consentError } = await ctx.supabase
        .from("device_consents")
        .select("categories")
        .eq("device_id", deviceId)
        .eq("user_id", userId)
        .is("revoked_at", null)
        .order("created_at", { ascending: false })
        .limit(1)
        .maybeSingle();

      if (consentError || !consent?.categories?.includes("device_status")) {
        return json({ error: "Active device-status consent is required" }, 403);
      }

      const now = new Date().toISOString();
      const { data: updatedDevice, error: updateError } = await ctx.supabaseAdmin
        .from("devices")
        .update({
          battery_percent: batteryPercent,
          battery_charging: batteryCharging,
          location_permission: locationPermission,
          location_services_enabled: locationServicesEnabled,
          connectivity_state: connectivityState,
          is_online: true,
          last_seen_at: now,
          updated_at: now,
        })
        .eq("id", deviceId)
        .eq("device_user_id", userId)
        .is("revoked_at", null)
        .select("id")
        .maybeSingle();

      if (updateError || !updatedDevice) {
        return json({ error: "Could not update device status" }, 500);
      }

      if (batteryPercent !== null) {
        const { error: historyError } = await ctx.supabaseAdmin
          .from("battery_history")
          .insert({
            family_id: device.family_id,
            device_id: deviceId,
            battery_percent: batteryPercent,
            charging: batteryCharging,
            recorded_at: now,
          });
        if (historyError) {
          return json({ error: "Device status updated, but battery history could not be saved." }, 500);
        }
      }

      return json({ status_updated: true, last_seen_at: now });
    }

    if (body.action === "revoke") {
      const deviceId = typeof body.device_id === "string" ? body.device_id : "";
      if (!/^[0-9a-f-]{36}$/i.test(deviceId)) {
        return json({ error: "A valid device_id is required" }, 400);
      }

      const { data: device, error: deviceError } = await ctx.supabase
        .from("devices")
        .select("id")
        .eq("id", deviceId)
        .eq("device_user_id", userId)
        .is("revoked_at", null)
        .maybeSingle();

      if (deviceError || !device) {
        return json({ error: "This device does not belong to the signed-in owner" }, 403);
      }

      const { error: pauseError } = await ctx.supabase.rpc("set_device_sharing_state", {
        p_device_id: deviceId,
        p_enabled: false,
      });
      if (pauseError) {
        return json({ error: "Could not safely pause location sharing. Try again." }, 503);
      }

      const { error: revokeError } = await ctx.supabase
        .from("device_consents")
        .update({ revoked_at: new Date().toISOString() })
        .eq("device_id", deviceId)
        .eq("user_id", userId)
        .is("revoked_at", null);

      if (revokeError) {
        return json({ error: "Location sharing is paused, but consent revocation could not be completed. Try again." }, 503);
      }

      const revokedAt = new Date().toISOString();
      const { error: deviceRevokeError } = await ctx.supabaseAdmin
        .from("devices")
        .update({
          revoked_at: revokedAt,
          sharing_enabled: false,
          is_online: false,
          connectivity_state: "offline",
          updated_at: revokedAt,
        })
        .eq("id", deviceId)
        .eq("device_user_id", userId)
        .is("revoked_at", null);

      if (deviceRevokeError) {
        return json({ error: "Consent is revoked and sharing is paused, but device revocation did not finish. Contact the family admin." }, 503);
      }

      return json({ consent_revoked: true, device_revoked: true, sharing_enabled: false });
    }

    if (body.action === "redeem") {
      const code = normalizeCode(body.code);
      const deviceName = typeof body.device_name === "string" ? body.device_name.trim() : "";
      const categories = Array.isArray(body.consent_categories)
        ? body.consent_categories.filter((v): v is string => typeof v === "string")
        : [];

      if (!code || deviceName.length < 1 || deviceName.length > 120) {
        return json({ error: "Valid pairing code and device name are required" }, 400);
      }
      if (body.consent_confirmed !== true) {
        return json({ error: "The device owner must explicitly confirm consent" }, 400);
      }
      if (categories.length < 1 || categories.some((v) => !ALLOWED_CATEGORIES.has(v))) {
        return json({ error: "Choose at least one valid consent category" }, 400);
      }
      const uniqueCategories = [...new Set(categories)];
      if (
        uniqueCategories.includes("safe_zones") &&
        !uniqueCategories.includes("location") &&
        !uniqueCategories.includes("location_history")
      ) {
        return json({
          error: "Safe-zone events require the device owner to also consent to periodic location snapshots or location history.",
        }, 400);
      }

      const codeHash = await sha256(code);
      const { data, error } = await ctx.supabaseAdmin.rpc("redeem_pairing_code", {
        p_code_hash: codeHash,
        p_device_user_id: userId,
        p_device_name: deviceName,
        p_categories: [...new Set(categories)],
        p_consent_version: CONSENT_VERSION,
      });

      if (error || !data || data.length !== 1) {
        return json({
          error: "Pairing failed. The code may be invalid, expired, or already used.",
        }, 400);
      }

      return json({
        paired: true,
        device_id: data[0].device_id,
        family_id: data[0].family_id,
        consent_version: CONSENT_VERSION,
        consent_categories: [...new Set(categories)],
      });
    }

    return json({ error: "Unsupported action. Use create or redeem." }, 400);
  }),
};
