/**
 * Encrypts what arrives so that only the phone can open it: with a key made for that one item, by
 * ECDH between a new P-256 key and the phone's. The private half of the new key is dropped at once,
 * so the mailbox can't open what it holds either.
 *
 * Sealed: the new public key (65 bytes, uncompressed), then the AES-256-GCM ciphertext and its tag.
 */
const P256 = { name: "ECDH", namedCurve: "P-256" };
const INFO = "my-maser mailbox v1";
const KEY_BYTES = 32;
const NONCE_BYTES = 12;
export const PUBLIC_KEY_BYTES = 65;

export type Kind = "document" | "file";

/** What an item is sealed as. The phone refuses to open one as anything else. */
export type Envelope = { id: string; batchId: string; at: number; kind: Kind };

const utf8 = (text: string) => new TextEncoder().encode(text);
const boundTo = ({ id, batchId, at, kind }: Envelope) => utf8(["my-maser", 1, kind, id, batchId, at].join("|"));

/** Throws unless it's a real point on the curve. */
export const readPublicKey = (raw: Uint8Array<ArrayBuffer>) => crypto.subtle.importKey("raw", raw, P256, false, []);

export async function seal(
  plain: Uint8Array<ArrayBuffer>,
  envelope: Envelope,
  phone: Uint8Array<ArrayBuffer>,
): Promise<Uint8Array<ArrayBuffer>> {
  const own = (await crypto.subtle.generateKey(P256, false, ["deriveBits"])) as CryptoKeyPair;
  const ownPublic = new Uint8Array((await crypto.subtle.exportKey("raw", own.publicKey)) as ArrayBuffer);
  const shared = await crypto.subtle.deriveBits(
    { name: "ECDH", public: await readPublicKey(phone) } as SubtleCryptoDeriveKeyAlgorithm,
    own.privateKey,
    256,
  );
  const secret = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveBits"]);
  const salt = new Uint8Array([...ownPublic, ...phone]);
  const derived = new Uint8Array(
    await crypto.subtle.deriveBits(
      { name: "HKDF", hash: "SHA-256", salt, info: utf8(INFO) },
      secret,
      (KEY_BYTES + NONCE_BYTES) * 8,
    ),
  );
  const key = await crypto.subtle.importKey("raw", derived.slice(0, KEY_BYTES), "AES-GCM", false, ["encrypt"]);
  const cipher = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: derived.slice(KEY_BYTES), additionalData: boundTo(envelope) },
    key,
    plain,
  );
  const sealed = new Uint8Array(PUBLIC_KEY_BYTES + cipher.byteLength);
  sealed.set(ownPublic);
  sealed.set(new Uint8Array(cipher), PUBLIC_KEY_BYTES);
  return sealed;
}
