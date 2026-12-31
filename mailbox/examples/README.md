# Shared examples

All made up. The mailbox's tests and the app's tests both read these files, so the two can't come to
understand the format differently.

- `valid/`: every type, with only what's needed (`-minimal`) and with every field there is (`-full`).
- `invalid/`: a `document`, and the `problems` that have to be found in it, in this order. Today is
  2026-12-31 (UTC) for all of them.
- `sealed.json`: what the mailbox sealed for a phone, with that phone's keys, which are only for this.
- `sealed-file.json`: a file that it sealed for the same phone.
