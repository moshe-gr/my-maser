# Source me: finds a JDK 17+ and the Android SDK for Gradle, without installing anything.
# Sets JAVA_HOME, ANDROID_HOME, ANDROID_SDK_ROOT, PATH and MYMASER_ENV_STATUS ("ok" or a reason).
#   source .claude/skills/my-maser-code-review/scripts/android_env.sh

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

MYMASER_ENV_STATUS="ok"
if _mm_jdk="$(_mm_find_jdk)"; then
  export JAVA_HOME="$_mm_jdk"
  export PATH="$JAVA_HOME/bin:$PATH"
  echo "JDK: $JAVA_HOME (java $(_mm_java_major "$JAVA_HOME"))"
else
  MYMASER_ENV_STATUS="no JDK 17+ found (set JAVA_HOME or install Android Studio)"
fi

if _mm_sdk="$(_mm_find_sdk)"; then
  export ANDROID_HOME="$_mm_sdk" ANDROID_SDK_ROOT="$_mm_sdk"
  export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
  echo "Android SDK: $ANDROID_HOME"
  [[ -d "$ANDROID_HOME/platforms/android-37" || -n "$(ls -d "$ANDROID_HOME"/platforms/android-37* 2>/dev/null)" ]] \
    || echo "Note: SDK platform 37 not found; Gradle may fail to configure (compileSdk 37)."
elif [[ "$MYMASER_ENV_STATUS" == "ok" ]]; then
  MYMASER_ENV_STATUS="no Android SDK found (ANDROID_HOME, local.properties sdk.dir, ~/Library/Android/sdk, ~/Android/Sdk)"
fi

export MYMASER_ENV_STATUS
[[ "$MYMASER_ENV_STATUS" != "ok" ]] && echo "Toolchain unavailable: $MYMASER_ENV_STATUS"
unset -f _mm_java_major _mm_find_jdk _mm_find_sdk
unset _mm_jdk _mm_sdk
true
