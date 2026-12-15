#!/usr/bin/env python3
"""CodeRabbit-style PR review on the Gemini API free tier.

One Gemini request per run. Posts a GitHub PR review with:
  - a summary + per-file walkthrough table,
  - inline comments on changed lines (with one-click ```suggestion blocks),
  - any finding that can't be anchored to a changed line, listed in the body.

Never fails the job on API problems: it logs a warning and exits 0.
Standard library only.
"""

import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request

MAX_DIFF_CHARS = int(os.environ.get("MAX_DIFF_CHARS", "150000"))
MODEL = os.environ.get("MODEL") or "gemini-flash-latest"
REPO = os.environ["REPO"]
PR = os.environ["PR"]
SHA = os.environ["SHA"]
BASE_REF = os.environ["BASE_REF"]
GH_TOKEN = os.environ["GH_TOKEN"]
GEMINI_API_KEY = os.environ["GEMINI_API_KEY"]
CONTEXT_FILE = ".claude/skills/my-maser-code-review/reference/project-context.md"
EXCLUDES = [
    ":(exclude).idea/**",
    ":(exclude)gradle/wrapper/**",
    ":(exclude)app/schemas/**",
    ":(exclude)**/*.png",
    ":(exclude)**/*.webp",
    ":(exclude)**/*.jpg",
]

INSTRUCTIONS = """\
You are a senior Android/Kotlin code reviewer for the My Maser app, reviewing a
GitHub pull request the way CodeRabbit does. The project context below describes
the app, its architecture and house conventions.

Review ONLY the diff. Report real problems a careful senior reviewer would raise:
bugs and wrong logic (especially anything affecting the user's money totals or
stored data), crashes/ANRs, coroutine and lifecycle mistakes, Room/DataStore
migration risks, privacy or security issues, missing Hebrew/RTL handling, and
clear performance problems. Do NOT comment on formatting or style that ktlint or
Android Lint already enforce. Do not invent problems; if unsure, leave it out.
At most 12 findings, most severe first.

For every finding:
- "path" is the file path exactly as in the diff header (after "b/").
- "line" is a line number in the NEW version of the file that appears in the diff
  (an added "+" line or an unchanged context line). Prefer the most specific line.
- "start_line" is optional, only for a multi-line range ending at "line".
- "suggestion" is optional: the exact replacement code for lines start_line..line
  (or just "line"), with correct indentation, and nothing else. Leave it empty
  unless you are confident the replacement compiles and is complete.
"""

SCHEMA = {
    "type": "OBJECT",
    "properties": {
        "summary": {"type": "STRING", "description": "1-3 sentences on what the PR does."},
        "walkthrough": {
            "type": "ARRAY",
            "items": {
                "type": "OBJECT",
                "properties": {
                    "path": {"type": "STRING"},
                    "change": {"type": "STRING", "description": "One line on what changed in this file."},
                },
                "required": ["path", "change"],
            },
        },
        "findings": {
            "type": "ARRAY",
            "items": {
                "type": "OBJECT",
                "properties": {
                    "severity": {"type": "STRING", "enum": ["Critical", "Warning", "Nit"]},
                    "path": {"type": "STRING"},
                    "line": {"type": "INTEGER"},
                    "start_line": {"type": "INTEGER"},
                    "title": {"type": "STRING"},
                    "body": {"type": "STRING", "description": "What is wrong, the impact, and the fix."},
                    "suggestion": {"type": "STRING"},
                },
                "required": ["severity", "path", "line", "title", "body"],
            },
        },
    },
    "required": ["summary", "walkthrough", "findings"],
}

SEVERITY_ICON = {"Critical": "🔴", "Warning": "🟠", "Nit": "🔵"}


def warn(msg):
    print(f"::warning::{msg}")


