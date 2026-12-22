#!/usr/bin/env bash
# Builds dist/gen5w.regionkit.zip. Needs: JDK, aapt, dalvik-exchange, zipalign, apksigner, android.jar (API 19+).
set -euo pipefail
cd "$(dirname "$0")"
JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
B=build
rm -rf "$B" dist && mkdir -p "$B/gen" "$B/classes" "$B/pkg/app" dist
aapt package -f -m -M app/AndroidManifest.xml -S app/res -I "$JAR" -J "$B/gen" -F "$B/res.apk"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR" -d "$B/classes" \
    $(find app/src "$B/gen" -name '*.java')
# javac 18+ calls Object methods on interface types as interface methods, which Android 4.4 cannot
# resolve (NoSuchMethodError at run time). Fail the build instead.
if javap -c -p $(find "$B/classes" -name '*.class') \
        | grep -E 'InterfaceMethod .*\.(toString|getClass|wait|notify|notifyAll):\('; then
    echo "error: use String.valueOf(x) instead of x.toString() on an interface type" >&2
    exit 1
fi
dalvik-exchange --dex --output="$B/classes.dex" "$B/classes"
cp "$B/res.apk" "$B/unsigned.apk"
(cd "$B" && zip -qj unsigned.apk classes.dex)
zipalign -f 4 "$B/unsigned.apk" "$B/aligned.apk"
KS=${KEYSTORE:-signing.keystore}
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias regionkit \
    -keyalg RSA -keysize 2048 -validity 10000 -dname CN=gen5w-regionkit 2>/dev/null
apksigner sign --ks "$KS" --ks-pass pass:android --min-sdk-version 19 --v4-signing-enabled false --out "$B/pkg/app/RegionKit.apk" "$B/aligned.apk"
cp package/NEMESIS.data "$B/pkg/"
(cd "$B/pkg" && zip -qr ../../dist/gen5w.regionkit.zip NEMESIS.data app)
echo "wrote dist/gen5w.regionkit.zip"
