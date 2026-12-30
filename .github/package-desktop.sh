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
if [[ $format == msi ]]; then
    tasks=(:desktopApp:packageCompactMsi)
    if [[ ${COMPARE_MSI:-false} == true ]]; then tasks+=(:desktopApp:packageMsi); fi
fi
./gradlew --no-daemon "${tasks[@]}"
out=desktopApp/build/compose/binaries/main
python_cmd=python3
if [[ $format == msi ]]; then python_cmd=python; fi
"$python_cmd" -B .github/check_package.py "$TARGET" "$out/app"
shopt -s nullglob
if [[ $format == msi ]]; then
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
    contents="$out/app/Momently.app/Contents"
    for binary in "$contents/MacOS/Momently" "$contents/runtime/Contents/Home/lib/server/libjvm.dylib"; do
        [[ $(xcrun lipo -archs "$binary") == "$expected" ]] || fail "Wrong or mixed architecture: $binary"
    done
fi
mkdir -p dist
cp "${files[0]}" "dist/Momently-$TARGET.$format"