def http(method, url, headers, payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:
            return resp.status, json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        body = e.read()
        try:
            return e.code, json.loads(body)
        except ValueError:
            return e.code, {"raw": body.decode(errors="replace")[:500]}


def github(method, path, payload=None):
    return http(method, f"https://api.github.com{path}", {
        "Authorization": f"Bearer {GH_TOKEN}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "Content-Type": "application/json",
    }, payload)


def get_diff():
    out = subprocess.run(
        ["git", "diff", "--no-color", "--unified=5", f"origin/{BASE_REF}...HEAD", "--", ".", *EXCLUDES],
        check=True, capture_output=True, text=True,
    ).stdout
    return out


def commentable_lines(diff):
    """Map path -> set of NEW-file line numbers that appear in the diff (RIGHT side)."""
    lines_by_path, path, new_line = {}, None, None
    for raw in diff.splitlines():
        if raw.startswith("+++ "):
            target = raw[4:].strip()
            path = None if target == "/dev/null" else re.sub(r"^b/", "", target)
            if path:
                lines_by_path.setdefault(path, set())
            continue
        if raw.startswith("--- ") or raw.startswith("diff --git"):
            continue
        m = re.match(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@", raw)
        if m:
            new_line = int(m.group(1))
            continue
        if path is None or new_line is None:
            continue
        if raw.startswith("+") or raw.startswith(" "):
            lines_by_path[path].add(new_line)
            new_line += 1
        # "-" lines and "\ No newline" don't advance the new-file counter
    return lines_by_path


def ask_gemini(context, diff, truncated):
    title = os.environ.get("PR_TITLE", "")
    body = os.environ.get("PR_BODY", "") or "(none)"
    note = "\n\nNOTE: the diff was truncated; review only what is shown." if truncated else ""
    payload = {
        "system_instruction": {"parts": [{"text": INSTRUCTIONS + "\n# Project context\n" + context}]},
        "contents": [{"role": "user", "parts": [{"text":
            f"PR title: {title}\n\nPR description:\n{body}{note}\n\nUnified diff:\n```diff\n{diff}\n```"}]}],
        "generationConfig": {
            "temperature": 0.2,
            "responseMimeType": "application/json",
            "responseSchema": SCHEMA,
        },
    }
    status, resp = http(
        "POST",
        f"https://generativelanguage.googleapis.com/v1beta/models/{MODEL}:generateContent",
        {"x-goog-api-key": GEMINI_API_KEY, "Content-Type": "application/json"},
        payload,
    )
    if status != 200:
        msg = (resp.get("error") or {}).get("message") or resp.get("raw") or "unknown error"
        warn(f"Gemini API returned HTTP {status}: {msg}. No review posted; this does not block the PR.")
        return None, None
    text = "".join(p.get("text", "") for p in (resp.get("candidates") or [{}])[0].get("content", {}).get("parts", []))
    try:
        return json.loads(text), resp.get("modelVersion") or MODEL
    except ValueError:
        warn("Gemini returned a response that wasn't valid JSON. No review posted.")
        return None, None


def finding_md(f, with_location):
    icon = SEVERITY_ICON.get(f.get("severity"), "⚪")
    loc = f" · `{f['path']}:{f['line']}`" if with_location else ""
    return f"{icon} **{f.get('severity', 'Note')}**{loc} — **{f.get('title', '').strip()}**\n\n{f.get('body', '').strip()}"


def main():
    diff_full = get_diff()
    if not diff_full.strip():
        print("No reviewable changes; nothing to do.")
        return
    truncated = len(diff_full) > MAX_DIFF_CHARS
    diff = diff_full[:MAX_DIFF_CHARS]
    context = open(CONTEXT_FILE, encoding="utf-8").read() if os.path.exists(CONTEXT_FILE) else ""

    review, model_used = ask_gemini(context, diff, truncated)
    if review is None:
        return

    valid = commentable_lines(diff)
    inline, unanchored = [], []
    for f in review.get("findings", []):
        path, line = f.get("path", ""), f.get("line")
        if path in valid and isinstance(line, int) and line in valid[path]:
            body = finding_md(f, with_location=False)
            comment = {"path": path, "line": line, "side": "RIGHT"}
            start = f.get("start_line")
            if isinstance(start, int) and start < line and all(n in valid[path] for n in range(start, line + 1)):
                comment.update(start_line=start, start_side="RIGHT")
            sugg = (f.get("suggestion") or "").rstrip("\n")
            if sugg.strip():
                body += f"\n\n```suggestion\n{sugg}\n```"
            comment["body"] = body
            inline.append(comment)
        else:
            unanchored.append(f)

    findings = review.get("findings", [])
    counts = {s: sum(1 for f in findings if f.get("severity") == s) for s in ("Critical", "Warning", "Nit")}
    parts = ["## 🤖 Gemini review", "", review.get("summary", "").strip(), ""]
    walk = review.get("walkthrough") or []
    if walk:
        parts += ["<details><summary><b>Walkthrough</b></summary>", "", "| File | Change |", "|---|---|"]
        for w in walk:
            change = w.get("change", "").replace("|", "\\|").replace("\n", " ").strip()
            parts.append(f"| `{w.get('path', '')}` | {change} |")
        parts += ["", "</details>", ""]
    if findings:
        parts.append(" · ".join(f"{SEVERITY_ICON[s]} {counts[s]} {s.lower()}" for s in counts if counts[s])
                     + f" · {len(inline)} inline comment(s)")
    else:
        parts.append("✅ No issues found.")
    if unanchored:
        parts += ["", "### Findings outside the changed lines", ""]
        parts += [finding_md(f, with_location=True) + "\n" for f in unanchored]
    if truncated:
        parts += ["", f"> ⚠️ The diff is over {MAX_DIFF_CHARS:,} characters, so only the first part was reviewed."]
    parts += ["", f"<sub>Commit {SHA[:7]} · {model_used} · Gemini API free tier, one request per push · "
                  f"AI review: verify before acting.</sub>"]
    body = "\n".join(parts)

    payload = {"commit_id": SHA, "event": "COMMENT", "body": body, "comments": inline}
    status, resp = github("POST", f"/repos/{REPO}/pulls/{PR}/reviews", payload)
    if status == 422 and inline:
        # A comment GitHub won't anchor: fall back to putting everything in the body.
        warn(f"GitHub rejected an inline comment ({resp.get('message')}); posting all findings in the review body.")
        extra = ["", "### Line comments", ""] + [
            finding_md({**f, "line": c["line"]}, True) + "\n"
            for c in inline for f in findings if f.get("path") == c["path"] and f.get("line") == c["line"]
        ]
        payload = {"commit_id": SHA, "event": "COMMENT", "body": body + "\n" + "\n".join(extra)}
        status, resp = github("POST", f"/repos/{REPO}/pulls/{PR}/reviews", payload)
    if status >= 300:
        warn(f"Could not post the review (HTTP {status}): {resp.get('message')}")
        return
    print(f"Posted review with {len(inline)} inline comment(s) and {len(unanchored)} in the body.")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as e:
        warn(f"git diff failed: {e.stderr.strip()[:300]}")
    except Exception as e:  # never block the PR on the reviewer itself
        warn(f"Gemini review failed: {type(e).__name__}: {e}")
        sys.exit(0)
