/** Builds the nightly stock report text sent to WhatsApp. Pure functions, easy to test. */

export interface ItemDoc {
  id: string;
  name: string;
  area: string;
  category?: string | null;
  source: string;
  unit: string;
  minQty?: number;
  active?: boolean;
}

export interface BatchDoc {
  qty: number;
  useBy?: string | null; // yyyy-mm-dd
  source: string;
}

export interface StockDoc {
  batches?: BatchDoc[];
  updatedByName?: string;
  /** The update's day in the restaurant's time zone, yyyy-mm-dd. */
  updatedDay?: string | null;
}

const AREAS: [string, string][] = [
  ["KITCHEN", "Kitchen"],
  ["STALL", "Stall"],
  ["FOH", "FOH"],
  ["TOILETS", "Toilets"],
];
const CATEGORIES: [string | null, string][] = [
  ["RAW", "Raw ingredients"],
  ["PREMADE", "Premade"],
];
const SOURCE_SHORT: Record<string, string> = { FRANCHISOR: "Franchisor", ONSITE: "Onsite" };

export function num(n: number): string {
  return String(Math.round(n * 100) / 100);
}

/** "2026-12-09" -> "9 Dec" */
export function shortDate(iso: string): string {
  const [y, m, d] = iso.split("-").map(Number);
  const month = new Date(Date.UTC(y, m - 1, d)).toLocaleString("en-GB", { month: "short", timeZone: "UTC" });
  return `${d} ${month}`;
}

export function addDays(iso: string, days: number): string {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10);
}

/** The calendar day (yyyy-mm-dd) of [date] in [timeZone]. */
export function dayIn(date: Date, timeZone: string): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" })
    .format(date);
}

function usable(batches: BatchDoc[], today: string): number {
  return batches.filter((b) => !b.useBy || b.useBy >= today).reduce((s, b) => s + b.qty, 0);
}

export function buildReport(
  restaurant: string,
  items: ItemDoc[],
  stock: Map<string, StockDoc>,
  today: string,
): string {
  const active = items.filter((i) => i.active !== false)
    .sort((a, b) => a.name.localeCompare(b.name));
  const tomorrow = addDays(today, 1);
  const lines: string[] = [];
  const [y, m, d] = today.split("-").map(Number);
  const weekday = new Date(Date.UTC(y, m - 1, d)).toLocaleString("en-GB", { weekday: "short", timeZone: "UTC" });

  lines.push(`*Stock report – ${weekday} ${shortDate(today)} ${y}*`);
  if (restaurant) lines.push(restaurant);

  // ---- Attention first ----
  const low = active.filter((i) => (i.minQty ?? 0) > 0 && usable(stock.get(i.id)?.batches ?? [], today) < (i.minQty ?? 0));
  if (low.length) {
    lines.push("", `⚠️ *Running low (${low.length})*`);
    for (const i of low) {
      lines.push(`• ${i.name}: ${num(usable(stock.get(i.id)?.batches ?? [], today))} ${i.unit} (min ${num(i.minQty ?? 0)})`);
    }
  }
  const expiring = active.flatMap((i) =>
    (stock.get(i.id)?.batches ?? [])
      .filter((b) => b.qty > 0 && b.useBy && b.useBy <= tomorrow)
      .map((b) => ({ i, b })),
  );
  if (expiring.length) {
    lines.push("", `⏰ *Expired or use by tomorrow (${expiring.length})*`);
    for (const { i, b } of expiring) {
      const when = b.useBy! < today ? `expired ${shortDate(b.useBy!)}` : b.useBy === today ? "use today" : "use tomorrow";
      lines.push(`• ${i.name}: ${num(b.qty)} ${i.unit} – ${when}`);
    }
  }

  // ---- Full stock by section ----
  for (const [area, areaLabel] of AREAS) {
    const inArea = active.filter((i) => i.area === area);
    if (!inArea.length) continue;
    const hasCats = inArea.some((i) => i.category);
    const groups: [string | null, string][] = hasCats ? CATEGORIES : [[null, ""]];
    for (const [cat, catLabel] of groups) {
      const list = hasCats ? inArea.filter((i) => (i.category ?? "RAW") === cat) : inArea;
      if (!list.length) continue;
      lines.push("", `*${areaLabel.toUpperCase()}${catLabel ? " – " + catLabel : ""}*`);
      for (const i of list) lines.push(itemLine(i, stock.get(i.id), today));
    }
  }

  // ---- Who counted ----
  const counted = new Map<string, number>();
  let notCounted = 0;
  for (const i of active) {
    const s = stock.get(i.id);
    if (s?.updatedDay === today) counted.set(s.updatedByName ?? "?", (counted.get(s.updatedByName ?? "?") ?? 0) + 1);
    else notCounted++;
  }
  lines.push("");
  if (counted.size) {
    lines.push(`_Counted today by: ${[...counted].sort((a, b) => b[1] - a[1]).map(([n, c]) => `${n} (${c})`).join(", ")}_`);
  }
  if (notCounted) lines.push(`_Not counted today: ${notCounted} item${notCounted === 1 ? "" : "s"} (marked ❔)_`);
  if (!active.length) lines.push("_No items have been set up yet._");
  return lines.join("\n");
}

function itemLine(i: ItemDoc, s: StockDoc | undefined, today: string): string {
  const flag = s?.updatedDay === today ? "" : " ❔";
  if (!s) return `• ${i.name}: not counted yet${flag}`;
  const batches = (s.batches ?? []).filter((b) => b.qty > 0)
    .sort((a, b) => (a.useBy ?? "9999").localeCompare(b.useBy ?? "9999"));
  const total = batches.reduce((sum, b) => sum + b.qty, 0);
  const low = (i.minQty ?? 0) > 0 && usable(batches, today) < (i.minQty ?? 0) ? " ⚠️" : "";
  let detail = "";
  if (batches.length > 1 || batches.some((b) => b.useBy)) {
    detail = " (" + batches.map((b) => {
      const src = b.source !== i.source ? `, ${SOURCE_SHORT[b.source] ?? b.source}` : "";
      return `${num(b.qty)} till ${b.useBy ? shortDate(b.useBy) : "–"}${src}`;
    }).join("; ") + ")";
  }
  return `• ${i.name}: ${num(total)} ${i.unit}${detail}${low}${flag}`;
}

/** WhatsApp caps a text message at about 4,000 characters; split on line breaks. */
export function splitMessage(text: string, max = 3500): string[] {
  const parts: string[] = [];
  let current = "";
  for (const line of text.split("\n")) {
    if (current && current.length + line.length + 1 > max) {
      parts.push(current);
      current = "";
    }
    current = current ? `${current}\n${line}` : line;
  }
  if (current) parts.push(current);
  return parts;
}
