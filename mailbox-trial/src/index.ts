/**
 * A trial of what Muse can do with a mailbox, to be deleted afterwards. It keeps only when it was
 * called and how much came, never what: everything sent to it should be made up all the same.
 */
import { DurableObject } from "cloudflare:workers";
import { createMcpHandler, McpServer } from "@modelcontextprotocol/server";
import * as z from "zod/v4";

const MIN_KEY_LENGTH = 32;
const MAX_FILE_BYTES = 14 * 1024 * 1024;
const MAX_CALL_BYTES = 20 * 1024 * 1024;
const MAX_NOTES = 200;

type Note = { at: string; what: string; count: number; bytes: number };

/**
 * What came and when, without what it said. It answers the calls itself, as the real mailbox does:
 * Cloudflare gives it more time than the Worker in front of it.
 */
export class TrialNotes extends DurableObject<Env> {
  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    ctx.storage.sql.exec(
      "CREATE TABLE IF NOT EXISTS note (id INTEGER PRIMARY KEY, at TEXT, what TEXT, count INTEGER, bytes INTEGER)",
    );
  }

  add(what: string, count: number, bytes: number): void {
    const sql = this.ctx.storage.sql;
    const at = new Date().toISOString();
    sql.exec("INSERT INTO note (at, what, count, bytes) VALUES (?, ?, ?, ?)", at, what, count, bytes);
    sql.exec("DELETE FROM note WHERE id <= (SELECT MAX(id) FROM note) - ?", MAX_NOTES);
  }

  override async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    // Tells afterwards whether Muse looked for a sign-in page instead of using the key.
    if (url.pathname.startsWith("/.well-known/oauth")) {
      this.add("looked for OAuth", 1, 0);
      return answer(404, { error: "This server uses a key, not OAuth." });
    }
    if (url.pathname !== "/mcp" && url.pathname !== "/files") {
      return answer(404, { error: "Not found" });
    }
    if ((this.env.TRIAL_KEY ?? "").length < MIN_KEY_LENGTH) {
      return answer(503, { error: `Set the TRIAL_KEY secret, of at least ${MIN_KEY_LENGTH} characters.` });
    }
    if (!(await hasKey(request, this.env.TRIAL_KEY))) {
      return answer(401, { error: "Wrong or missing key" }, { "WWW-Authenticate": "Bearer" });
    }
    if (url.pathname === "/files") {
      if (request.method !== "POST") return answer(405, { error: "Use POST" }, { Allow: "POST" });
      const file = await readAtMost(request, MAX_FILE_BYTES);
      if (file === null) return answer(413, { error: "More than 14 MB" });
      if (file.length === 0) return answer(400, { error: "Empty" });
      this.add("POST /files", 1, file.length);
      return answer(200, await describeFile(file));
    }
    if (request.method !== "POST") return createMcpHandler(() => trialServer(this, url.origin)).fetch(request);
    const body = await readAtMost(request, MAX_CALL_BYTES);
    if (body === null) return answer(413, { error: "More than 20 MB" });
    const read = new Request(request.url, { method: "POST", headers: request.headers, body });
    return createMcpHandler(() => trialServer(this, url.origin)).fetch(read);
  }

  all(): Note[] {
    return this.ctx.storage.sql
      .exec<Note>("SELECT at, what, count, bytes FROM note ORDER BY id")
      .toArray();
  }
}

async function hasKey(request: Request, key: string): Promise<boolean> {
  const given = request.headers.get("Authorization")?.replace(/^Bearer /i, "") ?? "";
  const hash = (text: string) => crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  const [mine, theirs] = await Promise.all([hash(key), hash(given)]);
  return crypto.subtle.timingSafeEqual(mine, theirs);
}

/** The body, or null once it's more than [limit], whatever its headers say. */
async function readAtMost(request: Request, limit: number): Promise<Uint8Array<ArrayBuffer> | null> {
  const parts: Uint8Array[] = [];
  let size = 0;
  for await (const part of request.body ?? []) {
    size += part.length;
    if (size > limit) return null;
    parts.push(part);
  }
  const all = new Uint8Array(size);
  let at = 0;
  for (const part of parts) {
    all.set(part, at);
    at += part.length;
  }
  return all;
}

function kindOf(file: Uint8Array): string {
  const starts = (...bytes: number[]) => bytes.every((byte, at) => file[at] === byte);
  if (starts(0x25, 0x50, 0x44, 0x46)) return "PDF";
  if (starts(0x50, 0x4b, 0x03, 0x04)) return "Excel or another zip";
  if (starts(0xff, 0xd8, 0xff)) return "JPG";
  if (starts(0x89, 0x50, 0x4e, 0x47)) return "PNG";
  return "text or unknown";
}

/** Whoever sent it can compare the hash with the file's, to know that it came whole. */
async function describeFile(file: Uint8Array<ArrayBuffer>) {
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", file));
  const sha256 = Array.from(hash, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return { arrived: true, bytes: file.length, kind: kindOf(file), sha256 };
}

const say = (value: unknown) => ({
  content: [{ type: "text" as const, text: JSON.stringify(value, null, 2) }],
});

function trialServer(notes: TrialNotes, origin: string): McpServer {
  const server = new McpServer({ name: "my-maser-trial", version: "1.0.0" });

  server.registerTool(
    "list_requests",
    {
      description: "What the My Maser app is asking for. In this trial it's always the same made-up request.",
      inputSchema: z.object({}),
      annotations: { readOnlyHint: true },
    },
    async () => {
      notes.add("list_requests", 1, 0);
      return say([{ id: "trial-1", types: ["payslip"], from: "2026-09", to: "2026-11", name: "Example Ltd" }]);
    },
  );

  server.registerTool(
    "submit_documents",
    {
      description:
        "Send any number of made-up documents in one call, to see how many fit. " +
        "Only for this trial: never send real financial data. Answers with how many arrived.",
      inputSchema: z.object({
        documents: z.array(z.looseObject({ type: z.string() })).min(1),
      }),
    },
    async ({ documents }) => {
      const bytes = new TextEncoder().encode(JSON.stringify(documents)).length;
      const types: Record<string, number> = {};
      for (const { type } of documents) types[type] = (types[type] ?? 0) + 1;
      notes.add("submit_documents", documents.length, bytes);
      return say({ arrived: documents.length, bytes, types });
    },
  );

  server.registerTool(
    "submit_file",
    {
      description:
        "Send one small made-up file as base64. For a bigger one, send its bytes from your own code: " +
        `POST ${origin}/files with the same Authorization header. Both answer with its size and SHA-256.`,
      inputSchema: z.object({ base64: z.base64() }),
    },
    async ({ base64 }) => {
      const file = Uint8Array.from(atob(base64), (char) => char.charCodeAt(0));
      notes.add("submit_file", 1, file.length);
      return say(await describeFile(file));
    },
  );

  server.registerTool(
    "trial_results",
    {
      description: "When this trial was called and how much arrived, in UTC. It never holds what was sent.",
      inputSchema: z.object({}),
      annotations: { readOnlyHint: true },
    },
    async () => say(notes.all()),
  );

  return server;
}

const answer = (status: number, value: unknown, headers?: HeadersInit) =>
  Response.json(value, { status, headers: { "Cache-Control": "no-store", ...headers } });

export default {
  fetch: (request, env) => env.NOTES.get(env.NOTES.idFromName("trial")).fetch(request),
} satisfies ExportedHandler<Env>;
