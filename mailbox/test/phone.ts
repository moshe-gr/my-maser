/** Stands in for the app and for Muse, and opens what's sealed the way the phone does. */
import { exports } from "cloudflare:workers";
import type { Envelope } from "../src/seal";

export const URL_BASE = "https://mailbox.example";
export const SETUP_CODE = "testt-estte-sttes-ttest-testt-e";
export const APP_KEY = "a".repeat(43);
export const MUSE_KEY = "m".repeat(43);

export type Item = Envelope & { bytes: number; requestId: string | null };
export type Waiting = {
  items: Item[];
  requests: { id: string; types: string[]; received: number; outcome: string | null }[];
};

const utf8 = (text: string) => new TextEncoder().encode(text);
export const base64 = (bytes: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(bytes)));
export const hashOf = async (key: string) => base64(await crypto.subtle.digest("SHA-256", utf8(key)));

export function call(method: string, path: string, key?: string, body?: unknown, headers?: Record<string, string>) {
  const isRaw = body === undefined || body instanceof Uint8Array;
  return exports.default.fetch(
    new Request(URL_BASE + path, {
      method,
      headers: { ...(key ? { Authorization: `Bearer ${key}` } : {}), ...headers },
      body: isRaw ? (body as Uint8Array<ArrayBuffer> | undefined) : JSON.stringify(body),
    }),
  );
}

/** A call whose body comes as the test sends it, and what to send it by. */
export function slowCall(method: string, path: string, key: string) {
  const { readable, writable } = new TransformStream<Uint8Array, Uint8Array>();
  const headers = { Authorization: `Bearer ${key}` };
  const response = exports.default.fetch(new Request(URL_BASE + path, { method, headers, body: readable }));
  const writer = writable.getWriter();
  const send = (text: string) => writer.write(utf8(text));
  return { response, send, end: () => writer.close() };
}

export class Phone {
  private constructor(
    private readonly keys: CryptoKeyPair,
    readonly publicKey: Uint8Array,
  ) {}

  static async create(): Promise<Phone> {
    const pair = { name: "ECDH", namedCurve: "P-256" };
    const keys = (await crypto.subtle.generateKey(pair, true, ["deriveBits"])) as CryptoKeyPair;
    return new Phone(keys, new Uint8Array((await crypto.subtle.exportKey("raw", keys.publicKey)) as ArrayBuffer));
  }

  /** The one in examples/sealed.json, which the app's tests open too. */
  static async of(publicKey: string, privateKey: string): Promise<Phone> {
    const bytes = (text: string) => Uint8Array.from(atob(text), (char) => char.charCodeAt(0));
    const pair = { name: "ECDH", namedCurve: "P-256" };
    const own = await crypto.subtle.importKey("pkcs8", bytes(privateKey), pair, false, ["deriveBits"]);
    return new Phone({ privateKey: own } as CryptoKeyPair, bytes(publicKey));
  }

  async claim(setupCode = SETUP_CODE, appKey = APP_KEY, museKey = MUSE_KEY): Promise<Response> {
    return call("POST", "/app/claim", undefined, {
      setupCode,
      publicKey: base64(this.publicKey),
      appKeyHash: await hashOf(appKey),
      museKeyHash: await hashOf(museKey),
    });
  }

  async open(sealed: Uint8Array<ArrayBuffer>, { id, batchId, at, kind }: Envelope): Promise<Uint8Array> {
    const theirs = sealed.slice(0, 65);
    const other = await crypto.subtle.importKey("raw", theirs, { name: "ECDH", namedCurve: "P-256" }, false, []);
    const algorithm = { name: "ECDH", public: other } as unknown as SubtleCryptoDeriveKeyAlgorithm;
    const shared = await crypto.subtle.deriveBits(algorithm, this.keys.privateKey, 256);
    const secret = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveBits"]);
    const salt = new Uint8Array([...theirs, ...this.publicKey]);
    const info = utf8("my-maser mailbox v1");
    const derived = await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info }, secret, 352);
    const key = await crypto.subtle.importKey("raw", derived.slice(0, 32), "AES-GCM", false, ["decrypt"]);
    const additionalData = utf8(`my-maser|1|${kind}|${id}|${batchId}|${at}`);
    const iv = derived.slice(32);
    return new Uint8Array(await crypto.subtle.decrypt({ name: "AES-GCM", iv, additionalData }, key, sealed.slice(65)));
  }

  async download(item: Item): Promise<Uint8Array<ArrayBuffer>> {
    return new Uint8Array(await (await call("GET", `/app/items/${item.id}`, APP_KEY)).arrayBuffer());
  }

  async read(item: Item): Promise<unknown> {
    return JSON.parse(new TextDecoder().decode(await this.open(await this.download(item), item)));
  }
}

export const waiting = async () => (await (await call("GET", "/app/waiting", APP_KEY)).json()) as Waiting;

let lastId = 0;
/** One MCP request, as Muse sends it. */
export async function mcp(method: string, params: object, key = MUSE_KEY): Promise<any> {
  const meta = { "Content-Type": "application/json", Accept: "application/json, text/event-stream" };
  const response = await call("POST", "/mcp", key, { jsonrpc: "2.0", id: ++lastId, method, params }, meta);
  const text = await response.text();
  const data = text.startsWith("{") ? text : text.split("\n").find((line) => line.startsWith("data: {"))?.slice(6);
  if (!data) throw new Error(`No answer: ${response.status} ${text}`);
  return JSON.parse(data);
}

export async function useTool(name: string, args: object): Promise<{ text: string; value: any; isError: boolean }> {
  const { result, error } = await mcp("tools/call", { name, arguments: args });
  if (error) throw new Error(JSON.stringify(error));
  const { text } = result.content[0];
  return { text, value: text.startsWith("{") ? JSON.parse(text) : null, isError: result.isError === true };
}
