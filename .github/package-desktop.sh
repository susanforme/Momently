#!/usr/bin/env bash
# Build only for this runner's OS and JDK architecture. jpackage cannot cross-package.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "Desktop packaging: $*" >&2; exit 1; }
: "${TARGET:?Set TARGET}" "${RELEASE_VERSION:?Set RELEASE_VERSION}" "${RELEASE_BUILD:?Set RELEASE_BUILD}"
: "${JAVA_HOME:?Select a native JDK 21 with jpackage}"
[[ $RELEASE_VERSION =~ ^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,4})$ ]] ||
    fail "RELEASE_VERSION must be a numeric major.minor.patch"
(( BASH_REMATCH[1] <= 255 && BASH_REMATCH[2] <= 255 && BASH_REMATCH[3] <= 65535 )) ||
    fail "RELEASE_VERSION exceeds the MSI limit of 255.255.65535"
[[ $RELEASE_BUILD =~ ^[1-9][0-9]*$ ]] || fail "RELEASE_BUILD must be a positive integer"

os=$(uname -s)
java="$JAVA_HOME/bin/java"
case "$os" in
    MINGW*|MSYS*) java=$(cygpath -u "$java") ;;
esac
arch=$("$java" -XshowSettings:properties -version 2>&1 |
    awk '$1 == "os.arch" { print $3 }' | tr -d '\r')
case "$os:$arch:$TARGET" in
    Linux:amd64:linux-x64)
        format=deb
        command -v fakeroot >/dev/null || fail "Install fakeroot before building a DEB"
        ;;
    MINGW*:amd64:windows-x64|MSYS*:amd64:windows-x64)
        format=msi
        # JDK 21 needs the WiX 3 tools even when newer WiX binaries are available.
        if [[ -n ${WIX:-} ]]; then
            wix_home=$(cygpath -u "$WIX")
            export PATH="$wix_home/bin:$PATH"
        fi
        for bin in "/c/Program Files (x86)"/WiX\ Toolset\ v3.*/bin; do
            if [[ -f "$bin/candle.exe" && -f "$bin/light.exe" ]]; then
                export PATH="$bin:$PATH"
                break
            fi
        done
        if ! command -v candle.exe >/dev/null || ! command -v light.exe >/dev/null; then
            fail "Install WiX Toolset 3.x and add its bin directory to PATH"
        fi
        ;;
    Darwin:aarch64:macos-arm64|Darwin:x86_64:macos-x64)
        format=dmg
        ;;
    *) fail "Cannot build $TARGET on $os with JDK architecture $arch" ;;
esac

tasks=(:desktopApp:packageDistributionForCurrentOS)
if [[ $format == dmg ]]; then
    tasks=(:desktopApp:createDistributable)
elif [[ $format == msi ]]; then
    tasks=(:desktopApp:packageCompactMsi)
    if [[ ${COMPARE_MSI:-false} == true ]]; then tasks+=(:desktopApp:packageMsi); fi
fi
./gradlew --no-daemon "${tasks[@]}"
out=desktopApp/build/compose/binaries/main
python_cmd=python3
if [[ $format == msi ]]; then python_cmd=python; fi
"$python_cmd" -B .github/check_package.py "$TARGET" "$out/app"
shopt -s nullglob
if [[ $format == dmg ]]; then
    work=$(mktemp -d)
    app="$out/app/Momently.app"
    # JDK 21 can leave Intel app images unsigned. Seal a staging copy only,
    # preserving both the Gradle output and any existing signing identity.
    if ! codesign --display "$app" >/dev/null 2>&1; then
        echo "Ad-hoc signing the unsigned $TARGET application"
        ditto "$app" "$work/Momently.app"
        app="$work/Momently.app"
        for library in "$app"/Contents/MacOS/*.dylib; do
            if ! codesign --display "$library" >/dev/null 2>&1; then
                codesign --sign - --timestamp=none "$library"
            fi
        done
        codesign --sign - --timestamp=none "$app"
    fi
    codesign --verify --deep --strict --verbose=2 "$app"
    python3 -m venv "$work/tools"
    tools="$work/tools/bin/python"
    "$tools" -m pip install --only-binary=:all: --require-hashes -r .github/dmg-requirements.txt
    files=("$out/dmg/Momently-$RELEASE_VERSION.dmg")
    "$tools" -B .github/build_dmg.py build "$app" "${files[0]}" "$work"
elif [[ $format == msi ]]; then
    files=("$out/compact-msi/Momently-$RELEASE_VERSION.msi")
else
    files=("$out/$format"/*."$format")
fi
[[ ${#files[@]} -eq 1 && -s "${files[0]}" ]] || fail "Expected exactly one non-empty .$format"
if [[ $format == deb ]]; then
    [[ $(dpkg-deb -f "${files[0]}" Architecture) == amd64 ]] || fail "Wrong DEB architecture"
    [[ $(dpkg-deb -f "${files[0]}" Version) == "$RELEASE_VERSION-$RELEASE_BUILD" ]] ||
        fail "Wrong DEB version"
elif [[ $format == msi ]]; then
    check_args=("${files[0]}" "$out/app/Momently")
    if [[ ${COMPARE_MSI:-false} == true ]]; then check_args+=("$out/msi/Momently-$RELEASE_VERSION.msi"); fi
    "$python_cmd" -B .github/check_msi.py "${check_args[@]}"
elif [[ $format == dmg ]]; then
    expected=${TARGET#macos-}
    if [[ $expected == x64 ]]; then expected=x86_64; fi
    mount="$work/volume"
    mkdir "$mount"
    hdiutil attach -readonly -nobrowse -mountpoint "$mount" "${files[0]}"
    trap 'hdiutil detach "$mount"' EXIT
    "$tools" -B .github/build_dmg.py check "$mount"
    app="$mount/Momently.app"
    contents="$app/Contents"
    plist="$contents/Info.plist"
    plutil -lint "$plist"
    for entry in CFBundlePackageType:APPL CFBundleIdentifier:app.momently CFBundleExecutable:Momently CFBundleIconFile:Momently.icns; do
        [[ $(plutil -extract "${entry%%:*}" raw "$plist") == "${entry#*:}" ]] || fail "Invalid $entry"
    done
    if [[ "$expected" == arm64 ]]; then
        [[ $(plutil -extract LSMinimumSystemVersion raw "$plist") == 11.0 ]] || fail "Unexpected arm64 minimum OS"
    fi
    [[ -x "$contents/MacOS/Momently" ]] || fail "Launcher is not executable"
    for binary in "$contents/MacOS/Momently" "$contents/runtime/Contents/Home/lib/server/libjvm.dylib"; do
        [[ $(xcrun lipo -archs "$binary") == "$expected" ]] || fail "Wrong or mixed architecture: $binary"
    done
    cmp desktopApp/icons/Momently.icns "$contents/Resources/Momently.icns"
    iconutil -c iconset -o "$work/Momently.iconset" "$contents/Resources/Momently.icns"
    codesign --verify --deep --strict --verbose=2 "$app"
    "$python_cmd" -B .github/desktop-smoke.py --app-dir "$contents/MacOS"
    hdiutil detach "$mount"
    trap - EXIT
fi
mkdir -p dist
cp "${files[0]}" "dist/Momently-$TARGET.$format"
