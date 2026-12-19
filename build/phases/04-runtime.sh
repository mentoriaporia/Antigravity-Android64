#!/usr/bin/env bash
#
# 04-runtime.sh - assemble assets/runtime/{bin,lib,certs,seed}.

log "[4/9] assets/runtime/{bin,lib,certs,seed}"
mkdir -p "$RT/bin" "$RT/lib" "$RT/certs" "$RT/seed"
# bin: loader + patched core + tools/shim (app RuntimeManager reads these from bin/)
cp -f "$CORE_GLIBC/$GLIBC_LOADER" "$RT/bin/$LOADER_NAME"
cp -f "$STAGED_CORE" "$RT/bin/$CORE_NAME"
# Build universal rish_agy.dex (Sui + Shizuku + Shizuku forks) before 04c-rt-manifest hashes $RT
_RISH_TMP="$(mktemp -d "${TMPDIR:-/tmp}/agy-rish-dex.XXXXXX")"
javac -encoding UTF-8 -J-Dfile.encoding=UTF-8 -J-Dsun.jnu.encoding=UTF-8 \
    -d "$_RISH_TMP" -cp "$ANDROID_JAR" \
    "$JAVA_DIR/com/agy/shell/ShizukuBinderClient.java" \
    "$JAVA_DIR/com/agy/shell/AgyRishMain.java"
mapfile -d '' _RISH_CLS < <(find "$_RISH_TMP" -name '*.class' -print0)
java -cp "$R8_JAR" com.android.tools.r8.D8 \
    --output "$_RISH_TMP" --lib "$ANDROID_JAR" --min-api "$MIN_API" "${_RISH_CLS[@]}"
[ -f "$_RISH_TMP/classes.dex" ] || die "failed to compile rish_agy.dex"
cp -f "$_RISH_TMP/classes.dex" "$TOOLS_SRC_DIR/rish_agy.dex"
rm -rf "$_RISH_TMP"

# tools/: skip start-antigravity (Termux-only launcher, hardcodes
# /data/data/com.termux/files/usr/bin/bash; unused by Java and bus).
for tool in "$TOOLS_SRC_DIR"/*; do
    case "$(basename "$tool")" in
        start-antigravity)
            log "  skipping tools/start-antigravity (Termux-only, unused)"
            continue
            ;;
    esac
    cp -f "$tool" "$RT/bin/"
done
# lib: glibc shared objects for the loader --library-path
for so in "${glibc_libs[@]}"; do
    cp -f "$so" "$RT/lib/$(basename "$so")"
done
cp -f "$CORE_GLIBC/$GLIBC_LOADER" "$RT/lib/$GLIBC_LOADER"
chmod 755 "$RT/lib/$GLIBC_LOADER"
# certs + seed
cp -f "$CERTS_DIR"/* "$RT/certs/"
cp -f "$SEED_DIR"/* "$RT/seed/"
chmod 755 "$RT/bin"/* 2>/dev/null || true
