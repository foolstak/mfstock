import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { FieldValue, getFirestore, Timestamp } from "firebase-admin/firestore";
import { setGlobalOptions } from "firebase-functions/v2";
import { CallableRequest, HttpsError, onCall } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { defineSecret, defineString } from "firebase-functions/params";
import * as logger from "firebase-functions/logger";
import { buildReport, dayIn, ItemDoc, StockDoc } from "./report";
import { sendWhatsApp } from "./whatsapp";

initializeApp();
const db = getFirestore();

/** Must match FUNCTIONS_REGION in the Android app. */
const REGION = "asia-south1";
setGlobalOptions({ region: REGION, maxInstances: 10 });

/** The restaurant's time zone: the report goes out at 22:30 here. */
const TIME_ZONE = defineString("REPORT_TIMEZONE", { default: "Asia/Kolkata" });
const WA_PROVIDER = defineString("WHATSAPP_PROVIDER", { default: "whapi" });
const WA_INSTANCE_ID = defineString("WHATSAPP_INSTANCE_ID", { default: "" });
const WA_API_BASE = defineString("WHATSAPP_API_BASE", { default: "" });
const WA_TOKEN = defineSecret("WHATSAPP_API_TOKEN");

const ROLES = ["STAFF", "MANAGER", "ADMIN"];
const USERNAME_RE = /^[a-z0-9._-]{2,30}$/;
const emailFor = (username: string) => `${username}@stock-app.local`;

// ---------------------------------------------------------------- people

async function requireRole(req: CallableRequest, roles: string[]) {
  if (!req.auth) throw new HttpsError("unauthenticated", "Please log in.");
  const me = (await db.doc(`users/${req.auth.uid}`).get()).data();
  if (!me || me.active !== true || !roles.includes(me.role)) {
    throw new HttpsError("permission-denied", "You are not allowed to do that.");
  }
  return me;
}

function checkPin(pin: unknown): string {
  if (typeof pin !== "string" || !/^\d{6,12}$/.test(pin)) {
    throw new HttpsError("invalid-argument", "The PIN must be 6 to 12 digits.");
  }
  return pin;
}

function checkUsername(username: unknown): string {
  const u = typeof username === "string" ? username.trim().toLowerCase() : "";
  if (!USERNAME_RE.test(u)) {
    throw new HttpsError("invalid-argument", "Username: 2–30 lowercase letters, numbers, dots or dashes.");
  }
  return u;
}

function checkName(name: unknown): string {
  const n = typeof name === "string" ? name.trim() : "";
  if (!n || n.length > 60) throw new HttpsError("invalid-argument", "Enter a name.");
  return n;
}

async function createPerson(name: string, username: string, pin: string, role: string) {
  try {
    const user = await getAuth().createUser({ email: emailFor(username), password: pin, displayName: name });
    await db.doc(`users/${user.uid}`).set({
      name, username, role, active: true, createdAt: FieldValue.serverTimestamp(),
    });
    return user.uid;
  } catch (e: unknown) {
    if ((e as { code?: string }).code === "auth/email-already-exists") {
      throw new HttpsError("already-exists", `The username "${username}" is already taken.`);
    }
    throw e;
  }
}

/** Admin adds a staff member, manager or another admin. */
export const createUser = onCall(async (req) => {
  await requireRole(req, ["ADMIN"]);
  const { name, username, pin, role } = req.data ?? {};
  if (!ROLES.includes(role)) throw new HttpsError("invalid-argument", "Unknown role.");
  const uid = await createPerson(checkName(name), checkUsername(username), checkPin(pin), role);
  return { uid };
});

/** Admin changes someone's role, turns their login on or off, or resets their PIN. */
export const updateUser = onCall(async (req) => {
  await requireRole(req, ["ADMIN"]);
  const { uid, role, active, pin } = req.data ?? {};
  if (typeof uid !== "string" || !uid) throw new HttpsError("invalid-argument", "Missing person.");
  if (uid === req.auth!.uid && (role !== undefined || active !== undefined)) {
    throw new HttpsError("failed-precondition", "You can't change your own role or switch yourself off.");
  }
  const ref = db.doc(`users/${uid}`);
  if (!(await ref.get()).exists) throw new HttpsError("not-found", "No such person.");

  const update: Record<string, unknown> = {};
  if (role !== undefined) {
    if (!ROLES.includes(role)) throw new HttpsError("invalid-argument", "Unknown role.");
    update.role = role;
  }
  if (active !== undefined) {
    update.active = active === true;
    await getAuth().updateUser(uid, { disabled: active !== true });
    if (active !== true) await getAuth().revokeRefreshTokens(uid);
  }
  if (pin !== undefined) await getAuth().updateUser(uid, { password: checkPin(pin) });
  if (Object.keys(update).length) await ref.update(update);
  return { ok: true };
});

