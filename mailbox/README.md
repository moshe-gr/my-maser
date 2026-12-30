# My Maser's mailbox

A small server **of your own** between Muse and the My Maser app. Muse leaves documents here, the app
collects them, and you review them on your phone. It runs on Cloudflare, and nobody else shares it.

**Not to be used yet:** the app can't connect to it so far. `../mailbox-trial` shows what Muse can do.

## Who can do what

| | Can | Can't |
|---|---|---|
| Muse's key | See the format and open requests, send documents and files, close a request | Read, change or delete anything that was sent |
| The app's key | Collect and delete what waits, ask, replace Muse's key, wipe the mailbox | Open what it collects without the phone's own key |
| The setup code | Make the mailbox a phone's, once | Anything after that |

What arrives is checked and encrypted for the phone at once. Only ids, times, sizes and the requests
themselves can be read here. Nothing is logged but an error's kind.

Limits: 20 documents a call, 1 MB a document, 14 MB a file, 200 items or 100 MB waiting, 300 items a
day. What isn't collected is deleted after 14 days, and a request after 30.

## The format

`format/format.schema.json` defines it, and `examples/` shows it. Some rules a schema can't express are in
`src/check.ts`, such as that a statement has to add up. A change to the format needs all three, and the
app's own check.

## The app's side

Every call has `Authorization: Bearer <the app's key>`, but for the claim. Bytes are in base64. An error
is `{"error": "code"}`.

| Call | Does |
|---|---|
| `POST /app/claim` | `{setupCode, publicKey, appKeyHash, museKeyHash}`: a P-256 point, uncompressed, and SHA-256 hashes of the keys as text |
| `GET /app/waiting` | `{items: [{id, batchId, at, kind, bytes, requestId}], requests: [{id, types, from, to, name, isForFile, at, received, outcome}]}` |
| `GET /app/items/{id}` | The sealed bytes |
| `DELETE /app/items/{id}` | Deletes it |
| `PUT /app/requests/{id}` | `{types, from?, to?, name?, isForFile}`, with an id that the app makes up (a UUID) |
| `DELETE /app/requests/{id}` | Cancels it |
| `PUT /app/muse-key` | `{museKeyHash}`: the old key stops working |
| `DELETE /app/claim` | Disconnects and deletes everything. Another claim needs a new setup code |

**A sealed item** is a new P-256 public key (65 bytes), then AES-256-GCM ciphertext with its tag. The key
(32 bytes) and nonce (12) come from HKDF-SHA256 over the ECDH secret, with the new public key and the
phone's as salt and `my-maser mailbox v1` as info. It's bound to `my-maser|1|kind|id|batchId|at`. Inside a
`document` is `{"format": "my-maser", "version": 1, "document": {…}}`. Inside a `file` is a line of JSON
with its name, then its bytes.

## Working on it

With Node.js 22 or later:

```bash
npm ci
npm run check
npm test
```
