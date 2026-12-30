/** What every answer has in common: nothing on the way may keep it. */
const HEADERS = { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" };

export const answer = (status: number, value: unknown, headers?: Record<string, string>) =>
  Response.json(value, { status, headers: { ...HEADERS, ...headers } });

export const answerBytes = (bytes: ReadableStream | Uint8Array<ArrayBuffer>) =>
  new Response(bytes, { headers: { ...HEADERS, "Content-Type": "application/octet-stream" } });

/** Ends a request with an error [code] for the one who sent it. */
export class Refusal extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
  ) {
    super(code);
  }
}

/** The body after [head], unless it's more than [limit] by itself, whatever its headers say. */
export async function readAtMost(
  request: Request,
  limit: number,
  head: Uint8Array = new Uint8Array(0),
): Promise<Uint8Array<ArrayBuffer>> {
  const parts: Uint8Array[] = [];
  let size = 0;
  for await (const part of request.body ?? []) {
    size += part.length;
    if (size > limit) throw new Refusal(413, "too-big");
    parts.push(part);
  }
  const all = new Uint8Array(head.length + size);
  all.set(head);
  let at = head.length;
  for (const part of parts) {
    all.set(part, at);
    at += part.length;
  }
  return all;
}
