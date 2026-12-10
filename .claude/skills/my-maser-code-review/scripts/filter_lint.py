#!/usr/bin/env python3
"""Filter Android Lint XML reports to issues in the files under review, printed as review findings."""
from __future__ import annotations

import argparse
import os
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SEVERITY_MAP = {"Fatal": "Critical", "Error": "Critical", "Warning": "Warning",
                "Informational": "Nit", "Information": "Nit", "Ignore": None}


def norm(p: str) -> str:
    return os.path.normpath(p).replace("\\", "/")


def relative(path: str, roots: list[str]) -> str:
    p = norm(path)
    for root in roots:
        prefix = norm(root).rstrip("/") + "/"
        if p.startswith(prefix):
            return p[len(prefix):]
    return p


def in_scope(rel: str, changed: set[str]) -> bool:
    # Exact repo-relative match only: basename matching would pull in same-named files elsewhere.
    return rel in changed or any(rel.endswith("/" + c) or c.endswith("/" + rel) for c in changed)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", action="append", required=True, help="lint-results-*.xml (repeatable)")
    ap.add_argument("--changed", nargs="*", default=[], help="repo-relative paths under review")
    ap.add_argument("--changed-file", help="file with one repo-relative path per line")
    ap.add_argument("--repo-root", action="append", default=[], help="root(s) to strip (repeatable)")
    ap.add_argument("--all", action="store_true", help="ignore the file filter (full audit)")
    args = ap.parse_args()

    changed = {norm(c) for c in args.changed}
    if args.changed_file:
        text = Path(args.changed_file).read_text(encoding="utf-8")
        changed.update(norm(line.strip()) for line in text.splitlines() if line.strip())
    roots = args.repo_root or [str(Path.cwd())]

    print("## Android Lint (filtered to files under review)\n")
    if not changed and not args.all:
        print("No files given; nothing to filter.\n")
        return 0

    issues, total = [], 0
    for report_path in args.report:
        report = Path(report_path)
        if not report.is_file():
            print(f"- Report not found: `{report}`")
            continue
        try:
            root = ET.parse(report).getroot()
        except ET.ParseError as e:
            print(f"- Failed to parse `{report}`: {e}")
            continue
        for el in root.findall("issue"):
            mapped = SEVERITY_MAP.get(el.attrib.get("severity", "Warning"), "Warning")
            if mapped is None:
                continue
            total += 1
            loc = el.find("location")
            if loc is None:
                continue
            rel = relative(loc.attrib.get("file", ""), roots)
            if not args.all and not in_scope(rel, changed):
                continue
            issues.append({
                "id": el.attrib.get("id", "Unknown"), "severity": mapped,
                "lint_severity": el.attrib.get("severity", ""), "message": el.attrib.get("message", ""),
                "summary": el.attrib.get("summary", ""), "category": el.attrib.get("category", ""),
                "file": rel, "line": loc.attrib.get("line", "?"),
                "errorLine1": el.attrib.get("errorLine1", "").strip(),
            })

    issues.sort(key=lambda i: (["Critical", "Warning", "Nit"].index(i["severity"]), i["file"], i["line"]))
    print(f"- Issues in report(s): {total}")
    print(f"- Files under review: {'all' if args.all else len(changed)}")
    print(f"- Issues on files under review: {len(issues)}\n")
    if not issues:
        print("No lint issues on files under review.\n")
        return 0

    for n, issue in enumerate(issues, start=1):
        print(f"### android-lint-{n}")
        print("- category: android-lint")
        print(f"- severity: {issue['severity']} (lint {issue['lint_severity']})")
        print(f"- file: `{issue['file']}`")
        print(f"- lines: `{issue['line']}`")
        print(f"- title: Lint `{issue['id']}` — {issue['summary']}")
        print(f"- description: {issue['message']}")
        print(f"- evidence: lint category={issue['category']}; `{issue['errorLine1']}`")
        print(f"- suggested_fix: Address Lint `{issue['id']}` here (see project-context.md for house conventions).")
        print("- confidence: high\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
