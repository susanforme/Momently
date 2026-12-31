#!/usr/bin/env bash
# Only check-key and sign receive release secrets. Never expose them to Gradle.
set +x
set -euo pipefail
umask 077

fail() { echo "Android packaging failed: $1" >&2; exit 1; }
[[ $# == 1 && ( $1 == build || $1 == sign || $1 == sign-test || $1 == check-key ) ]] || fail 'expected build, check-key, sign or sign-test'
if [[ $1 == sign || $1 == check-key ]]; then
    encoded=${ANDROID_KEYSTORE_BASE64:?}
    store_pass=${ANDROID_KEYSTORE_PASSWORD:?}
    alias_name=${ANDROID_KEY_ALIAS:?}
    key_pass=${ANDROID_KEY_PASSWORD:?}
    # Ignore line endings added by a text editor when pasting single-line secrets.
    store_pass=${store_pass%$'\n'}
    store_pass=${store_pass%$'\r'}
    key_pass=${key_pass%$'\n'}
    key_pass=${key_pass%$'\r'}
    alias_name=${alias_name%$'\n'}
    alias_name=${alias_name%$'\r'}
    [[ $alias_name != -* && $alias_name != *$'\n'* ]] || fail 'invalid key alias'
fi
unset ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD

cd "$(dirname "$0")/.."
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/momently-android.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
if [[ $1 == sign || $1 == check-key ]]; then
    printf '%s' "$encoded" | tr -d '[:space:]' | base64 --decode > "$work/keystore" || fail 'invalid ANDROID_KEYSTORE_BASE64'
    unset encoded
    if [[ $1 == check-key ]]; then
        STORE_PASS="$store_pass" KEY_PASS="$key_pass" SIGN_ALIAS="$alias_name" \
            java .github/CheckAndroidKey.java "$work/keystore"
        exit 0
    fi
fi

tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}/build-tools/36.0.0"
for tool in aapt apksigner zipalign; do
    [[ -x "$tools/$tool" ]] || fail "missing build-tools 36.0.0 ($tool)"
done
out=androidApp/build/outputs
case "${ANDROID_APKS:-split}" in
    split) variants=(arm64-v8a armeabi-v7a x86_64 x86) ;;
    universal) variants=(universal) ;;
    *) fail 'ANDROID_APKS must be split or universal' ;;
esac
universal=$out/apk/release/androidApp-release-unsigned.apk
apks=()
names=()
for abi in "${variants[@]}"; do
    if [[ $abi == universal ]]; then
        apks+=("$universal")
        names+=("Momently-android")
    else
        apks+=("$out/momently-apks/$abi.apk")
        names+=("Momently-android-$abi")
    fi
done
aab=$out/bundle/release/androidApp-release.aab
mkdir -p dist

check_apk() {
    unzip -tq "$1" >/dev/null
    "$tools/zipalign" -c -P 16 4 "$1"
    "$tools/aapt" dump badging "$1" > "$work/badging"
    grep -Fq "package: name='app.momently'" "$work/badging"
    grep -Fq "versionCode='$RELEASE_BUILD' versionName='$RELEASE_VERSION'" "$work/badging"
    python3 -B .github/check_package.py "$3" "$1"
    if grep -qx application-debuggable "$work/badging"; then
        fail 'release APK is debuggable'
    fi
    if [[ $2 == unsigned ]]; then
        if "$tools/apksigner" verify "$1" >/dev/null 2>&1; then fail 'unexpected signed input'; fi
    else
        "$tools/apksigner" verify --verbose "$1"
    fi
}

check_bundle() {
    unzip -tq "$1" >/dev/null
    python3 -B .github/check_package.py bundle "$1"
    unzip -Z1 "$1" > "$work/entries"
    grep -Fxq 'BundleConfig.pb' "$work/entries"
    grep -Fxq 'base/manifest/AndroidManifest.xml' "$work/entries"
    grep -Fxq 'base/dex/classes.dex' "$work/entries"
    if grep -Eiq '^META-INF/[^/]+\.(SF|RSA|DSA|EC)$' "$work/entries"; then
        fail 'unexpected signed bundle input'
    fi
}

if [[ $1 == build ]]; then
    [[ ${RELEASE_VERSION:-} =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 'invalid version'
    [[ ${RELEASE_BUILD:-} =~ ^[1-9][0-9]{0,9}$ && $RELEASE_BUILD -le 2100000000 ]] || fail 'invalid version code'
    ./gradlew --max-workers=2 :androidApp:assembleRelease :androidApp:bundleRelease
    check_apk "$universal" unsigned universal
    if [[ ${variants[0]} != universal ]]; then
        mkdir -p "$out/momently-apks"
        for i in "${!apks[@]}"; do
            python3 -B .github/split_apk.py "$universal" "${apks[i]}" "${variants[i]}" "$tools"
            check_apk "${apks[i]}" unsigned "${variants[i]}"
        done
    fi
    check_bundle "$aab"
    sha256sum "${apks[@]}" "$aab" > "$out/momently-signing.sha256"
    echo 'Release APKs and AAB checked. Waiting for the signing step.'
    exit 0
fi

# Neither unsigned intermediates nor key material are ever placed in dist.
sha256sum "${apks[@]}" "$aab" | cmp - "$out/momently-signing.sha256"
check_bundle "$aab"
suffix=""
if [[ $1 == sign-test ]]; then
    suffix="-test-signed"
    alias_name=momently-test
    store_pass=$(openssl rand -hex 32)
    key_pass=$store_pass
    STORE_PASS="$store_pass" keytool -genkeypair -keystore "$work/keystore" -storetype PKCS12 \
        -storepass:env STORE_PASS -alias "$alias_name" -keyalg RSA -keysize 3072 \
        -validity 10000 -dname 'CN=Momently Test, O=Momently'
    echo '::warning::Temporary Android signing key. These packages cannot update other builds.'
fi
for i in "${!apks[@]}"; do
    check_apk "${apks[i]}" unsigned "${variants[i]}"
    output="$work/${names[i]}$suffix.apk"
    STORE_PASS="$store_pass" KEY_PASS="$key_pass" "$tools/apksigner" sign \
        --ks "$work/keystore" --ks-key-alias "$alias_name" --ks-pass env:STORE_PASS --key-pass env:KEY_PASS \
        --v4-signing-enabled false --out "$output" "${apks[i]}" > "$work/apk.log" 2>&1 || fail 'APK signing'
    check_apk "$output" signed "${variants[i]}"
done
signed="$work/Momently-android$suffix"
STORE_PASS="$store_pass" KEY_PASS="$key_pass" jarsigner \
    -keystore "$work/keystore" -storepass:env STORE_PASS -keypass:env KEY_PASS \
    -signedjar "$signed.aab" "$aab" "$alias_name" > "$work/bundle.log" 2>&1 || fail 'bundle signing'
unset store_pass key_pass alias_name
unzip -tq "$signed.aab" >/dev/null
jarsigner -J-Duser.language=en -verify "$signed.aab" > "$work/verify.log"
grep -Fq 'jar verified.' "$work/verify.log" || fail 'bundle signature'
cp "$work"/*.apk "$signed.aab" dist/
echo 'Signed release APK and AAB verified.'
