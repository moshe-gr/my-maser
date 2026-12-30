# Trial: can Muse use a mailbox?

A small throwaway Worker that shows what your Muse can do, before the real mailbox is built around
it. **Send it made-up data only.** It keeps when it was called and how much came, never what.

## 1. Put it on Cloudflare

You need a free Cloudflare account. First make up a key of at least 32 letters and digits, for
example with a password manager.

**With the button.** On the page that opens, paste the key as `TRIAL_KEY`. Cloudflare makes a copy
of this folder as a repository of your own.

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/moshe-gr/my-maser/tree/claude/dreamy-brown-wt0v2y/mailbox-trial)

**Or from a computer**, with Node.js 22 or later, in this folder:

```bash
npm ci
npx wrangler deploy
npx wrangler secret put TRIAL_KEY
```

Either way you get an address like `https://my-maser-trial.YOUR-NAME.workers.dev`.

## 2. Connect Muse

Paste this in Muse's chat, with your address in it. **Never put the key in the chat**: Muse should
open its secure prompt for it.

> Build a custom connector to a remote MCP server over Streamable HTTP. Its address is
> https://my-maser-trial.YOUR-NAME.workers.dev/mcp. It uses a bearer key in the Authorization
> header. Ask me for the key in your secure credential prompt, not in the chat. Then list its tools.

## 3. Try it

Send these one at a time:

1. > Use the connector's list_requests and tell me what it asks for.
2. > Make up 5 short payslips and 2 bank statements with 10 transactions each. Use invented names and
   > amounts only. Send all 7 in one submit_documents call.
3. > Do it again with 20 made-up documents in one call, then with one made-up statement of 300
   > transactions.
4. > Create a made-up PDF payslip of one page and send it with submit_file. Then create a made-up PDF of
   > about 5 MB and send it by POST to /files, using the key you have stored. Compare the SHA-256.
5. > Every hour, use the connector's list_requests by yourself, without asking me.
6. A few hours later: > Show me the connector's trial_results.

## 4. What to report

- Did the key work, or did Muse want a sign-in page?
- Did Muse ask you to approve each call? Could you allow them for good?
- Which of steps 2 to 4 failed, and what did it say? Error 1102 means Cloudflare's free plan is too
  small for it.
- Did the hourly calls in step 5 happen, going by step 6?

## 5. Delete it

In Cloudflare: Workers & Pages → `my-maser-trial` → Settings → Delete. Then remove the connector in
Muse, and the copied repository if the button made one.
