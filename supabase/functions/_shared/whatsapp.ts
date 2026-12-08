import { splitMessage } from "./report.ts";

/**
 * Sends text to a WhatsApp group through a WhatsApp gateway.
 *
 * Meta's own WhatsApp Business API cannot post into an ordinary WhatsApp group, so this uses a
 * gateway that links a phone number the way WhatsApp Web does:
 *   - "whapi":    https://whapi.cloud      (group IDs look like 120363...@g.us)
 *   - "greenapi": https://green-api.com    (needs WHATSAPP_INSTANCE_ID too)
 */
export interface WhatsAppConfig {
  provider: string;
  token: string;
  instanceId: string;
  apiBase: string;
  chatId: string;
}

export async function sendWhatsApp(cfg: WhatsAppConfig, text: string): Promise<void> {
  if (!cfg.token) throw new Error("WHATSAPP_API_TOKEN secret is not set.");
  if (!cfg.chatId) throw new Error("No WhatsApp group ID in the admin settings.");
  for (const part of splitMessage(text)) {
    await sendOne(cfg, part);
  }
}

async function sendOne(cfg: WhatsAppConfig, text: string): Promise<void> {
  let url: string;
  let headers: Record<string, string> = { "Content-Type": "application/json" };
  let body: unknown;

  switch (cfg.provider) {
    case "whapi":
      url = `${cfg.apiBase || "https://gate.whapi.cloud"}/messages/text`;
      headers.Authorization = `Bearer ${cfg.token}`;
      body = { to: cfg.chatId, body: text };
      break;
    case "greenapi":
      if (!cfg.instanceId) throw new Error("WHATSAPP_INSTANCE_ID is not set for Green API.");
      url = `${cfg.apiBase || "https://api.green-api.com"}/waInstance${cfg.instanceId}/sendMessage/${cfg.token}`;
      body = { chatId: cfg.chatId, message: text };
      break;
    default:
      throw new Error(`Unknown WHATSAPP_PROVIDER "${cfg.provider}". Use "whapi" or "greenapi".`);
  }

  const res = await fetch(url, { method: "POST", headers, body: JSON.stringify(body) });
  if (!res.ok) {
    const detail = (await res.text()).slice(0, 300);
    throw new Error(`WhatsApp gateway answered ${res.status}: ${detail}`);
  }
}
