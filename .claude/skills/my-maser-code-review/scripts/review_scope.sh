#!/usr/bin/env bash
# Prints the scope of a My Maser code review: base, diff command, files in scope, totals.
#
# Usage (from anywhere inside the repo):
#   review_scope.sh                       uncommitted + staged + unpushed commits + untracked files
#   review_scope.sh --base <ref>          everything since the merge-base with <ref> (e.g. origin/main)
#   review_scope.sh --range A..B          a commit range (a single sha means sha^..sha)
#   review_scope.sh --full                every source file (full audit, no diff)
#   review_scope.sh [mode] -- <paths...>  narrow any mode to paths
set -eo pipefail   # no -u: macOS's bash 3.2 treats empty arrays as unset

mode="changes"
base_ref=""
range=""
paths=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --base) mode="base"; base_ref="${2:-origin/main}"; shift 2 ;;
    --range) mode="range"; range="$2"; shift 2 ;;
    --full) mode="full"; shift ;;
    --) shift; paths=("$@"); break ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

repo="$(git rev-parse --show-toplevel)"
cd "$repo"

# Not human-authored or not app code: build output, IDE/tool state, binaries, this skill itself.
EXCLUDE='(^|/)build/|^app/src/main/assets/licenses/|^\.gradle/|^\.idea/|^\.kotlin/|^\.claude/|(^|/)local\.properties$|\.(png|jpg|jpeg|webp|gif|ttf|otf|jar|aar|so|keystore|jks|apk|aab)$|gradle-wrapper\.jar$'
SCHEMA='^app/schemas/'

first_existing() { for r in "$@"; do git rev-parse --verify -q "$r^{commit}" >/dev/null && { echo "$r"; return; }; done; }

branch="$(git rev-parse --abbrev-ref HEAD)"
default_remote_branch="$(first_existing origin/main origin/master main master || true)"

base=""
diff_cmd=""
case "$mode" in
  changes)
    upstream="$(git rev-parse --abbrev-ref --symbolic-full-name '@{u}' 2>/dev/null || true)"
    [[ -z "$upstream" ]] && upstream="$(first_existing "origin/$branch" "$default_remote_branch" || true)"
    if [[ -n "$upstream" ]]; then base="$(git merge-base HEAD "$upstream")"; else base="HEAD"; fi
    diff_cmd="git diff $base"            # working tree vs base: unpushed + staged + unstaged
    ;;
  base)
    git rev-parse --verify -q "$base_ref^{commit}" >/dev/null || { echo "Unknown ref: $base_ref" >&2; exit 2; }
    base="$(git merge-base HEAD "$base_ref")"
    diff_cmd="git diff $base"
    ;;
  range)
    [[ "$range" != *..* ]] && range="${range}^..${range}"
    from="${range%%..*}"; to="${range##*..}"
    base="$(git rev-parse "$from")"
    diff_cmd="git diff $base $(git rev-parse "$to")"
    ;;
  full)
    base="none (full audit)"
    diff_cmd="(none — read whole files)"
    ;;
esac

declare -a rows=() untracked=() deleted=() schemas=() skipped=()
added_total=0; removed_total=0

