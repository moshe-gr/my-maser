/**
 * The mailbox between Muse and the My Maser app. All it does is in [Mailbox]: a Durable Object is
 * given more time to check and encrypt than a Worker on Cloudflare's free plan.
 */
import { answer } from "./http";

export { Mailbox } from "./mailbox";

const isLocal = (host: string) => host === "localhost" || host === "127.0.0.1";

export default {
  async fetch(request, env): Promise<Response> {
    const { protocol, hostname, pathname } = new URL(request.url);
    if (protocol !== "https:" && !isLocal(hostname)) return answer(403, { error: "https-only" });
    const isKnown = pathname === "/mcp" || pathname === "/files" || pathname.startsWith("/app/");
    if (!isKnown) return answer(404, { error: "not-found" });
    try {
      return await env.MAILBOX.get(env.MAILBOX.idFromName("mailbox")).fetch(request);
    } catch {
      // Overloaded or started anew. Cloudflare's own page wouldn't tell the app that this passes.
      return answer(503, { error: "failed" });
    }
  },
} satisfies ExportedHandler<Env>;
