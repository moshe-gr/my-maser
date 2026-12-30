import { DurableObject } from "cloudflare:workers";
import { TYPES } from "./check";
import { answer, answerBytes, readAtMost, Refusal } from "./http";
import { answerMuse } from "./muse";
import { type Envelope, type Kind, PUBLIC_KEY_BYTES, readPublicKey, seal } from "./seal";

const DAY_MS = 24 * 60 * 60 * 1000;
const MAX_FILE_BYTES = 14 * 1024 * 1024;
const MAX_APP_BYTES = 10 * 1024;
const MAX_FILE_NAME = 200;

/** A row holds 8 MB at most, and a sealed file can be more. */
const PIECE_BYTES = 1024 * 1024;

/** So that a stolen key can't fill the mailbox, or the phone. */
export const LIMITS = {
  items: 200,
  bytes: 100 * 1024 * 1024,
  itemsADay: 300,
  itemDays: 14,
  requests: 20,
  requestDays: 30,
};

/** How a request ended, in Muse's words. There's no room for any text. */
export const OUTCOMES = ["done", "only-some", "not-found", "no-access"] as const;
export type Outcome = (typeof OUTCOMES)[number];

export type DataRequest = {
  id: string;
  /** Some of the format's types. */
  types: string[];
  from?: string;
  to?: string;
  /** The bank, employer or organisation. */
  name?: string;
  /** Wants the original file instead of its data. */
  isForFile: boolean;
};
export type OpenRequest = DataRequest & { at: number; received: number; outcome: Outcome | null };

type Item = { id: string; batchId: string; at: number; kind: Kind; bytes: number; requestId: string | null };
type Claim = { publicKey: ArrayBuffer; appKeyHash: ArrayBuffer; museKeyHash: ArrayBuffer };

const TABLES = `
  CREATE TABLE IF NOT EXISTS usedCode (hash BLOB PRIMARY KEY);
  CREATE TABLE IF NOT EXISTS claim (
    one INTEGER PRIMARY KEY CHECK (one = 1), publicKey BLOB, appKeyHash BLOB, museKeyHash BLOB
  );
  CREATE TABLE IF NOT EXISTS item (
    id TEXT PRIMARY KEY, batchId TEXT, at INTEGER, kind TEXT, bytes INTEGER, requestId TEXT
  );
  CREATE TABLE IF NOT EXISTS piece (itemId TEXT, number INTEGER, sealed BLOB, PRIMARY KEY (itemId, number));
  CREATE TABLE IF NOT EXISTS request (
    id TEXT PRIMARY KEY, at INTEGER, asked TEXT, received INTEGER, outcome TEXT
  );
  CREATE TABLE IF NOT EXISTS day (day INTEGER PRIMARY KEY, items INTEGER);
`;

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const DAY = /^(19|20)\d\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/;
/** 128 bits in letters and digits, without the dashes that make it easier to read. */
const SETUP_CODE = /^[0-9A-Z]{26}$/;

const hash = (text: string) => crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
const plainCode = (code: string) => code.replace(/[\s-]/g, "").toUpperCase();

function fromBase64(text: unknown, size: number): Uint8Array<ArrayBuffer> {
  if (typeof text !== "string") throw new Refusal(400, "bad-body");
  let bytes: Uint8Array<ArrayBuffer>;
  try {
    bytes = Uint8Array.from(atob(text), (char) => char.charCodeAt(0));
  } catch {
    throw new Refusal(400, "bad-body");
  }
  if (bytes.length !== size) throw new Refusal(400, "bad-body");
  return bytes;
}

async function readFields(request: Request): Promise<Record<string, unknown>> {
  const body = await readAtMost(request, MAX_APP_BYTES);
  try {
    const fields: unknown = JSON.parse(new TextDecoder().decode(body));
    if (typeof fields === "object" && fields !== null) return fields as Record<string, unknown>;
  } catch {
    // Told below, without what it said.
  }
  throw new Refusal(400, "bad-body");
}

function readRequest(id: string, fields: Record<string, unknown>): DataRequest {
  const { types, from, to, name, isForFile } = fields;
  const isDay = (day: unknown) => day === undefined || (typeof day === "string" && DAY.test(day));
  const isRight =
    Array.isArray(types) &&
    types.length > 0 &&
    types.length <= TYPES.length &&
    types.every((type) => (TYPES as readonly unknown[]).includes(type)) &&
    isDay(from) &&
    isDay(to) &&
    (name === undefined || (typeof name === "string" && name.length > 0 && name.length <= 100)) &&
    typeof isForFile === "boolean";
  if (!isRight) throw new Refusal(400, "bad-body");
  return { id, types, from, to, name, isForFile } as DataRequest;
}

