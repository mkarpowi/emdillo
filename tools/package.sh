#!/bin/bash
# Package Emdillo using the existing Android SDK tools and the mdink signing alias.
# PLAY=1 also builds a signed Android App Bundle and derives the APK from that bundle.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_TOOL_OPTIONS="-XX:-UseContainerSupport -XX:ActiveProcessorCount=2 -Xmx640m"
T=/data/data/com.termux/files/usr
D8=${D8:-$T/share/java/d8.jar}
APKSIGNER=${APKSIGNER:-$T/share/java/apksigner.jar}
KEY=${MDINK_KEY:-$HOME/.config/mdink}
UPLOAD=${MDINK_UPLOAD_KEY:-$KEY}
PLAY=${PLAY:-0}
: "${ANDROID_JAR:?set ANDROID_JAR to the Android 13 platform android.jar}"

fail() { echo "$*" >&2; exit 1; }
[[ $PLAY == 0 || $PLAY == 1 ]] || fail "PLAY must be 0 or 1"
[[ -s $ANDROID_JAR && -s $D8 && -s $APKSIGNER ]] || fail "Check ANDROID_JAR, D8 and APKSIGNER paths"
AAPT2=$(command -v aapt2) || fail "aapt2 is required"
ALIGN=$(command -v zipalign || echo "$T/bin/zipalign")

# A missing or partially lost key must never change the identity of a release.
if [[ $PLAY == 0 && ! -e $KEY/key.p12 && ! -e $KEY/pass ]]; then
    (umask 077; mkdir -p "$KEY"; set -C
     od -An -N24 -tx1 /dev/urandom | tr -d ' \n' > "$KEY/pass"
     keytool -genkeypair -keystore "$KEY/key.p12" -storetype PKCS12 -storepass:file "$KEY/pass" \
        -alias mdink -keyalg RSA -keysize 3072 -validity 18250 -dname CN=mdink)
    echo "A new signing key is in $KEY. Back it up securely before distributing the APK."
fi
[[ -s $KEY/key.p12 && -s $KEY/pass ]] || fail "Set MDINK_KEY to an existing directory containing key.p12 and pass. No key created."

mkdir -p out
O=$(mktemp -d out/.package.XXXXXXXX)
trap 'rm -rf -- "$O"' EXIT
if [[ $PLAY == 1 ]]; then
    [[ -s $UPLOAD/key.p12 && -s $UPLOAD/pass ]] || fail "MDINK_UPLOAD_KEY must contain key.p12 and pass"
    # https://github.com/google/bundletool/releases/tag/1.18.3
    version=1.18.3
    sha=a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29
    jar=bundletool-all-$version.jar
    if [[ -n ${BUNDLETOOL:-} ]]; then
        cp "$BUNDLETOOL" "$O/$jar"
    else
        curl --proto '=https' --proto-redir '=https' -fsSL --retry 2 --max-time 180 \
            "https://github.com/google/bundletool/releases/download/$version/$jar" -o "$O/$jar"
    fi
    echo "$sha  $O/$jar" | sha256sum -c - || fail "Expected Google's unmodified $jar"
    bundletool() { java -jar "$O/$jar" "$@"; }
fi

mkdir "$O/classes" "$O/dex"
src=src/io/github/mkarpowi/mdink
if [[ $PLAY == 1 ]]; then
    # Compile an explicit allowlist. No optional integration classes in the store build.
    sources=("$src"/{Main,Access,Core,Doc,Json,Markdown}.java variants/offline/Features.java)
    python3 tools/offline.py "$O"
