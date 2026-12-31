import { reset, runDurableObjectAlarm, runInDurableObject } from "cloudflare:test";
import { env, exports } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import payslip from "../examples/valid/payslip-full.json";
import sealedExample from "../examples/sealed.json";
import sealedFile from "../examples/sealed-file.json";
import statement from "../examples/valid/statement-full.json";
import { type Claim, LIMITS } from "../src/mailbox";
import { APP_KEY, call, hashOf, mcp, MUSE_KEY, Phone, SETUP_CODE, slowCall, URL_BASE, useTool, waiting } from "./phone";

const DAY_MS = 24 * 60 * 60 * 1000;
const NOW = new Date("2026-12-31T10:00:00Z");
const PAYSLIP = { type: "payslip", employer: "Example Ltd", month: "2026-11", currency: "ILS", gross: "9876.54", net: "8765.43" };
const REQUEST_ID = "11111111-2222-4333-8444-555555555555";
const ASKED = { types: ["payslip"], from: "2026-01-01", to: "2026-12-31", name: "Example Ltd", isForFile: false };

const mailbox = () => env.MAILBOX.get(env.MAILBOX.idFromName("mailbox"));
const inside = <R>(what: (state: DurableObjectState) => R) => runInDurableObject(mailbox(), (_, state) => what(state));
const statusOf = async (response: Promise<Response>) => (await response).status;
/** What the app or Muse goes by when it's refused. */
const refusal = async (response: Promise<Response>) => [(await response).status, ((await (await response).json()) as any).error];
/** As if the owner had set another code since. */
const forgetCode = () => inside((state) => state.storage.sql.exec("UPDATE usedCode SET hash = x'00'"));
/** Until the mailbox has read the first part of a body and waits for more. */
const underWay = () => new Promise((done) => setTimeout(done, 200));

let phone: Phone;

beforeEach(async () => {
  vi.setSystemTime(NOW);
  phone = await Phone.create();
});

afterEach(async () => {
  vi.useRealTimers();
  await reset();
});

describe("claiming", () => {
  it("takes the setup code once", async () => {
    const response = await phone.claim();
    expect([response.status, await response.json()]).toEqual([200, { claimed: "my-maser" }]);
    expect(await refusal((await Phone.create()).claim())).toEqual([409, "used-code"]);
    expect((await waiting()).items).toEqual([]);
  });

  it("answers the same phone again, when it never got the answer", async () => {
    await phone.claim();
    await useTool("submit_documents", { documents: [PAYSLIP] });
    expect(await statusOf(phone.claim())).toBe(200);
    expect((await waiting()).items).toHaveLength(1);
  });

  it("refuses a wrong code, a bad key and one key for both", async () => {
    expect(await refusal(phone.claim("TESTTESTTESTTESTTESTTESTTX"))).toEqual([401, "wrong-code"]);
    expect(await refusal(phone.claim(""))).toEqual([401, "wrong-code"]);

    expect(await statusOf(phone.claim(undefined, APP_KEY, APP_KEY))).toBe(400);
    phone.publicKey.fill(7, 1);
    expect(await statusOf(phone.claim())).toBe(400);
    expect(await statusOf(call("GET", "/app/waiting", APP_KEY))).toBe(401);
  });

  it("takes a code that was copied with marks of direction around it", async () => {
    expect(await statusOf(phone.claim(`\u2066${SETUP_CODE.toUpperCase()}\u2069 `))).toBe(200);
  });

  it("says so while it has no setup code", async () => {
    await runInDurableObject(mailbox(), (instance) => {
      Object.assign(instance, { env: { SETUP_CODE: "" } });
    });
    expect(await refusal(phone.claim())).toEqual([503, "no-setup-code"]);
    expect(await refusal(phone.claim(""))).toEqual([503, "no-setup-code"]);
  });

  it("gives itself to a new phone only with a new code, and deletes what waited", async () => {
    await phone.claim();
    await useTool("submit_documents", { documents: [PAYSLIP] });
    await forgetCode();
    expect(await statusOf((await Phone.create()).claim(undefined, "new app key", "new muse key"))).toBe(200);
    expect(await statusOf(call("GET", "/app/waiting", APP_KEY))).toBe(401);
    expect(await statusOf(call("POST", "/mcp", MUSE_KEY, {}))).toBe(401);
    const response = await call("GET", "/app/waiting", "new app key");
    expect(await response.json()).toEqual({ items: [], requests: [] });
  });

  it("deletes everything when the app disconnects, and the old code stays used", async () => {
    await phone.claim();
    await useTool("submit_documents", { documents: [PAYSLIP] });
    expect(await statusOf(call("DELETE", "/app/claim", APP_KEY))).toBe(200);
    expect(await statusOf(call("GET", "/app/waiting", APP_KEY))).toBe(401);
    expect(await inside((state) => state.storage.sql.exec("SELECT * FROM piece").toArray())).toEqual([]);
    expect(await statusOf(phone.claim())).toBe(409);
  });
});

