// Adding, changing and deleting people. These need the service-role key, so they run here
// rather than in the app.
//
// Body: { action: "create" | "update" | "delete" | "bootstrap", ... }
import { adminClient, caller, reply, UserError } from "../_shared/supabase.ts";

const ROLES = ["STAFF", "MANAGER", "ADMIN"];
const SECTIONS = ["KITCHEN", "STALL", "FOH", "TOILETS"];
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function checkPassword(password: unknown): string {
  if (typeof password !== "string" || password.length < 6 || password.length > 72) {
    throw new UserError("The password must be 6 to 72 characters.");
  }
  return password;
}
function checkEmail(email: unknown): string {
  const e = typeof email === "string" ? email.trim().toLowerCase() : "";
  if (!EMAIL_RE.test(e) || e.length > 254) throw new UserError("Enter a valid e-mail address.");
  return e;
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
function checkSections(sections: unknown): string[] {
  if (sections === undefined || sections === null) return [];
  if (!Array.isArray(sections) || sections.some((s) => !SECTIONS.includes(s))) {
    throw new UserError("Unknown section.");
  }
  return [...new Set(sections as string[])];
}

const admin = adminClient();

async function emailTaken(email: string, exceptId?: string): Promise<boolean> {
  let query = admin.from("profiles").select("id").eq("email", email);
  if (exceptId) query = query.neq("id", exceptId);
  const { data } = await query.maybeSingle();
  return data !== null;
}

function authError(message: string | undefined, email: string): Error {
  if (message?.toLowerCase().includes("already")) {
    return new UserError(`${email} is already used by another login.`);
  }
  return new Error(message ?? "The login could not be saved.");
}

async function createPerson(
  name: string, email: string, password: string, role: string, sections: string[],
): Promise<string> {
  if (await emailTaken(email)) throw new UserError(`${email} is already used by another person.`);
  const { data, error } = await admin.auth.admin.createUser({
    email, password, email_confirm: true, user_metadata: { name },
  });
  if (error || !data.user) throw authError(error?.message, email);
  const { error: profileError } = await admin.from("profiles")
    .insert({ id: data.user.id, name, email, role, sections, active: true });
  if (profileError) {
    await admin.auth.admin.deleteUser(data.user.id);
    throw new Error(profileError.message);
  }
  return data.user.id;
}

/** Refuses a change that would leave nobody able to run the admin screen. */
async function keepAnAdmin(uid: string) {
  const { data } = await admin.from("profiles").select("id").eq("role", "ADMIN").eq("active", true).neq("id", uid);
  if (!data || data.length === 0) throw new UserError("There must always be at least one active admin.");
}

Deno.serve(async (req) => {
  try {
    const body = await req.json().catch(() => ({}));

    if (body.action === "bootstrap") {
      // Only once, before anyone exists.
      const name = checkName(body.name), email = checkEmail(body.email), password = checkPassword(body.password);
      const { error } = await admin.from("app_meta").insert({ key: "bootstrapped", value: email });
      if (error) throw new UserError("Setup has already been done. Ask your admin for a login.");
      try {
        await createPerson(name, email, password, "ADMIN", []);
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
        checkName(body.name), checkEmail(body.email), checkPassword(body.password),
        checkRole(body.role), checkSections(body.sections),
      );
      return reply({ ok: true, uid });
    }

    const uid = typeof body.uid === "string" ? body.uid : "";
    const { data: person } = await admin.from("profiles").select("*").eq("id", uid).maybeSingle();
    if (!person) throw new UserError("No such person.");
    const isMe = uid === me.id;

    if (body.action === "delete") {
      if (isMe) throw new UserError("You can't delete yourself.");
      if (person.role === "ADMIN") await keepAnAdmin(uid);
      // Removing the login also removes the profile. Their past counts and history stay,
      // still showing their name.
      const { error } = await admin.auth.admin.deleteUser(uid);
      if (error) throw new Error(error.message);
      return reply({ ok: true });
    }

    if (body.action === "update") {
      const profile: Record<string, unknown> = {};
      const login: Record<string, unknown> = {};

      if (body.name !== undefined) {
        profile.name = checkName(body.name);
        login.user_metadata = { name: profile.name };
      }
      if (body.email !== undefined) {
        const email = checkEmail(body.email);
        if (email !== person.email) {
          if (await emailTaken(email, uid)) throw new UserError(`${email} is already used by another person.`);
          profile.email = email;
          login.email = email;
          login.email_confirm = true;
        }
      }
      if (body.role !== undefined) {
        const role = checkRole(body.role);
        if (role !== person.role) {
          if (isMe) throw new UserError("You can't change your own role.");
          if (person.role === "ADMIN") await keepAnAdmin(uid);
          profile.role = role;
        }
      }
      if (body.sections !== undefined) profile.sections = checkSections(body.sections);
      if (body.active !== undefined && (body.active === true) !== person.active) {
        if (isMe) throw new UserError("You can't switch yourself off.");
        if (body.active !== true && person.role === "ADMIN") await keepAnAdmin(uid);
        profile.active = body.active === true;
        // A banned login can't sign in or refresh its session.
        login.ban_duration = body.active === true ? "none" : "876000h";
      }
      if (body.password !== undefined && body.password !== "") login.password = checkPassword(body.password);

      if (Object.keys(login).length) {
        const { error } = await admin.auth.admin.updateUserById(uid, login);
        if (error) throw authError(error.message, String(login.email ?? person.email));
      }
      if (Object.keys(profile).length) {
        const { error } = await admin.from("profiles").update(profile).eq("id", uid);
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