else
    sources=("$src"/*.java variants/full/Features.java)
    cp -R assets "$O/"
    cp variants/full/privacy.txt "$O/assets/"
    cp AndroidManifest.xml "$O/"
fi
javac -encoding UTF-8 -proc:none -source 8 -target 8 -Xlint:-options -cp "$ANDROID_JAR:libs/*" \
    -d "$O/classes" "${sources[@]}"
for lib in libs/*.jar; do unzip -qo "$lib" 'org/*' -d "$O/classes"; done
java tools/Strip.java "$O/classes"
find "$O/classes" -name '*.class' -print0 > "$O/classes.list"
mapfile -d '' -t classes < "$O/classes.list"
java -cp "$D8" com.android.tools.r8.D8 --release --min-api 33 --lib "$ANDROID_JAR" --output "$O/dex" "${classes[@]}"
"$AAPT2" compile --dir res -o "$O/res.zip"
link=(-I "$ANDROID_JAR" --manifest "$O/AndroidManifest.xml" -A "$O/assets" "$O/res.zip")
# Keep Java resources (notably CommonMark's HTML entity table) in both formats.
add_java_resources() { (cd "$O/classes"; find org -type f ! -name '*.class' | zip -q "../$1" -@); }

if [[ $PLAY == 1 ]]; then
    "$AAPT2" link --proto-format -o "$O/base.apk" "${link[@]}"
    unzip -q "$O/base.apk" -d "$O/base"
    mkdir "$O/base/manifest"
    mv "$O/base/AndroidManifest.xml" "$O/base/manifest/"
    mv "$O/dex" "$O/base/"
    add_java_resources java-res.zip
    unzip -q "$O/java-res.zip" -d "$O/base/root"
    (cd "$O/base"; zip -qr ../base.zip .)
    bundletool build-bundle --modules="$O/base.zip" --output="$O/unsigned.aab"
    key=(-keystore "$UPLOAD/key.p12" -storetype PKCS12 -storepass:file "$UPLOAD/pass")
    jarsigner "${key[@]}" -signedjar "$O/emdillo.aab" "$O/unsigned.aab" mdink
    jarsigner -verify -strict "${key[@]}" "$O/emdillo.aab" mdink
    bundletool validate --bundle="$O/emdillo.aab" > /dev/null
    bundletool build-apks --bundle="$O/emdillo.aab" --output="$O/test.apks" --mode=universal \
        --aapt2="$AAPT2" --ks="$KEY/key.p12" --ks-key-alias=mdink --ks-pass="file:$KEY/pass" --key-pass="file:$KEY/pass"
    unzip -p "$O/test.apks" universal.apk > "$O/emdillo.apk"
    bundletool dump manifest --bundle="$O/emdillo.aab" > "$O/merged.xml"
    python3 tools/verify-play.py "$O"
else
    "$AAPT2" link -0 arsc -o "$O/base.apk" "${link[@]}"
    (cd "$O/dex"; zip -q ../base.apk classes*.dex)
    add_java_resources base.apk
    "$ALIGN" -f 4 "$O/base.apk" "$O/aligned.apk"
    java -jar "$APKSIGNER" sign --ks "$KEY/key.p12" --ks-key-alias mdink --ks-pass "file:$KEY/pass" \
        --min-sdk-version 33 --v4-signing-enabled false --out "$O/emdillo.apk" "$O/aligned.apk"
fi

"$ALIGN" -c 4 "$O/emdillo.apk"
java -jar "$APKSIGNER" verify --min-sdk-version 33 "$O/emdillo.apk"
entities=org/commonmark/internal/util/entities.txt
unzip -p "$O/emdillo.apk" "$entities" | cmp - "$O/classes/$entities"
# A v4 sidecar from an older local APK must not be used with the replacement.
apk=out/emdillo.apk
if [[ $PLAY == 1 ]]; then apk=out/emdillo-play.apk; fi
rm -f "$apk.idsig"
mv "$O/emdillo.apk" "$apk"
if [[ $PLAY == 1 ]]; then
    mv "$O/emdillo.aab" out/
    sha256sum out/emdillo.aab
elif [[ -e out/emdillo.aab ]]; then
    echo "The existing out/emdillo.aab was not rebuilt. Use PLAY=1 to update it." >&2
fi
sha256sum "$apk"
