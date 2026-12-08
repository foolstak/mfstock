import { test } from "node:test";
import assert from "node:assert/strict";
import { buildReport, splitMessage } from "../functions/_shared/report.ts";
import type { ItemDoc, StockDoc } from "../functions/_shared/report.ts";

const items: ItemDoc[] = [
  { id: "a", name: "Dosa batter", area: "KITCHEN", category: "PREMADE", source: "ONSITE", unit: "tub", minQty: 4 },
  { id: "b", name: "Rice", area: "KITCHEN", category: "RAW", source: "FRANCHISOR", unit: "kg", minQty: 10 },
  { id: "c", name: "Hand wash", area: "TOILETS", source: "FRANCHISOR", unit: "bottle" },
  { id: "d", name: "Old item", area: "FOH", source: "ONSITE", unit: "pcs", active: false },
];
const stock = new Map<string, StockDoc>([
  ["a", { updatedByName: "Priya", updatedDay: "2026-12-08", batches: [
    { qty: 2, useBy: "2026-12-07", source: "ONSITE" },
    { qty: 1, useBy: "2026-12-09", source: "ONSITE" },
  ] }],
  ["b", { updatedByName: "Arun", updatedDay: "2026-12-08", batches: [
    { qty: 12, useBy: "2027-01-10", source: "FRANCHISOR" },
    { qty: 3, useBy: null, source: "ONSITE" },
  ] }],
]);

test("report flags low and expiring stock and lists every section", () => {
  const text = buildReport("Test Restaurant", items, stock, "2026-12-08");
  assert.match(text, /\*Stock report – Tue 8 Dec 2026\*/);
  // 2 tubs expired, only 1 usable -> below min 4
  assert.match(text, /Running low \(1\)\*\n• Dosa batter: 1 tub \(min 4\)/);
  assert.match(text, /• Dosa batter: 2 tub – expired 7 Dec/);
  assert.match(text, /• Dosa batter: 1 tub – use tomorrow/);
  assert.match(text, /\*KITCHEN – Raw ingredients\*\n• Rice: 15 kg \(12 till 10 Jan; 3 till –, Onsite\)/);
  assert.match(text, /\*TOILETS\*\n• Hand wash: not counted yet ❔/);
  assert.doesNotMatch(text, /Old item/);
  assert.match(text, /Counted today by: (Priya \(1\), Arun \(1\)|Arun \(1\), Priya \(1\))/);
  assert.match(text, /Not counted today: 1 item/);
});

test("long reports are split on line breaks", () => {
  const text = Array.from({ length: 300 }, (_, i) => `• line ${i} ${"x".repeat(30)}`).join("\n");
  const parts = splitMessage(text, 3500);
  assert.ok(parts.length > 1);
  assert.ok(parts.every((p) => p.length <= 3500));
  assert.equal(parts.join("\n"), text);
});