keep_path() {
  local p="$1"
  if [[ ${#paths[@]} -gt 0 ]]; then
    local ok=0
    for f in "${paths[@]}"; do [[ "$p" == "$f" || "$p" == "${f%/}/"* ]] && ok=1; done
    [[ $ok -eq 1 ]] || return 1
  fi
  return 0
}

if [[ "$mode" == "full" ]]; then
  while IFS= read -r p; do
    keep_path "$p" || continue
    if [[ "$p" =~ $EXCLUDE ]]; then continue; fi
    if [[ "$p" =~ $SCHEMA ]]; then schemas+=("$p"); continue; fi
    n=$(wc -l < "$p" | tr -d ' ')
    rows+=("F  $p  ($n lines)"); added_total=$((added_total + n))
  done < <(git ls-files app/src app/build.gradle.kts app/proguard-rules.pro app/lint.xml app/schemas \
             build.gradle.kts settings.gradle.kts gradle.properties gradle/libs.versions.toml)
else
  # shellcheck disable=SC2086
  while IFS=$'\t' read -r status p1 p2; do
    p="${p2:-$p1}"
    keep_path "$p" || continue
    if [[ "$p" =~ $EXCLUDE ]]; then skipped+=("$p"); continue; fi
    if [[ "$p" =~ $SCHEMA ]]; then schemas+=("${status:0:1} $p"); continue; fi
    if [[ "${status:0:1}" == "D" ]]; then deleted+=("$p"); continue; fi
    # For a rename, diff the pair with rename detection so a pure move counts as +0 -0.
    pair="\"$p\""; [[ -n "$p2" ]] && pair="\"$p1\" \"$p2\""
    read -r a r _ < <(eval "$diff_cmd -M --numstat -- $pair" | tail -n1) || true
    read -r aw rw _ < <(eval "$diff_cmd -M -w --numstat -- $pair" | tail -n1) || true
    if [[ "${aw:-0}" == "0" && "${rw:-0}" == "0" ]]; then
      case "${status:0:1}" in
        M) skipped+=("$p (whitespace only)"); continue ;;
        R) skipped+=("$p (pure rename from $p1 — check references only)"); continue ;;
      esac
    fi
    [[ "$a" =~ ^[0-9]+$ ]] && added_total=$((added_total + a))
    [[ "$r" =~ ^[0-9]+$ ]] && removed_total=$((removed_total + r))
    label="${status:0:1}"; [[ -n "$p2" ]] && label="R ($p1 →)"
    rows+=("$label  $p  +${a:-?} -${r:-?}")
  done < <(eval "$diff_cmd --name-status -M")

  if [[ "$mode" != "range" ]]; then
    while IFS= read -r p; do
      [[ -z "$p" ]] && continue
      keep_path "$p" || continue
      if [[ "$p" =~ $EXCLUDE ]]; then skipped+=("$p (untracked)"); continue; fi
      n=$(wc -l < "$p" 2>/dev/null | tr -d ' ' || echo 0)
      untracked+=("$p  ($n lines)"); added_total=$((added_total + n))
    done < <(git ls-files --others --exclude-standard)
  fi
fi

echo "REPO: $repo"
echo "BRANCH: $branch"
echo "MODE: $mode"
echo "BASE: $base"
echo "DIFF_CMD: $diff_cmd"
[[ ${#paths[@]} -gt 0 ]] && echo "NARROWED TO: ${paths[*]}"
echo

total=$(( ${#rows[@]} + ${#untracked[@]} ))
if [[ $total -eq 0 && ${#deleted[@]} -eq 0 && ${#schemas[@]} -eq 0 ]]; then
  echo "NO CHANGES"
  if [[ "$mode" == "changes" && -n "$default_remote_branch" ]]; then
    ahead="$(git rev-list --count "$default_remote_branch..HEAD" 2>/dev/null || echo 0)"
    dirty="$(git status --porcelain | wc -l | tr -d ' ')"
    if [[ "$ahead" -gt 0 && "$dirty" -eq 0 ]]; then
      echo "HINT: no local changes, but $branch is $ahead commit(s) ahead of $default_remote_branch — rerun with --base $default_remote_branch to review the branch."
    fi
  fi
  [[ ${#skipped[@]} -gt 0 ]] && { echo; echo "SKIPPED (${#skipped[@]}):"; printf '  %s\n' "${skipped[@]}"; }
  exit 0
fi

if [[ ${#rows[@]} -gt 0 ]]; then
  echo "FILES IN SCOPE (${#rows[@]}):"; printf '  %s\n' "${rows[@]}"; echo
fi
if [[ ${#untracked[@]} -gt 0 ]]; then
  echo "UNTRACKED — read in full, no diff (${#untracked[@]}):"; printf '  %s\n' "${untracked[@]}"; echo
fi
if [[ ${#deleted[@]} -gt 0 ]]; then
  echo "DELETED — check for dangling references (${#deleted[@]}):"; printf '  %s\n' "${deleted[@]}"; echo
fi
if [[ ${#schemas[@]} -gt 0 ]]; then
  echo "ROOM SCHEMAS — generated, for the room category only (${#schemas[@]}):"; printf '  %s\n' "${schemas[@]}"; echo
fi
if [[ ${#skipped[@]} -gt 0 ]]; then
  echo "SKIPPED — not reviewed (${#skipped[@]}):"; printf '  %s\n' "${skipped[@]}"; echo
fi
if [[ "$mode" == "full" ]]; then
  echo "TOTAL: files=$total lines=$added_total"
else
  echo "TOTAL: files=$total +$added_total -$removed_total"
fi
