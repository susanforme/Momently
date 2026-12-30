#!/usr/bin/env bash
# Build a device app for re-signing. This IPA is not installable until the recipient signs it.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
if [[ ! ${RELEASE_VERSION:-} =~ ^[0-9]+[.][0-9]+[.][0-9]+$ || ! ${RELEASE_BUILD:-} =~ ^[1-9][0-9]*$ ]]; then
    echo 'Expected RELEASE_VERSION=x.y.z and a positive integer RELEASE_BUILD.' >&2
    exit 2
fi

command -v xcodegen >/dev/null || brew install xcodegen
command -v codesign >/dev/null
work=$(mktemp -d "${TMPDIR:-/tmp}/momently-ios.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
output="$root/dist/Momently-ios-arm64-unsigned.ipa"
echo "Building unsigned iOS device Release $RELEASE_VERSION ($RELEASE_BUILD) for re-signing"
cd "$root/iosApp"
xcodegen generate
# The project's Xcode build phase links the Release Kotlin framework and copies Compose resources.
xcodebuild -project Momently.xcodeproj -scheme Momently -configuration Release \
    -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath "$work/DerivedData" \
    -archivePath "$work/Momently.xcarchive" ARCHS=arm64 ONLY_ACTIVE_ARCH=NO \
    DEAD_CODE_STRIPPING=YES SWIFT_OPTIMIZATION_LEVEL=-Osize \
    STRIP_INSTALLED_PRODUCT=YES DEBUG_INFORMATION_FORMAT=dwarf-with-dsym \
    MARKETING_VERSION="$RELEASE_VERSION" CURRENT_PROJECT_VERSION="$RELEASE_BUILD" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO AD_HOC_CODE_SIGNING_ALLOWED=NO \
    CODE_SIGN_IDENTITY= DEVELOPMENT_TEAM= \
    archive

cd "$work"
mkdir Payload
cp -R Momently.xcarchive/Products/Applications/Momently.app Payload/
binary=Payload/Momently.app/Momently
if [[ ! -x "$binary" || $(xcrun lipo -archs "$binary") != arm64 ]]; then
    echo 'Missing or non-arm64 executable in device archive.' >&2
    exit 1
fi
if ! xcrun vtool -show-build "$binary" | grep -Ei '^[[:space:]]*platform[[:space:]]+IOS[[:space:]]*$'; then
    echo 'Expected a binary built for physical iOS devices.' >&2
    exit 1
fi
if codesign -d "$binary" 2>/dev/null; then
    echo 'Unexpected executable signature. Refusing to label this build unsigned.' >&2
    exit 1
fi

# Retain executable permissions and any framework symlinks. Do not ship archive metadata or dSYMs.
zip -q -9 -r -y -X Momently.ipa Payload
python3 - "$RELEASE_VERSION" "$RELEASE_BUILD" <<'PY'
import plistlib
import sys
from zipfile import ZipFile

prefix = "Payload/Momently.app/"
with ZipFile("Momently.ipa") as archive:
    if archive.testzip() is not None:
        raise SystemExit("IPA checksum failure")
    names = archive.namelist()
    for name in names:
        if (name != "Payload/" and not name.startswith(prefix)) or ".." in name.split("/"):
            raise SystemExit("Unexpected IPA payload")
        if any(part.endswith((".dSYM", ".swiftmodule", ".bcsymbolmap")) for part in name.split("/")):
            raise SystemExit(f"Development files found in IPA: {name}")
        if "_CodeSignature" in name.split("/") or name.endswith(".mobileprovision"):
            raise SystemExit("Unexpected signing metadata in unsigned IPA")
    info = plistlib.loads(archive.read(prefix + "Info.plist"))
    expected = {
        "CFBundleIdentifier": "app.momently",
        "CFBundlePackageType": "APPL",
        "CFBundleExecutable": "Momently",
        "CFBundleShortVersionString": sys.argv[1],
        "CFBundleVersion": sys.argv[2],
        "CFBundleSupportedPlatforms": ["iPhoneOS"],
    }
    for key, value in expected.items():
        if info.get(key) != value:
            raise SystemExit(f"Unexpected {key} in unsigned IPA")
    executable = archive.getinfo(prefix + "Momently")
    if not executable.file_size or not (executable.external_attr >> 16) & 0o111:
        raise SystemExit("Missing executable permissions in IPA")
    for locale in ("values", "values-zh"):
        if not any(f"/{locale}/" in name and name.endswith(".cvr") for name in names):
            raise SystemExit(f"Missing Compose resources for {locale}")
PY

mkdir -p "$root/dist"
mv Momently.ipa "$output"
echo "Verified unsigned iOS arm64 IPA (requires re-signing): $output"
