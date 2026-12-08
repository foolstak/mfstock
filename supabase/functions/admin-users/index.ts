// Adding people, changing roles, switching logins off and resetting PINs. These need the
// service-role key, so they run here rather than in the app.
//
// Body: { action: "create" | "update" | "bootstrap", ... }
import { adminClient, caller, reply, UserError } from "../_shared/supabase.ts";

const ROLES = ["STAFF", "MANAGER", "ADMIN"];
const USERNAME_RE = /^[a-z0-9._-]{2,30}$/;
const emailFor = (username: string) => `${username}@stock-app.local`;

function checkPin(pin: unknown): string {
  if (typeof pin !== "string" || !/^\d{6,12}$/.test(pin)) throw new UserError("The PIN must be 6 to 12 digits.");
  return pin;
}
function checkUsername(username: unknown): string {
  const u = typeof username === "string" ? username.trim().toLowerCase() : "";
  if (!USERNAME_RE.test(u)) throw new UserError("Username: 2–30 lowercase letters, numbers, dots or dashes.");
  return u;
}
function checkName(name: unknown): string {
  const n = typeof name === "string" ? name.trim() : "";
  if (!n || n.length > 60) throw new UserError("Enter a name.");
  return n;
}
function checkRole(role: unknown): string {
  if (typeof role !== "string" || !ROLES.includes(role)) throw new UserError("Unknown role.");
  return role;
}

const admin = adminClient();

async function createPerson(name: string, username: string, pin: string, role: string): Promise<string> {
  const { data: taken } = await admin.from("profiles").select("id").eq("username", username).maybeSingle();
  if (taken) throw new UserError(`The username "${username}" is already taken.`);
  const { data, error } = await admin.auth.admin.createUser({
    email: emailFor(username),
    password: pin,
    email_confirm: true,
    user_metadata: { name },
  });
  if (error || !data.user) {
    if (error?.message?.toLowerCase().includes("already")) {
      throw new UserError(`The username "${username}" is already taken.`);
    }
    throw new Error(error?.message ?? "Could not create the login.");
  }
  const { error: profileError } = await admin.from("profiles")
    .insert({ id: data.user.id, name, username, role, active: true });
  if (profileError) {
    await admin.auth.admin.deleteUser(data.user.id);
    throw new Error(profileError.message);
  }
  return data.user.id;
}

Deno.serve(async (req) => {
  try {
    const body = await req.json().catch(() => ({}));

    if (body.action === "bootstrap") {
      // Only once, before anyone exists.
      const name = checkName(body.name), username = checkUsername(body.username), pin = checkPin(body.pin);
      const { error } = await admin.from("app_meta").insert({ key: "bootstrapped", value: username });
      if (error) throw new UserError("Setup has already been done. Ask your admin for a login.");
      try {
        await createPerson(name, username, pin, "ADMIN");
      } catch (e) {
        await admin.from("app_meta").delete().eq("key", "bootstrapped");
        throw e;
      }
      return reply({ ok: true });
    }

    const me = await caller(req, admin);
    if (!me || me.role !== "ADMIN") throw new UserError("You are not allowed to do that.");

    if (body.action === "create") {
      const uid = await createPerson(
        checkName(body.name), checkUsername(body.username), checkPin(body.pin), checkRole(body.role),
      );
      return reply({ ok: true, uid });
    }

    if (body.action === "update") {
      const uid = typeof body.uid === "string" ? body.uid : "";
      const { data: person } = await admin.from("profiles").select("id").eq("id", uid).maybeSingle();
      if (!person) throw new UserError("No such person.");
      if (uid === me.id && (body.role !== undefined || body.active !== undefined)) {
        throw new UserError("You can't change your own role or switch yourself off.");
      }
      const update: Record<string, unknown> = {};
      if (body.role !== undefined) update.role = checkRole(body.role);
      if (body.active !== undefined) {
        update.active = body.active === true;
        // A banned login can't sign in or refresh its session.
        const { error } = await admin.auth.admin.updateUserById(uid, {
          ban_duration: body.active === true ? "none" : "876000h",
        });
        if (error) throw new Error(error.message);
      }
      if (body.pin !== undefined) {
        const { error } = await admin.auth.admin.updateUserById(uid, { password: checkPin(body.pin) });
        if (error) throw new Error(error.message);
      }
      if (Object.keys(update).length) {
        const { error } = await admin.from("profiles").update(update).eq("id", uid);
        if (error) throw new Error(error.message);
      }
      return reply({ ok: true });
    }

    throw new UserError("Unknown action.");
  } catch (e) {
    if (!(e instanceof UserError)) console.error(e);
    return reply({ ok: false, error: e instanceof Error ? e.message : String(e) });
  }
});