/** Muse's and the app's side of the one mailbox there is, and what waits in it. */
export class Mailbox extends DurableObject<Env> {
  private readonly sql = this.ctx.storage.sql;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.sql.exec(TABLES);
  }

  override async fetch(request: Request): Promise<Response> {
    try {
      this.deleteExpired();
      const { pathname } = new URL(request.url);
      const route = `${request.method} ${pathname}`;
      if (route === "POST /app/claim") return await this.claim(request);
      if (pathname.startsWith("/app/")) {
        await this.checkKey(request, "appKeyHash");
        return await this.answerApp(route, request);
      }
      await this.checkKey(request, "museKeyHash");
      if (pathname === "/mcp") return await answerMuse(request, this);
      if (route === "POST /files") return await this.takeFile(request);
      return answer(405, { error: "use-post" }, { Allow: "POST" });
    } catch (error) {
      if (!(error instanceof Refusal)) {
        // Its message could quote what was sent.
        console.error("Failed", error instanceof Error ? error.name : "unknown");
        return answer(500, { error: "failed" });
      }
      const headers = error.status === 401 ? { "WWW-Authenticate": "Bearer" } : undefined;
      return answer(error.status, { error: error.code }, headers);
    }
  }

  override async alarm(): Promise<void> {
    this.deleteExpired();
    await this.wakeForExpiry();
  }

  // Muse's side

  requests(): OpenRequest[] {
    return this.sql
      .exec<{ at: number; asked: string; received: number; outcome: Outcome | null }>(
        "SELECT at, asked, received, outcome FROM request ORDER BY at",
      )
      .toArray()
      .map(({ asked, ...rest }) => ({ ...(JSON.parse(asked) as DataRequest), ...rest }));
  }

  hasRequest(id: string): boolean {
    return this.sql.exec("SELECT 1 FROM request WHERE id = ?", id).toArray().length > 0;
  }

  closeRequest(id: string, outcome: Outcome): void {
    this.sql.exec("UPDATE request SET outcome = ? WHERE id = ?", outcome, id);
  }

  /** Seals [plain] and keeps it. Says why not, when the mailbox takes no more. */
  async put(
    plain: Uint8Array<ArrayBuffer>,
    kind: Kind,
    batchId: string,
    requestId: string | null,
  ): Promise<"mailbox-full" | "daily-limit" | null> {
    const envelope: Envelope = { id: crypto.randomUUID(), batchId, at: Date.now(), kind };
    const phone = new Uint8Array(this.claimed()!.publicKey);
    const full = this.whyFull(plain.length);
    if (full) return full;
    const sealed = await seal(plain, envelope, phone);
    return this.ctx.storage.transactionSync(() => {
      // Meanwhile others may have come, or another phone may have claimed the mailbox.
      const now = this.claimed();
      if (!now || !isSame(now.publicKey, phone.buffer)) throw new Refusal(401, "wrong-key");
      const isFull = this.whyFull(sealed.length);
      if (isFull) return isFull;
      const { id, at } = envelope;
      this.sql.exec("INSERT INTO item VALUES (?, ?, ?, ?, ?, ?)", id, batchId, at, kind, sealed.length, requestId);
      for (let number = 0; number * PIECE_BYTES < sealed.length; number++) {
        const piece = sealed.slice(number * PIECE_BYTES, (number + 1) * PIECE_BYTES);
        this.sql.exec("INSERT INTO piece VALUES (?, ?, ?)", id, number, piece.buffer);
      }
      const day = Math.floor(at / DAY_MS);
      this.sql.exec("INSERT INTO day VALUES (?, 1) ON CONFLICT (day) DO UPDATE SET items = items + 1", day);
      if (requestId) this.sql.exec("UPDATE request SET received = received + 1 WHERE id = ?", requestId);
      return null;
    });
  }

  private whyFull(more: number): "mailbox-full" | "daily-limit" | null {
    const today = Math.floor(Date.now() / DAY_MS);
    const [waiting] = this.sql.exec<{ items: number; bytes: number }>(
      "SELECT COUNT(*) AS items, COALESCE(SUM(bytes), 0) AS bytes FROM item",
    );
    const [day] = this.sql.exec<{ items: number }>("SELECT items FROM day WHERE day = ?", today);
    if (waiting!.items >= LIMITS.items || waiting!.bytes + more > LIMITS.bytes) return "mailbox-full";
    return (day?.items ?? 0) >= LIMITS.itemsADay ? "daily-limit" : null;
  }

  /** A file's name comes before it, sealed with it: a name can say a lot too. */
  async putFile(
    file: Uint8Array<ArrayBuffer>,
    name: string,
    requestId: string | null,
  ): Promise<{ accepted: true; bytes: number; sha256: string }> {
    if (file.length === 0) throw new Refusal(400, "empty");
    if (file.length > MAX_FILE_BYTES) throw new Refusal(413, "too-big");
    if (name.length > MAX_FILE_NAME) throw new Refusal(400, "name-too-long");
    if (requestId !== null && !this.hasRequest(requestId)) throw new Refusal(404, "no-such-request");
    const head = new TextEncoder().encode(`${JSON.stringify({ format: "my-maser-file", version: 1, name })}\n`);
    const plain = new Uint8Array(head.length + file.length);
    plain.set(head);
    plain.set(file, head.length);
    const why = await this.put(plain, "file", crypto.randomUUID(), requestId);
    if (why) throw new Refusal(429, why);
    await this.wakeForExpiry();
    const sha256 = new Uint8Array(await crypto.subtle.digest("SHA-256", file)).toHex();
    return { accepted: true, bytes: file.length, sha256 };
  }

  private async takeFile(request: Request): Promise<Response> {
    let name: string;
    try {
      name = decodeURIComponent(request.headers.get("My-Maser-File-Name") ?? "");
    } catch {
      throw new Refusal(400, "bad-file-name");
    }
    const file = await readAtMost(request, MAX_FILE_BYTES);
    return answer(200, await this.putFile(file, name, request.headers.get("My-Maser-Request")));
  }

  // The app's side

  private async answerApp(route: string, request: Request): Promise<Response> {
    const [place, id = ""] = route.replace("/app/", "").split("/");
    if (id !== "" && !UUID.test(id)) throw new Refusal(404, "not-found");
    switch (id === "" ? place : `${place}/id`) {
      case "GET waiting":
        return answer(200, { items: this.items(), requests: this.requests() });
      case "GET items/id":
        return this.download(id);
      case "DELETE items/id":
        this.deleteItem(id);
        return answer(200, {});
      case "PUT requests/id":
        await this.ask(id, request);
        return answer(200, {});
      case "DELETE requests/id":
        this.sql.exec("DELETE FROM request WHERE id = ?", id);
        return answer(200, {});
      case "PUT muse-key": {
        const { museKeyHash } = await readFields(request);
        this.sql.exec("UPDATE claim SET museKeyHash = ?", fromBase64(museKeyHash, 32).buffer);
        return answer(200, {});
      }
      case "DELETE claim":
        this.wipe();
        return answer(200, {});
      default:
        throw new Refusal(404, "not-found");
    }
  }

  private items(): Item[] {
    return this.sql.exec<Item>("SELECT * FROM item ORDER BY at, rowid").toArray();
  }

  private download(id: string): Response {
    const numbers = this.sql
      .exec<{ number: number }>("SELECT number FROM piece WHERE itemId = ? ORDER BY number", id)
      .toArray();
    if (numbers.length === 0) throw new Refusal(404, "not-found");
    const [item] = this.sql.exec<{ bytes: number }>("SELECT bytes FROM item WHERE id = ?", id);
    const sealed = new Uint8Array(item!.bytes);
    for (const { number } of numbers) {
      const [piece] = this.sql.exec<{ sealed: ArrayBuffer }>(
        "SELECT sealed FROM piece WHERE itemId = ? AND number = ?",
        id,
        number,
      );
      sealed.set(new Uint8Array(piece!.sealed), number * PIECE_BYTES);
    }
    return answerBytes(sealed);
  }

  private deleteItem(id: string): void {
    this.ctx.storage.transactionSync(() => {
      this.sql.exec("DELETE FROM piece WHERE itemId = ?", id);
      this.sql.exec("DELETE FROM item WHERE id = ?", id);
    });
  }

  /** The app names the request, so that sending it again after a lost answer doesn't ask twice. */
  private async ask(id: string, request: Request): Promise<void> {
    const asked = readRequest(id, await readFields(request));
    if (this.hasRequest(id)) return;
    if (this.requests().length >= LIMITS.requests) throw new Refusal(429, "too-many-requests");
    this.sql.exec("INSERT INTO request VALUES (?, ?, ?, 0, NULL)", id, Date.now(), JSON.stringify(asked));
    await this.wakeForExpiry();
  }

  // Whose mailbox it is

  /**
   * Makes the mailbox the phone's that knows the setup code, which only the Cloudflare account's
   * owner can set. A code works once. With a new one another phone can take over, and what waited
   * for the old phone is deleted: the new one couldn't open it.
   */
  private async claim(request: Request): Promise<Response> {
    const fields = await readFields(request);
    const code = plainCode(this.env.SETUP_CODE ?? "");
    if (!SETUP_CODE.test(code)) throw new Refusal(503, "no-setup-code");
    const codeHash = await hash(code);
    const given = typeof fields.setupCode === "string" ? fields.setupCode : "";
    if (!isSame(codeHash, await hash(plainCode(given)))) throw new Refusal(401, "wrong-code");
    const publicKey = fromBase64(fields.publicKey, PUBLIC_KEY_BYTES);
    const appKeyHash = fromBase64(fields.appKeyHash, 32);
    const museKeyHash = fromBase64(fields.museKeyHash, 32);
    if (isSame(appKeyHash.buffer, museKeyHash.buffer)) throw new Refusal(400, "bad-body");
    try {
      await readPublicKey(publicKey);
    } catch {
      throw new Refusal(400, "bad-body");
    }
    this.ctx.storage.transactionSync(() => {
      const isUsed = this.sql.exec("SELECT 1 FROM usedCode WHERE hash = ?", codeHash).toArray().length > 0;
      const now = this.claimed();
      // The app asks again when it never got the answer.
      const isAgain =
        now !== undefined &&
        isSame(now.publicKey, publicKey.buffer) &&
        isSame(now.appKeyHash, appKeyHash.buffer) &&
        isSame(now.museKeyHash, museKeyHash.buffer);
      if (isUsed && isAgain) return;
      if (isUsed) throw new Refusal(409, "used-code");
      this.wipe();
      this.sql.exec("INSERT INTO usedCode VALUES (?)", codeHash);
      this.sql.exec(
        "INSERT INTO claim VALUES (1, ?, ?, ?)",
        publicKey.buffer,
        appKeyHash.buffer,
        museKeyHash.buffer,
      );
    });
    return answer(200, {});
  }

  private claimed(): Claim | undefined {
    return this.sql.exec<Claim>("SELECT publicKey, appKeyHash, museKeyHash FROM claim").toArray()[0];
  }

  private async checkKey(request: Request, whose: "appKeyHash" | "museKeyHash"): Promise<void> {
    const key = request.headers.get("Authorization")?.replace(/^Bearer +/i, "") ?? "";
    const given = await hash(key);
    const claim = this.claimed();
    if (!claim || !isSame(claim[whose], given)) throw new Refusal(401, "wrong-key");
  }

  // What's deleted when

  /** Everything but the used codes: one that leaked later must not open the mailbox again. */
  private wipe(): void {
    for (const table of ["claim", "item", "piece", "request", "day"]) this.sql.exec(`DELETE FROM ${table}`);
  }

  private deleteExpired(): void {
    const now = Date.now();
    const items = now - LIMITS.itemDays * DAY_MS;
    this.ctx.storage.transactionSync(() => {
      this.sql.exec("DELETE FROM piece WHERE itemId IN (SELECT id FROM item WHERE at <= ?)", items);
      this.sql.exec("DELETE FROM item WHERE at <= ?", items);
      this.sql.exec("DELETE FROM request WHERE at <= ?", now - LIMITS.requestDays * DAY_MS);
      this.sql.exec("DELETE FROM day WHERE day < ?", Math.floor(now / DAY_MS));
    });
  }

  /** What isn't collected goes on its day, also when nobody calls. */
  async wakeForExpiry(): Promise<void> {
    const [next] = this.sql.exec<{ at: number | null }>(
      `SELECT MIN(at) AS at FROM (
        SELECT at + ? AS at FROM item UNION ALL SELECT at + ? AS at FROM request
      )`,
      LIMITS.itemDays * DAY_MS,
      LIMITS.requestDays * DAY_MS,
    );
    if (next!.at !== null) await this.ctx.storage.setAlarm(next!.at);
  }
}

/** Takes as long for a wrong key that's nearly right. */
const isSame = (one: ArrayBuffer, other: ArrayBuffer) =>
  one.byteLength === other.byteLength && crypto.subtle.timingSafeEqual(one, other);
