# Toolchain discovery. Source from the repo root. Override JAVA_HOME / ANDROID_HOME as needed.
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
if [ -z "${JAVA_HOME:-}" ]; then
    for c in "$HOME"/tools/jdk-17*; do [ -x "$c/bin/javac" ] && JAVA_HOME="$c"; done
fi
[ -n "${JAVA_HOME:-}" ] && export PATH="$JAVA_HOME/bin:$PATH"
tools="${BUILD_TOOLS_DIR:-$(ls -d "$sdk"/build-tools/* 2>/dev/null | sort -V | tail -1)}"
platform="${ANDROID_JAR:-$sdk/platforms/android-19/android.jar}"
orgjson="${ORG_JSON_JAR:-$HOME/.cache/cherrise/org.json.jar}"   # test-only dependency (Android ships org.json)
