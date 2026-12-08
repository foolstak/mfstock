// Builds the stock report and sends it to the WhatsApp group.
//
// Called two ways:
//  - by pg_cron every 15 minutes with the x-cron-secret header (see supabase/schedule.sql).
//    It sends once a day, from 22:30 in REPORT_TIMEZONE, and retries until midnight on failure.
//  - by a manager or admin from the app ("Send report now"), which always sends.
import { buildReport, dayIn } from "../_shared/report.ts";
import type { ItemDoc, StockDoc } from "../_shared/report.ts";
import { sendWhatsApp } from "../_shared/whatsapp.ts";
import { adminClient, caller, reply, UserError } from "../_shared/supabase.ts";

const SEND_AT = "22:30";
const admin = adminClient();
const env = (name: string, fallback = "") => Deno.env.get(name) ?? fallback;

function timeIn(date: Date, timeZone: string): string {
  return new Intl.DateTimeFormat("en-GB", { timeZone, hour: "2-digit", minute: "2-digit", hourCycle: "h23" })
    .format(date);
}

async function buildTodaysReport(today: string, tz: string) {
  const [items, stock, settings] = await Promise.all([
    admin.from("items").select("*"),
    admin.from("stock").select("*"),
    admin.from("settings").select("*").eq("id", 1).single(),
  ]);
  for (const r of [items, stock, settings]) if (r.error) throw new Error(r.error.message);

  const itemDocs: ItemDoc[] = items.data!.map((i) => ({
    id: i.id, name: i.name, area: i.area, category: i.category, source: i.source,
    unit: i.unit, minQty: Number(i.min_qty), active: i.active,
  }));
  const stockDocs = new Map<string, StockDoc>();
  for (const s of stock.data!) {
    stockDocs.set(s.item_id, {
      batches: (s.batches ?? []).map((b: { qty: number; use_by?: string | null; source: string }) => ({
        qty: Number(b.qty), useBy: b.use_by ?? null, source: b.source,
      })),
      updatedByName: s.updated_by_name ?? undefined,
      updatedDay: s.version > 0 ? dayIn(new Date(s.updated_at), tz) : null,
    });
  }
  return { text: buildReport(settings.data!.restaurant_name ?? "", itemDocs, stockDocs, today), settings: settings.data! };
}

Deno.serve(async (req) => {
  try {
    const tz = env("REPORT_TIMEZONE", "Asia/Kolkata");
    const now = new Date();
    const today = dayIn(now, tz);
    const cronSecret = env("CRON_SECRET");
    const fromCron = cronSecret !== "" && req.headers.get("x-cron-secret") === cronSecret;

    let trigger: string;
    if (fromCron) {
      if (timeIn(now, tz) < SEND_AT) return reply({ ok: true, skipped: "not time yet" });
      const { data: done } = await admin.from("reports").select("status").eq("day", today).maybeSingle();
      if (done && done.status !== "failed") return reply({ ok: true, skipped: "already done today" });
      trigger = "schedule";
    } else {
      const me = await caller(req, admin);
      if (!me || (me.role !== "MANAGER" && me.role !== "ADMIN")) throw new UserError("You are not allowed to do that.");
      trigger = `manual by ${me.name}`;
    }

    const { text, settings } = await buildTodaysReport(today, tz);
    const save = (status: string, error: string | null = null) =>
      admin.from("reports").upsert({ day: today, text, status, error, trigger, at: new Date().toISOString() });

    if (fromCron && settings.whatsapp_enabled !== true) {
      await save("skipped (turned off in settings)");
      return reply({ ok: true, skipped: "turned off", text });
    }
    try {
      await sendWhatsApp({
        provider: env("WHATSAPP_PROVIDER", "whapi"),
        token: env("WHATSAPP_API_TOKEN"),
        instanceId: env("WHATSAPP_INSTANCE_ID"),
        apiBase: env("WHATSAPP_API_BASE"),
        chatId: settings.whatsapp_group_id ?? "",
      }, text);
    } catch (e) {
      const message = e instanceof Error ? e.message : String(e);
      if (fromCron) await save("failed", message);
      throw new UserError(message);
    }
    // Only the nightly send is recorded, so a daytime test doesn't stand in for tonight's report.
    if (fromCron) await save("sent");
    return reply({ ok: true, text });
  } catch (e) {
    if (!(e instanceof UserError)) console.error(e);
    return reply({ ok: false, error: e instanceof Error ? e.message : String(e) });
  }
});
