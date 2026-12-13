#!/bin/bash
# Pure-JVM tests of the core (no device needed).
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/env.sh
if [ ! -r "$orgjson" ]; then
    mkdir -p "$(dirname "$orgjson")"
    curl -fsSL https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar -o "$orgjson"
fi
out=build/test-classes
rm -rf "$out"; mkdir -p "$out"
core="Series Expr Model SignalEngine DemoSource Recorder"
files=(); for c in $core; do files+=("app/src/main/java/cherrise/dash/$c.java"); done
javac -encoding UTF-8 -Xlint:-options -cp "$orgjson" -d "$out" "${files[@]}" app/src/test/java/cherrise/dash/CoreTest.java
java -cp "$out:$orgjson" cherrise.dash.CoreTest