describe("keys", () => {
  const APP_ROUTES = [
    ["GET", "/app/waiting"],
    ["GET", `/app/items/${REQUEST_ID}`],
    ["DELETE", `/app/items/${REQUEST_ID}`],
    ["PUT", `/app/requests/${REQUEST_ID}`],
    ["DELETE", `/app/requests/${REQUEST_ID}`],
    ["PUT", "/app/muse-key"],
    ["DELETE", "/app/claim"],
    ["GET", "/app/anything"],
  ] as const;

  it("are needed before the mailbox is anyone's", async () => {
    expect(await statusOf(call("GET", "/app/waiting"))).toBe(401);
    expect(await statusOf(call("POST", "/mcp"))).toBe(401);
    expect(await statusOf(call("POST", "/files", MUSE_KEY, new Uint8Array(1)))).toBe(401);
  });

  it.each(APP_ROUTES)("of Muse don't open %s %s", async (method, path) => {
    await phone.claim();
    for (const key of [undefined, MUSE_KEY, "", APP_KEY.slice(1)]) {
      expect(await statusOf(call(method, path, key))).toBe(401);
    }
  });

  it("of the app don't open Muse's side", async () => {
    await phone.claim();
    for (const [method, path] of [["POST", "/mcp"], ["GET", "/mcp"], ["POST", "/files"]] as const) {
      expect(await statusOf(call(method, path, APP_KEY))).toBe(401);
    }
  });

  it("of Muse can be replaced at once", async () => {
    await phone.claim();
    expect(await statusOf(call("PUT", "/app/muse-key", APP_KEY, { museKeyHash: await hashOf("another") }))).toBe(200);
    expect(await statusOf(call("POST", "/mcp", MUSE_KEY, {}))).toBe(401);
    expect((await mcp("tools/list", {}, "another")).result.tools).toHaveLength(5);
  });

  it("that were replaced don't finish what they began", async () => {
    await phone.claim();
    const upload = slowCall("POST", "/files", MUSE_KEY);
    void upload.send("abc");
    await underWay();
    await call("PUT", "/app/muse-key", APP_KEY, { museKeyHash: await hashOf("another") });
    void upload.send("def");
    void upload.end();
    expect(await refusal(upload.response)).toEqual([401, "wrong-key"]);
    expect((await waiting()).items).toEqual([]);
  });

  it("of an old phone don't change what's the new one's", async () => {
    await phone.claim();
    const body = JSON.stringify({ museKeyHash: await hashOf("chosen by the old phone") });
    const change = slowCall("PUT", "/app/muse-key", APP_KEY);
    void change.send(body.slice(0, 5));
    await underWay();
    await forgetCode();
    await (await Phone.create()).claim(undefined, "new app key", "new muse key");
    void change.send(body.slice(5));
    void change.end();
    expect(await refusal(change.response)).toEqual([401, "wrong-key"]);
    expect((await mcp("tools/list", {}, "new muse key")).result.tools).toHaveLength(5);
  });

  it("are kept only as hashes", async () => {
    await phone.claim();
    const [row] = await inside((state) => state.storage.sql.exec("SELECT * FROM claim").toArray());
    const all = Object.values(row!)
      .filter((value) => value instanceof ArrayBuffer)
      .map((value) => new TextDecoder().decode(value as ArrayBuffer));
    expect(all).toHaveLength(3);
    for (const text of all) expect(text).not.toMatch(/aaaa|mmmm/);
  });

  it("don't travel unencrypted, and there's nothing else at the address", async () => {
    expect(await statusOf(exports.default.fetch("http://mailbox.example/mcp"))).toBe(403);
    expect(await statusOf(exports.default.fetch(`${URL_BASE}/`))).toBe(404);
    expect(await statusOf(exports.default.fetch(`${URL_BASE}/.well-known/oauth-protected-resource`))).toBe(404);
  });
});

