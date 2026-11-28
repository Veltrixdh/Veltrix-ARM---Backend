import { config } from "../../config/config.js";

export type Mail = { to: string; subject: string; text: string; html?: string };
export type Mailer = { send: (mail: Mail) => Promise<void> };

/** En desarrollo los correos se muestran en la consola. */
export const consoleMailer: Mailer = {
  async send(mail) { console.log(`[veltrix-mail] Para: ${mail.to}\n  Asunto: ${mail.subject}\n  ${mail.text.replace(/\n/g, "\n  ")}`); }
};

/** Envía con Resend (https://resend.com) cuando RESEND_API_KEY está configurada. */
export function resendMailer(apiKey: string, from: string): Mailer {
  return {
    async send(mail) {
      const response = await fetch("https://api.resend.com/emails", {
        method: "POST",
        headers: { authorization: `Bearer ${apiKey}`, "content-type": "application/json" },
        body: JSON.stringify({ from, to: [mail.to], subject: mail.subject, text: mail.text, html: mail.html })
      });
      if (!response.ok) throw new Error(`Resend respondió ${response.status}`);
    }
  };
}

/** Bandeja en memoria para pruebas. */
export function memoryMailer(): Mailer & { outbox: Mail[] } {
  const outbox: Mail[] = [];
  return { outbox, async send(mail) { outbox.push(mail); } };
}

export function createMailer(): Mailer {
  if (config.RESEND_API_KEY) return resendMailer(config.RESEND_API_KEY, config.MAIL_FROM);
  if (config.isProduction) console.warn("[veltrix-api] RESEND_API_KEY no está configurada: los correos solo se mostrarán en la consola");
  return consoleMailer;
}

const escapeHtml = (value: string) => value.replace(/[&<>"']/g, (char) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[char]!);

export function actionMail(to: string, subject: string, intro: string, actionLabel: string, url: string, footer: string): Mail {
  return {
    to,
    subject,
    text: `${intro}\n\n${actionLabel}: ${url}\n\n${footer}`,
    html: `<div style="font-family:system-ui,sans-serif;max-width:520px;margin:auto;padding:24px;color:#151b34">
<h2 style="margin:0 0 12px">Veltrix Suite</h2><p>${escapeHtml(intro)}</p>
<p style="margin:24px 0"><a href="${escapeHtml(url)}" style="background:#5940c9;color:#fff;padding:12px 20px;border-radius:10px;text-decoration:none;font-weight:600">${escapeHtml(actionLabel)}</a></p>
<p style="color:#53607a;font-size:13px">${escapeHtml(footer)}</p></div>`
  };
}
