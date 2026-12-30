#!/usr/bin/env bash
# Build without a keystore. Only the separate sign invocation needs release secrets.
set +x
set -euo pipefail
umask 077

fail() { echo "Android packaging failed: $1" >&2; exit 1; }
[[ $# == 1 && ( $1 == build || $1 == sign ) ]] || fail 'expected build or sign'
if [[ $1 == sign ]]; then
    encoded=${ANDROID_KEYSTORE_BASE64:?}
    store_pass=${ANDROID_KEYSTORE_PASSWORD:?}
    alias_name=${ANDROID_KEY_ALIAS:?}
    key_pass=${ANDROID_KEY_PASSWORD:?}
    [[ $alias_name != -* && $alias_name != *$'\n'* ]] || fail 'invalid key alias'
fi
unset ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD

cd "$(dirname "$0")/.."
tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}/build-tools/36.0.0"
for tool in aapt apksigner zipalign; do
    [[ -x "$tools/$tool" ]] || fail "missing build-tools 36.0.0 ($tool)"
done
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/momently-android.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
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
debug=$out/apk/debug/androidApp-debug.apk
mkdir -p dist

check_apk() {
    unzip -tq "$1" >/dev/null
    "$tools/zipalign" -c -P 16 4 "$1"
    "$tools/aapt" dump badging "$1" > "$work/badging"
    grep -Fq "package: name='app.momently'" "$work/badging"
    grep -Fq "versionCode='$RELEASE_BUILD' versionName='$RELEASE_VERSION'" "$work/badging"
    python3 -B .github/check_package.py "$3" "$1"
    if [[ $2 == debug ]]; then
        grep -qx application-debuggable "$work/badging"
    elif grep -qx application-debuggable "$work/badging"; then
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
    tasks=(:androidApp:assembleRelease :androidApp:bundleRelease)
    case "${ANDROID_SIGNING:-false}" in
        true) ;;
        false)
            # A single installable debug build works on phones and emulators.
            tasks+=(:androidApp:assembleDebug)
            ;;
        *) fail 'ANDROID_SIGNING must be true or false' ;;
    esac
    ./gradlew --max-workers=2 "${tasks[@]}"
    if [[ ${ANDROID_SIGNING:-false} == false ]]; then check_apk "$debug" debug universal; fi
    check_apk "$universal" unsigned universal
    if [[ ${variants[0]} != universal ]]; then
        mkdir -p "$out/momently-apks"
        for i in "${!apks[@]}"; do
            python3 -B .github/split_apk.py "$universal" "${apks[i]}" "${variants[i]}" "$tools"
            check_apk "${apks[i]}" unsigned "${variants[i]}"
        done
    fi
    check_bundle "$aab"
    if [[ ${ANDROID_SIGNING:-false} == true ]]; then
        sha256sum "${apks[@]}" "$aab" > "$out/momently-signing.sha256"
        echo 'Release APKs and AAB checked. Waiting for the signing step.'
        exit 0
    fi
    for i in "${!apks[@]}"; do
        cp "${apks[i]}" "dist/${names[i]}-unsigned.apk"
    done
    cp "$aab" dist/Momently-android-unsigned.aab
    cp "$debug" dist/Momently-android-debug.apk
    echo 'Unsigned release APKs and AAB. Only the debug APK is installable for testing.'
    exit 0
fi

# The signed APKs and Play bundle are built from exactly the checked release inputs.
sha256sum "${apks[@]}" "$aab" | cmp - "$out/momently-signing.sha256"
check_bundle "$aab"
printf '%s' "$encoded" | base64 --decode > "$work/keystore"
unset encoded
for i in "${!apks[@]}"; do
    check_apk "${apks[i]}" unsigned "${variants[i]}"
    output="$work/${names[i]}.apk"
    STORE_PASS="$store_pass" KEY_PASS="$key_pass" "$tools/apksigner" sign \
        --ks "$work/keystore" --ks-key-alias "$alias_name" --ks-pass env:STORE_PASS --key-pass env:KEY_PASS \
        --v4-signing-enabled false --out "$output" "${apks[i]}" > "$work/apk.log" 2>&1 || fail 'APK signing'
    check_apk "$output" signed "${variants[i]}"
done
signed="$work/Momently-android"
STORE_PASS="$store_pass" KEY_PASS="$key_pass" jarsigner \
    -keystore "$work/keystore" -storepass:env STORE_PASS -keypass:env KEY_PASS \
    -signedjar "$signed.aab" "$aab" "$alias_name" > "$work/bundle.log" 2>&1 || fail 'bundle signing'
unset store_pass key_pass alias_name
unzip -tq "$signed.aab" >/dev/null
jarsigner -J-Duser.language=en -verify "$signed.aab" > "$work/verify.log"
grep -Fq 'jar verified.' "$work/verify.log" || fail 'bundle signature'
cp "$work"/*.apk "$signed.aab" dist/
echo 'Signed release APK and AAB verified.'
