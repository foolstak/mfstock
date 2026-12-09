import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";

/** A client with full access. Only ever used inside these functions. */
export function adminClient(): SupabaseClient {
  return createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
    { auth: { persistSession: false, autoRefreshToken: false } },
  );
}

export interface Profile {
  id: string;
  name: string;
  email: string;
  sections: string[];
  role: "STAFF" | "MANAGER" | "ADMIN";
  active: boolean;
}

/** The logged-in person who called the function, or null. */
export async function caller(req: Request, admin: SupabaseClient): Promise<Profile | null> {
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return null;
  const { data, error } = await admin.auth.getUser(token);
  if (error || !data.user) return null;
  const { data: profile } = await admin.from("profiles").select("*").eq("id", data.user.id).maybeSingle();
  return profile && profile.active ? (profile as Profile) : null;
}

/**
 * Always answers 200 with {ok, ...}: the app reads `error` from the body, which is simpler and
 * more reliable than decoding HTTP error statuses.
 */
export function reply(body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), { headers: { "Content-Type": "application/json" } });
}

export class UserError extends Error {}
