# My Maser's mailbox

A small server **of your own** between Muse and the My Maser app. Muse leaves documents here, the app
collects them, and you review them on your phone. It runs on Cloudflare, and nobody else shares it.

## Setting it up

You need Muse, a free Cloudflare account, and a free GitHub or GitLab account. Cloudflare puts a copy of
this folder in a repository of yours there, and builds the mailbox from it. Whoever can change that
repository can change your mailbox, so keep it yours alone. It takes about ten minutes, once.

1. In the app: **Settings → Muse → Connect Muse**. It shows a setup code. Copy it.
2. Tap **Open Cloudflare**. Sign in, paste the code where it asks for `SETUP_CODE`, and deploy.
3. Copy the address that Cloudflare gives, which ends in `workers.dev`, into the app and tap **Connect**. The
   code stops working at once.
4. Copy the message the app shows, and send it to Muse in its chat.
5. When Muse opens its secure prompt, paste the key there. **Never paste it in the chat.**

Then ask for something under **Finances → From Muse → Ask Muse**, and tell Muse "check My Maser". What it
sends waits under **From Muse**. Nothing is saved before you say so.

**If something goes wrong**

- *Muse's key may be known to someone:* tap **New key for Muse**. The old one stops working at once.
- *A new or lost phone:* in Cloudflare open the Worker, then **Settings → Variables and Secrets**, and set
  `SETUP_CODE` to the code the new phone shows. Connecting it deletes whatever waited for the old one.
- *You don't want it any more:* disconnect in the app, then delete the Worker in Cloudflare, and the
  repository that was made for it.

**Updating it.** Your repository is a copy, so it doesn't change when this folder does. To update it,
replace its files with this folder's, but leave the name in its `wrangler.jsonc` as it is. Cloudflare then
builds it again. What waits stays, and so do the keys.

**Who sees what.** Meta sees all that you give Muse, and what you ask for. Cloudflare handles each document
for a moment while it's encrypted. A bank file that you already have stays more private if you import it in
Finances yourself.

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
is `{"error": "code"}`: `failed` with 503 if the mailbox itself couldn't do it, so it's worth another try.

| Call | Does |
|---|---|
| `POST /app/claim` | `{setupCode, publicKey, appKeyHash, museKeyHash}`: a P-256 point, uncompressed, and SHA-256 hashes of the keys as text. The answer is `{claimed: "my-maser"}`, by which the app knows a mailbox |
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