describe("the sealed example", () => {
  it("opens here as it does in the app's tests", async () => {
    const { phone: keys, sealed, envelope, plain } = sealedExample;
    const phone = await Phone.of(keys.publicKey, keys.privateKey);
    const bytes = Uint8Array.from(atob(sealed), (char) => char.charCodeAt(0));
    const opened = await phone.open(bytes, { ...envelope, kind: "document" });
    expect(new TextDecoder().decode(opened)).toBe(plain);
  });

  it("of a file does too", async () => {
    const phone = await Phone.of(sealedExample.phone.publicKey, sealedExample.phone.privateKey);
    const { sealed, envelope, name, content } = sealedFile;
    const bytes = Uint8Array.from(atob(sealed), (char) => char.charCodeAt(0));
    const [head, ...rest] = new TextDecoder().decode(await phone.open(bytes, { ...envelope, kind: "file" })).split("\n");
    expect(JSON.parse(head!)).toEqual({ format: "my-maser-file", version: 1, name });
    expect(rest.join("\n")).toBe(content);
  });
});

describe("sending documents", () => {
  beforeEach(async () => void (await phone.claim()));

  it("reaches the phone whole, and nobody else can read it", async () => {
    const { value } = await useTool("submit_documents", { documents: [payslip, statement] });
    expect(value).toEqual({
      accepted: 2,
      refused: 0,
      results: [{ index: 0, accepted: true }, { index: 1, accepted: true }],
    });
    const { items } = await waiting();
    expect(await Promise.all(items.map((item) => phone.read(item)))).toEqual([
      { format: "my-maser", version: 1, document: payslip },
      { format: "my-maser", version: 1, document: statement },
    ]);
    expect(new Set(items.map((item) => item.batchId)).size).toBe(1);
    const stranger = await Phone.create();
    await expect(stranger.read(items[0]!)).rejects.toThrow();
  });

  it("is refused by the phone once anything about it has changed", async () => {
    await useTool("submit_documents", { documents: [PAYSLIP] });
    const { items: [item] } = await waiting();
    const sealed = await phone.download(item!);
    const changed = sealed.slice();
    changed[changed.length - 20]! ^= 1;
    await expect(phone.open(changed, item!)).rejects.toThrow();
    await expect(phone.open(sealed, { ...item!, id: REQUEST_ID })).rejects.toThrow();
    await expect(phone.open(sealed, { ...item!, batchId: REQUEST_ID })).rejects.toThrow();
    await expect(phone.open(sealed, { ...item!, at: item!.at + 1 })).rejects.toThrow();
    await expect(phone.open(sealed, { ...item!, kind: "file" })).rejects.toThrow();
  });

  it("keeps nothing readable of it", async () => {
    await useTool("submit_documents", { documents: [PAYSLIP] });
    const rows = await inside((state) => ["item", "piece", "day", "request"].flatMap((table) =>
      state.storage.sql.exec(`SELECT * FROM ${table}`).toArray().flatMap(Object.values)));
    const text = rows.map((one) => (one instanceof ArrayBuffer ? new TextDecoder().decode(one) : String(one))).join();
    // With a point, which no random id has.
    expect(text).not.toMatch(/Example|payslip|9876\.54|8765\.43/);
  });

  it("takes 19 of 20 when one is bad, and says what's wrong with it", async () => {
    const documents = Array.from({ length: 20 }, (_, index) => (index === 7 ? { ...PAYSLIP, net: "secret 123" } : PAYSLIP));
    const { value, text, isError } = await useTool("submit_documents", { documents });
    expect(value).toMatchObject({ accepted: 19, refused: 1 });
    expect(value.results[7]).toMatchObject({ index: 7, accepted: false, problems: [{ at: "net", code: "bad-format" }] });
    expect(isError).toBe(false);
    expect(text).not.toContain("secret");
    expect((await waiting()).items).toHaveLength(19);
  });

  it("refuses a kind there isn't by itself too", async () => {
    const { value } = await useTool("submit_documents", { documents: [{ type: "settings", percent: "1" }, PAYSLIP] });
    expect(value.results[0].problems[0]).toMatchObject({ at: "type", code: "not-allowed" });
    expect(value.accepted).toBe(1);
  });

  it("refuses more than 20 at once and more than 1 MB each", async () => {
    const tooMany = await mcp("tools/call", {
      name: "submit_documents",
      arguments: { documents: Array(21).fill(PAYSLIP) },
    });
    expect(tooMany.error ?? tooMany.result.isError).toBeTruthy();
    const { value } = await useTool("submit_documents", { documents: [{ ...PAYSLIP, employer: "x".repeat(1024 * 1024) }] });
    expect(value.results[0].problems[0].code).toBe("too-big");
    expect((await waiting()).items).toEqual([]);
  });

  it("reads a call of 20 documents that are nearly as big as they may be", async () => {
    const documents = Array(20).fill({ ...PAYSLIP, employer: "x".repeat(1000 * 1000) });
    const { value } = await useTool("submit_documents", { documents });
    expect(value).toMatchObject({ accepted: 0, refused: 20 });
    expect(value.results[19].problems).toMatchObject([{ at: "employer", code: "too-long" }]);
  });

  it("stops at what the mailbox holds, and goes on once the app has collected", async () => {
    await inside((state) => {
      for (let number = 1; number < LIMITS.items; number++) {
        state.storage.sql.exec("INSERT INTO item VALUES (?, 'b', ?, 'document', 1, NULL)", `x${number}`, NOW.getTime());
      }
    });
    const { value } = await useTool("submit_documents", { documents: [PAYSLIP, PAYSLIP] });
    expect(value).toMatchObject({ accepted: 1, refused: 1 });
    expect(value.results[1].problems[0].code).toBe("mailbox-full");
    const last = (await waiting()).items.at(-1)!;
    expect(await statusOf(call("DELETE", `/app/items/${last.id}`, APP_KEY))).toBe(200);
    expect(await statusOf(call("GET", `/app/items/${last.id}`, APP_KEY))).toBe(404);
    expect((await useTool("submit_documents", { documents: [PAYSLIP] })).value.accepted).toBe(1);
  });

  it("stops at how much it holds", async () => {
    await inside((state) => state.storage.sql.exec("INSERT INTO item VALUES ('x', 'b', ?, 'file', ?, NULL)", NOW.getTime(), LIMITS.bytes - 10));
    const { value } = await useTool("submit_documents", { documents: [PAYSLIP] });
    expect(value.results[0].problems[0].code).toBe("mailbox-full");
    expect(await refusal(call("POST", "/files", MUSE_KEY, new Uint8Array(20)))).toEqual([429, "mailbox-full"]);
  });

  it("stops at what it takes in a day", async () => {
    const today = Math.floor(NOW.getTime() / DAY_MS);
    await inside((state) => state.storage.sql.exec("INSERT INTO day VALUES (?, ?)", today, LIMITS.itemsADay));
    const { value } = await useTool("submit_documents", { documents: [PAYSLIP] });
    expect(value.results[0].problems[0].code).toBe("daily-limit");
  });

  it("counts what's sealed past midnight for the new day", async () => {
    const today = Math.floor(NOW.getTime() / DAY_MS);
    await runInDurableObject(mailbox(), async (instance, state) => {
      const claim = [...state.storage.sql.exec("SELECT publicKey, appKeyHash, museKeyHash FROM claim")][0] as Claim;
      const sealing = instance.put(new Uint8Array(9), "document", REQUEST_ID, null, claim);
      vi.setSystemTime((today + 1) * DAY_MS);
      expect(await sealing).toBe(null);
      expect(state.storage.sql.exec("SELECT day, items FROM day").toArray()).toEqual([{ day: today + 1, items: 1 }]);
    });
  });

  it("deletes in time what was kept of a call that failed", async () => {
    await runInDurableObject(mailbox(), (instance) => {
      const put = instance.put.bind(instance);
      let calls = 0;
      instance.put = async (...given) => {
        if (++calls === 2) throw new Error("Overloaded");
        return put(...given);
      };
    });
    await useTool("submit_documents", { documents: [PAYSLIP, PAYSLIP] }).catch(() => undefined);
    expect((await waiting()).items).toHaveLength(1);
    expect(await inside((state) => state.storage.getAlarm())).toBe(NOW.getTime() + LIMITS.itemDays * DAY_MS);
  });

  it("deletes after 14 days what nobody collected", async () => {
    await useTool("submit_documents", { documents: [PAYSLIP] });
    const count = () => inside((state) => state.storage.sql.exec("SELECT * FROM piece").toArray().length);
    expect(await inside((state) => state.storage.getAlarm())).toBe(NOW.getTime() + LIMITS.itemDays * DAY_MS);
    vi.setSystemTime(NOW.getTime() + LIMITS.itemDays * DAY_MS - 1);
    expect((await waiting()).items).toHaveLength(1);
    vi.setSystemTime(NOW.getTime() + LIMITS.itemDays * DAY_MS);
    await runDurableObjectAlarm(mailbox());
    expect(await count()).toBe(0);
  });
});

