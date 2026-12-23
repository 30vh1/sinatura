#!/usr/bin/env bash
# Builds the desktop downloads for every platform from one Linux x64 machine:
#   Sinatura-<v>-linux-x86_64.AppImage   Sinatura-<v>-windows-setup.exe
#   Sinatura-<v>-mac-apple-silicon.zip   Sinatura-<v>-mac-intel.zip
#
# jpackage can only package for the system it runs on, so this puts the same pieces together
# itself: jpackage's own launcher for each platform (taken from that platform's JDK), a trimmed
# Java runtime and the app's jars.
#
# Usage: desktop/packaging/package.sh [linux] [windows] [mac-arm64] [mac-x64]   (default: all)
# Needs: curl unzip zip node/npx, rsvg-convert, ImageMagick, icnsutils (png2icns), nsis.
# Downloads (JDKs, appimagetool, rcodesign) are kept in $SINATURA_CACHE.
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
CACHE=${SINATURA_CACHE:-$HOME/.cache/sinatura-packaging}
WORK=$ROOT/desktop/build/packaging
OUT=$ROOT/desktop/build/downloads
INPUT=$ROOT/desktop/build/package-input
RESOURCES=classes/jdk/jpackage/internal/resources

JDK=21.0.13_9
JDK_URL=https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${JDK/_/%2B}
RCODESIGN=0.29.0
MODULES=java.desktop,java.logging,java.management,java.naming,java.prefs,java.xml,jdk.crypto.cryptoki,jdk.crypto.ec,jdk.localedata,jdk.unsupported

unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
VERSION=$(sed -n 's/^val appVersion = "\(.*\)"/\1/p' "$ROOT/desktop/build.gradle.kts")
TARGETS=("$@"); [ $# -gt 0 ] || TARGETS=(linux windows mac-arm64 mac-x64)
mkdir -p "$CACHE" "$WORK" "$OUT"

fetch() { # url file
    [ -f "$CACHE/$2" ] || { curl -fsSL "$1" -o "$CACHE/$2.part" && mv "$CACHE/$2.part" "$CACHE/$2"; }
}

# Unpacks the JDK for an Adoptium platform name (x64_linux, aarch64_mac...) and prints its home.
jdk() {
    local dir=$CACHE/jdk-$JDK-$1 ext=tar.gz
    if [ "$1" = x64_windows ]; then ext=zip; fi
    if [ ! -d "$dir" ]; then
        local name=OpenJDK21U-jdk_$1_hotspot_$JDK.$ext unpacked
        fetch "$JDK_URL/$name" "$name"; fetch "$JDK_URL/$name.sha256.txt" "$name.sha256.txt"
        (cd "$CACHE" && sha256sum --quiet -c "$name.sha256.txt") >&2
        unpacked=$(mktemp -d "$CACHE/unpack.XXXXXX")
        if [ $ext = zip ]; then unzip -q "$CACHE/$name" -d "$unpacked"; else tar xzf "$CACHE/$name" -C "$unpacked"; fi
        mv "$unpacked"/jdk-* "$dir"; rmdir "$unpacked"
    fi
    if [ -d "$dir/Contents/Home" ]; then echo "$dir/Contents/Home"; else echo "$dir"; fi
}

runtime() { # jdk-home output extra-modules
    "$HOST/bin/jlink" --module-path "$1/jmods" --add-modules "$MODULES$3" --include-locales=en,es,gl \
        --strip-java-debug-attributes --no-header-files --no-man-pages --compress zip-6 --output "$2"
}

launcher() { # jdk-home target: prints the folder with jpackage's launcher files
    local dir=$WORK/launcher-$2
    rm -rf "${WORK:?}/launcher-$2"; mkdir -p "$dir"
    "$HOST/bin/jmod" extract --dir "$dir" "$1/jmods/jdk.jpackage.jmod"
    echo "$dir/$RESOURCES"
}

app_files() { # skiko-target output extra-java-options...
    local target=$1 out=$2; shift 2
    mkdir -p "$out"
    cp "$INPUT"/lib/*.jar "$out/"
    # Skia's library sits beside the jars, so nothing is unpacked into the user's home at run time.
    # The macOS jars hold both processors' libraries; take only this target's.
    # unzip returns 11 when one of the patterns matches nothing, which is expected.
    unzip -q -o "$INPUT/native/$target/skiko-awt-runtime-$target-"*.jar "*skiko-$target.*" icudtl.dat -d "$out" 2> /dev/null || [ $? = 11 ]
    ls "$out"/*skiko-"$target".* # fails the build if it is missing
    {
        echo "[Application]"
        (cd "$out" && for jar in *.jar; do echo "app.classpath=\$APPDIR/$jar"; done)
        echo "app.mainclass=app.pdfsigner.desktop.MainKt"
        echo; echo "[JavaOptions]"
        printf 'java-options=%s\n' "-Dskiko.library.path=\$APPDIR" "-Dcompose.application.configure.swing.globals=true" "$@"
    } > "$out/Sinatura.cfg"
}

build_linux() {
    local jdk app files
    jdk=$(jdk x64_linux); app=$WORK/linux/Sinatura.AppDir
    rm -rf "${WORK:?}/linux"; mkdir -p "$app/usr/bin" "$app/usr/lib"
    files=$(launcher "$jdk" linux)
    install -m 755 "$files/jpackageapplauncher" "$app/usr/bin/Sinatura"
    install -m 644 "$files/libjpackageapplauncheraux.so" "$app/usr/lib/libapplauncher.so"
    app_files linux-x64 "$app/usr/lib/app"
    runtime "$jdk" "$app/usr/lib/runtime" ""
    ln -s usr/bin/Sinatura "$app/AppRun"
    cp "$HERE/linux/dev.aiazo.sinatura.desktop" "$app/"
    rsvg-convert -w 512 -h 512 "$HERE/icon.svg" -o "$app/dev.aiazo.sinatura.png"
    ln -s dev.aiazo.sinatura.png "$app/.DirIcon"

    fetch https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage appimagetool
    fetch https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64 appimage-runtime
    chmod +x "$CACHE/appimagetool"
    # Extract-and-run: build machines often lack FUSE.
    ARCH=x86_64 VERSION=$VERSION "$CACHE/appimagetool" --appimage-extract-and-run --no-appstream \
        --runtime-file "$CACHE/appimage-runtime" "$app" "$OUT/Sinatura-$VERSION-linux-x86_64.AppImage"
}

build_windows() {
    local jdk top app files size
    jdk=$(jdk x64_windows); top=$WORK/windows; app=$top/Sinatura
    rm -rf "${WORK:?}/windows"; mkdir -p "$app"
    files=$(launcher "$jdk" windows)
    app_files windows-x64 "$app/app"
    runtime "$jdk" "$app/runtime" ",jdk.crypto.mscapi,jdk.accessibility"
    for size in 16 24 32 48 64 128 256; do rsvg-convert -w $size -h $size "$HERE/icon.svg" -o "$top/$size.png"; done
    convert "$top"/{16,24,32,48,64,128,256}.png "$top/Sinatura.ico"
    npm install --silent --no-save --prefix "$CACHE/resedit" resedit@2 pe-library@1
    NODE_PATH=$CACHE/resedit/node_modules node "$HERE/windows/brand-exe.js" \
        "$files/jpackageapplauncherw.exe" "$app/Sinatura.exe" "$top/Sinatura.ico" "$VERSION"
    makensis -V2 -DVERSION="$VERSION" -DSOURCE="$app" -DICON="$top/Sinatura.ico" \
        -DOUTPUT="$OUT/Sinatura-$VERSION-windows-setup.exe" "$HERE/windows/installer.nsi"
}

build_mac() { # adoptium-platform skiko-target label
    local jdk top app files size zip
    jdk=$(jdk "$1"); top=$WORK/$2; app=$top/Sinatura.app; zip=$OUT/Sinatura-$VERSION-mac-$3.zip
    rm -rf "${WORK:?}/$2"; mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources" "$app/Contents/runtime/Contents/MacOS"
    files=$(launcher "$jdk" "$2")
    install -m 755 "$files/jpackageapplauncher" "$app/Contents/MacOS/Sinatura"
    app_files "$2" "$app/Contents/app" "-Dapple.awt.application.appearance=system" "-Xdock:name=Sinatura" \
        "--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED"
    runtime "$jdk" "$app/Contents/runtime/Contents/Home" ""
    cp "$jdk/../MacOS/libjli.dylib" "$app/Contents/runtime/Contents/MacOS/"
    sed "s/@VERSION@/$VERSION/g" "$HERE/mac/Info.plist" > "$app/Contents/Info.plist"
    sed "s/@VERSION@/$VERSION/g" "$HERE/mac/Runtime-Info.plist" > "$app/Contents/runtime/Contents/Info.plist"
    printf 'APPL????' > "$app/Contents/PkgInfo"
    for size in 16 32 128 256 512 1024; do rsvg-convert -w $size -h $size "$HERE/icon-mac.svg" -o "$top/$size.png"; done
    png2icns "$app/Contents/Resources/Sinatura.icns" "$top"/{16,32,128,256,512,1024}.png > /dev/null

    # Apple Silicon only runs signed code. Without an Apple Developer ID this is an ad-hoc
    # signature: the app runs, but macOS asks the user to allow it the first time.
    "$CACHE/rcodesign-$RCODESIGN/rcodesign" sign "$app"
    rm -f "$zip"
    (cd "$top" && zip -q -r -y "$zip" Sinatura.app)
}

# Shared downloads first, so that the parallel builds below don't race for them.
HOST=$(jdk x64_linux)
case " ${TARGETS[*]} " in *" mac-"*)
    if [ ! -x "$CACHE/rcodesign-$RCODESIGN/rcodesign" ]; then
        fetch "https://github.com/indygreg/apple-platform-rs/releases/download/apple-codesign%2F$RCODESIGN/apple-codesign-$RCODESIGN-x86_64-unknown-linux-musl.tar.gz" "rcodesign-$RCODESIGN.tgz"
        mkdir -p "$CACHE/rcodesign-$RCODESIGN"
        tar xzf "$CACHE/rcodesign-$RCODESIGN.tgz" -C "$CACHE/rcodesign-$RCODESIGN" --strip-components=1
    fi ;;
esac
"$ROOT/gradlew" -p "$ROOT" --console=plain -q :desktop:packageInput

pids=()
for t in "${TARGETS[@]}"; do
    case $t in
        linux) build=(build_linux) ;;
        windows) build=(build_windows) ;;
        mac-arm64) build=(build_mac aarch64_mac macos-arm64 apple-silicon) ;;
        mac-x64) build=(build_mac x64_mac macos-x64 intel) ;;
        *) echo "Unknown target: $t" >&2; exit 2 ;;
    esac
    "${build[@]}" > "$WORK/$t.log" 2>&1 &
    pids+=("$t:$!")
done
failed=0
for p in "${pids[@]}"; do
    if wait "${p#*:}"; then echo "${p%%:*}: done"; else echo "${p%%:*}: FAILED"; tail -30 "$WORK/${p%%:*}.log"; failed=1; fi
done
ls -lh "$OUT"
exit $failed
