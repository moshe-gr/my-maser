#!/usr/bin/env bash
# Finds a JDK 17+ and the Android SDK for Gradle, without installing anything.
# Prints export lines on stdout (messages go to stderr), so it works from bash or zsh:
#   eval "$(bash .claude/skills/my-maser-code-review/scripts/android_env.sh)" && ./gradlew ...
# Sets JAVA_HOME, ANDROID_HOME, ANDROID_SDK_ROOT, PATH and MYMASER_ENV_STATUS ("ok" or a reason).
# Run Gradle in the same command: environment variables don't carry over to the next shell call.

_mm_java_major() {  # prints the major version of the java at $1/bin/java, or nothing
  local v
  v="$("$1/bin/java" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')" || return
  [[ "$v" == 1.* ]] && v="${v#1.}"
  echo "${v%%.*}"
}

_mm_find_jdk() {
  local candidates=()
  [[ -n "${JAVA_HOME:-}" ]] && candidates+=("$JAVA_HOME")
  candidates+=(
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    "/Applications/Android Studio Preview.app/Contents/jbr/Contents/Home"
    "$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    "/opt/android-studio/jbr" "$HOME/android-studio/jbr" "/snap/android-studio/current/jbr"
  )
  if [[ -x /usr/libexec/java_home ]]; then
    local jh; jh="$(/usr/libexec/java_home -v 17+ 2>/dev/null || true)"; [[ -n "$jh" ]] && candidates+=("$jh")
  fi
  if command -v java >/dev/null 2>&1; then
    local j; j="$(readlink -f "$(command -v java)" 2>/dev/null || command -v java)"
    candidates+=("$(dirname "$(dirname "$j")")")
  fi
  local c major
  for c in "${candidates[@]}"; do
    [[ -x "$c/bin/java" ]] || continue
    major="$(_mm_java_major "$c")"
    [[ "$major" =~ ^[0-9]+$ && "$major" -ge 17 ]] && { echo "$c"; return 0; }
  done
  return 1
}

_mm_find_sdk() {
  local repo sdk_dir=""
  repo="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
  if [[ -f "$repo/local.properties" ]]; then
    sdk_dir="$(sed -n 's/^sdk\.dir=//p' "$repo/local.properties" | tail -n1 | sed 's/\\:/:/g; s/\\\\/\//g')"
  fi
  local c
  for c in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$sdk_dir" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "/opt/android-sdk"; do
    [[ -n "$c" && -d "$c/platforms" ]] && { echo "$c"; return 0; }
  done
  return 1
}

status="ok"
if jdk="$(_mm_find_jdk)"; then
  echo "JDK: $jdk (java $(_mm_java_major "$jdk"))" >&2
  printf 'export JAVA_HOME=%q\n' "$jdk"
  printf 'export PATH=%q:"$PATH"\n' "$jdk/bin"
else
  status="no JDK 17+ found (set JAVA_HOME or install Android Studio)"
fi

if sdk="$(_mm_find_sdk)"; then
  echo "Android SDK: $sdk" >&2
  printf 'export ANDROID_HOME=%q ANDROID_SDK_ROOT=%q\n' "$sdk" "$sdk"
  printf 'export PATH=%q:%q:"$PATH"\n' "$sdk/cmdline-tools/latest/bin" "$sdk/platform-tools"
  shopt -s nullglob
  platforms=("$sdk"/platforms/android-37*)
  [[ ${#platforms[@]} -gt 0 ]] || echo "Note: SDK platform 37 not found; install it in Android Studio's SDK Manager (compileSdk 37)." >&2
elif [[ "$status" == "ok" ]]; then
  status="no Android SDK found (ANDROID_HOME, local.properties sdk.dir, ~/Library/Android/sdk, ~/Android/Sdk)"
fi

[[ "$status" != "ok" ]] && echo "Toolchain unavailable: $status" >&2
printf 'export MYMASER_ENV_STATUS=%q\n' "$status"
