#!/bin/bash
# Builds build/gen5w-<version>.apk, signed with a local debug key (created on first run).
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/env.sh
module="${1:-app}"          # app (Gen5W Dash) or quietstart
[ -r "$platform" ] || { echo "Missing $platform (sdkmanager \"platforms;android-19\")" >&2; exit 1; }
command -v javac >/dev/null || { echo "Need a JDK 17 (set JAVA_HOME)" >&2; exit 1; }
work=build/work; rm -rf "$work"; mkdir -p "$work/gen" "$work/classes" "$work/dex" "$work/lambda"
manifest=$module/src/main/AndroidManifest.xml

"$tools/aapt2" compile --dir $module/src/main/res -o "$work/res.zip"
"$tools/aapt2" link -I "$platform" --manifest "$manifest" --java "$work/gen" $( [ -d $module/src/main/assets ] && echo "-A $module/src/main/assets" ) -o "$work/base.apk" "$work/res.zip"

# android.jar 19 has no lambda bootstraps; borrow them from the JDK at compile time only (d8 desugars).
(cd "$work/lambda" && jar xf "$JAVA_HOME/jmods/java.base.jmod" classes/java/lang/invoke/ 2>/dev/null || true)
jar cf "$work/lambda.jar" -C "$work/lambda/classes" java/lang/invoke 2>/dev/null || true
find $module/src/main/java "$work/gen" -name '*.java' | LC_ALL=C sort > "$work/sources"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$platform:$work/lambda.jar" \
    -classpath "$platform" -d "$work/classes" "@$work/sources"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api 19 --lib "$platform" --output "$work/dex" "$work/classes.jar"

cp "$work/base.apk" "$work/unsigned.apk"
python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1],'a',zipfile.ZIP_DEFLATED).write(sys.argv[2],'classes.dex')" "$work/unsigned.apk" "$work/dex/classes.dex"
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
ks="${GEN5W_KEYSTORE:-$HOME/.config/gen5w/debug.keystore}"
if [ ! -f "$ks" ]; then
    mkdir -p "$(dirname "$ks")"
    keytool -genkeypair -keystore "$ks" -storepass gen5wdash -keypass gen5wdash -alias gen5w -keyalg RSA -keysize 2048 \
        -validity 36500 -dname "CN=gen5w" >/dev/null 2>&1
fi
version="$("$tools/aapt2" dump badging "$work/aligned.apk" | sed -n "s/^package: .*versionName='\([0-9.]*\)'.*/\1/p")"
if [ "$module" = app ]; then out="build/gen5w-$version.apk"; else out="build/$module-$version.apk"; fi
"$tools/apksigner" sign --ks "$ks" --ks-pass pass:gen5wdash --key-pass pass:gen5wdash --min-sdk-version 19 \
    --v1-signing-enabled true --v2-signing-enabled false --out "$out" "$work/aligned.apk"
"$tools/apksigner" verify "$out"
rm -rf "$work"
echo "$out"