describe("sending files", () => {
  beforeEach(async () => void (await phone.claim()));

  const file = (size: number) => Uint8Array.from({ length: size }, (_, at) => at % 251);

  it("arrive whole when they're bigger than a row", async () => {
    const sent = file(3 * 1024 * 1024 + 5);
    const headers = { "My-Maser-File-Name": encodeURIComponent("תלוש.pdf") };
    const response = await call("POST", "/files", MUSE_KEY, sent, headers);
    expect(await response.json()).toMatchObject({ accepted: true, bytes: sent.length });
    const { items: [item] } = await waiting();
    const opened = await phone.open(await phone.download(item!), item!);
    const end = opened.indexOf(10);
    expect(JSON.parse(new TextDecoder().decode(opened.slice(0, end)))).toEqual({
      format: "my-maser-file",
      version: 1,
      name: "תלוש.pdf",
    });
    const [got, was] = await Promise.all(
      [opened.slice(end + 1), sent].map(async (one) => new Uint8Array(await crypto.subtle.digest("SHA-256", one)).toHex()),
    );
    expect(got).toBe(was);
  });

  it("take 14 MB and no more", async () => {
    const limit = 14 * 1024 * 1024;
    expect(await statusOf(call("POST", "/files", MUSE_KEY, new Uint8Array(limit)))).toBe(200);
    expect(await statusOf(call("POST", "/files", MUSE_KEY, new Uint8Array(limit + 1)))).toBe(413);
    expect(await statusOf(call("POST", "/files", MUSE_KEY, new Uint8Array(0)))).toBe(400);
    expect(await statusOf(call("GET", "/files", MUSE_KEY))).toBe(405);
  });

  it("are all taken when big ones come at once", async () => {
    const sent = Array.from({ length: 3 }, () => call("POST", "/files", MUSE_KEY, new Uint8Array(14 * 1024 * 1024)));
    expect(await Promise.all(sent.map(statusOf))).toEqual([200, 200, 200]);
    expect((await waiting()).items).toHaveLength(3);
  });

  it("can come through the tool when they're small", async () => {
    const { value } = await useTool("submit_file", { name: "a.csv", base64: btoa("a,b") });
    expect(value).toMatchObject({ accepted: true, bytes: 3 });
    const empty = await useTool("submit_file", { name: "a.csv", base64: "" });
    expect([empty.value.error, empty.isError]).toEqual(["empty", true]);
  });

  it("are only taken for a request there is", async () => {
    const lost = await useTool("submit_file", { name: "a.csv", base64: btoa("a"), requestId: REQUEST_ID });
    expect([lost.value.error, lost.isError]).toEqual(["no-such-request", true]);
    const headers = { "My-Maser-Request": REQUEST_ID };
    expect(await refusal(call("POST", "/files", MUSE_KEY, file(5), headers))).toEqual([404, "no-such-request"]);
    expect((await waiting()).items).toEqual([]);
    await call("PUT", `/app/requests/${REQUEST_ID}`, APP_KEY, ASKED);
    expect(await statusOf(call("POST", "/files", MUSE_KEY, file(5), headers))).toBe(200);
    expect(await waiting()).toMatchObject({ items: [{ requestId: REQUEST_ID }], requests: [{ received: 1 }] });
  });
});