/** Creates the very first admin. Refuses once it has been used. */
export const bootstrapAdmin = onCall(async (req) => {
  const { name, username, pin } = req.data ?? {};
  const n = checkName(name);
  const u = checkUsername(username);
  const p = checkPin(pin);
  const marker = db.doc("config/bootstrap");
  try {
    await marker.create({ at: FieldValue.serverTimestamp(), username: u });
  } catch {
    throw new HttpsError("already-exists", "Setup has already been done. Ask your admin for a login.");
  }
  try {
    await createPerson(n, u, p, "ADMIN");
  } catch (e) {
    await marker.delete();
    throw e;
  }
  return { ok: true };
});

// ---------------------------------------------------------------- nightly report

async function buildTodaysReport(): Promise<{ text: string; today: string; settings: FirebaseFirestore.DocumentData }> {
  const tz = TIME_ZONE.value();
  const today = dayIn(new Date(), tz);
  const [itemsSnap, stockSnap, settingsSnap] = await Promise.all([
    db.collection("items").get(),
    db.collection("stock").get(),
    db.doc("settings/app").get(),
  ]);
  const items: ItemDoc[] = itemsSnap.docs.map((d) => ({ id: d.id, ...(d.data() as Omit<ItemDoc, "id">) }));
  const stock = new Map<string, StockDoc>();
  for (const d of stockSnap.docs) {
    const data = d.data();
    const at = data.updatedAt as Timestamp | undefined;
    stock.set(d.id, {
      batches: data.batches ?? [],
      updatedByName: data.updatedByName,
      updatedDay: at ? dayIn(at.toDate(), tz) : null,
    });
  }
  const settings = settingsSnap.data() ?? {};
  return { text: buildReport(settings.restaurantName ?? "", items, stock, today), today, settings };
}

async function sendAndRecord(trigger: string, requireEnabled: boolean): Promise<string> {
  const { text, today, settings } = await buildTodaysReport();
  const record = db.collection("reports").doc(today);
  if (requireEnabled && settings.whatsappEnabled !== true) {
    await record.set({ text, trigger, status: "skipped (turned off in settings)", at: FieldValue.serverTimestamp() });
    logger.info("Nightly WhatsApp report is turned off; report saved only.");
    return text;
  }
  try {
    await sendWhatsApp({
      provider: WA_PROVIDER.value(),
      token: WA_TOKEN.value(),
      instanceId: WA_INSTANCE_ID.value(),
      apiBase: WA_API_BASE.value(),
      chatId: settings.whatsappGroupId ?? "",
    }, text);
    await record.set({ text, trigger, status: "sent", at: FieldValue.serverTimestamp() });
  } catch (e) {
    const message = e instanceof Error ? e.message : String(e);
    await record.set({ text, trigger, status: "failed", error: message, at: FieldValue.serverTimestamp() });
    throw e;
  }
  return text;
}

/** Every night at 22:30 in the restaurant's time zone. */
export const nightlyStockReport = onSchedule(
  { schedule: "30 22 * * *", timeZone: TIME_ZONE, secrets: [WA_TOKEN], retryCount: 2 },
  async () => {
    await sendAndRecord("schedule", true);
  },
);

/** "Send report now" button for managers and the admin. */
export const sendReportNow = onCall({ secrets: [WA_TOKEN] }, async (req) => {
  const me = await requireRole(req, ["MANAGER", "ADMIN"]);
  try {
    const text = await sendAndRecord(`manual by ${me.name}`, false);
    return { text };
  } catch (e) {
    logger.error("Sending report failed", e);
    throw new HttpsError("internal", e instanceof Error ? e.message : "Sending failed.");
  }
});