describe("requests", () => {
  beforeEach(async () => {
    await phone.claim();
    expect(await statusOf(call("PUT", `/app/requests/${REQUEST_ID}`, APP_KEY, ASKED))).toBe(200);
  });

  it("go to Muse, are answered and closed", async () => {
    const { value } = await useTool("list_requests", {});
    expect(value.requests).toEqual([{ id: REQUEST_ID, ...ASKED, received: 0, askedAt: NOW.toISOString() }]);
    await useTool("submit_documents", { documents: [PAYSLIP, PAYSLIP], requestId: REQUEST_ID });
    expect((await waiting()).requests[0]).toMatchObject({ received: 2, outcome: null });
    expect((await waiting()).items[0]!.requestId).toBe(REQUEST_ID);
    await useTool("close_request", { requestId: REQUEST_ID, outcome: "only-some" });
    expect((await waiting()).requests[0]).toMatchObject({ received: 2, outcome: "only-some" });
    expect((await useTool("list_requests", {})).value.requests).toEqual([]);
  });

  it("aren't asked twice when the app sends one again", async () => {
    await useTool("submit_documents", { documents: [PAYSLIP], requestId: REQUEST_ID });
    await call("PUT", `/app/requests/${REQUEST_ID}`, APP_KEY, ASKED);
    expect((await waiting()).requests).toMatchObject([{ received: 1 }]);
  });

  it("can be cancelled, and nothing more is taken for them", async () => {
    await call("DELETE", `/app/requests/${REQUEST_ID}`, APP_KEY);
    const { value, isError } = await useTool("submit_documents", { documents: [PAYSLIP], requestId: REQUEST_ID });
    expect([value.error, isError]).toEqual(["no-such-request", true]);
    expect((await useTool("close_request", { requestId: REQUEST_ID, outcome: "done" })).isError).toBe(true);
    expect(await waiting()).toEqual({ items: [], requests: [] });
  });

  it("end after 30 days", async () => {
    vi.setSystemTime(NOW.getTime() + LIMITS.requestDays * DAY_MS);
    expect((await waiting()).requests).toEqual([]);
  });

  it.each([
    { ...ASKED, types: [] },
    { ...ASKED, types: ["passwords"] },
    { ...ASKED, from: "January" },
    { ...ASKED, name: "x".repeat(101) },
    { types: ["payslip"] },
    [],
  ])("are refused when they aren't written right (%#)", async (asked) => {
    const id = REQUEST_ID.replace("1", "2");
    expect(await statusOf(call("PUT", `/app/requests/${id}`, APP_KEY, asked))).toBe(400);
  });

  it("don't pile up", async () => {
    for (let number = 1; number <= LIMITS.requests; number++) {
      const id = REQUEST_ID.replace("11111111", String(20000000 + number));
      const isLast = number === LIMITS.requests;
      const answered = await refusal(call("PUT", `/app/requests/${id}`, APP_KEY, ASKED));
      expect(answered).toEqual(isLast ? [429, "too-many-requests"] : [200, undefined]);
    }
  });
});

describe("what Muse can see", () => {
  it("is never what was sent, by any tool", async () => {
    await phone.claim();
    const secret = { ...PAYSLIP, employer: "Hidden Employer", net: "7654.32" };
    const answers = [(await useTool("submit_documents", { documents: [secret, { ...secret, gross: "7654.321" }] })).text];
    const { tools } = (await mcp("tools/list", {})).result;
    const args: Record<string, object[]> = {
      describe_format: ["entries", "statement", "payslip", "loan", "saving"].map((type) => ({ type })),
      list_requests: [{}],
      submit_documents: [{ documents: [PAYSLIP] }],
      submit_file: [{ name: "a", base64: "YQ==" }],
      close_request: [{ requestId: REQUEST_ID, outcome: "done" }],
    };
    expect(tools.map(({ name }: { name: string }) => name).sort()).toEqual(Object.keys(args).sort());
    for (const [name, calls] of Object.entries(args)) {
      for (const one of calls) answers.push((await useTool(name, one)).text);
    }
    expect(answers.join()).not.toMatch(/Hidden Employer|7654/);
  });
});
