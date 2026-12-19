#!/usr/bin/env bash
#
# scripts/build-release-apk.sh
# Complete local builder pipeline for Antigravity Android64:
#   1. Builds & checks web bundles (web/build.sh + node --check web/main.js)
#   2. Runs automated JVM/Robolectric tests (:app:testDebugUnitTest)
#   3. Builds release APK (:app:assembleRelease)
#   4. Packages versioned output:
#        dist/Antigravity v<version> for Android64 Build #<N>.apk
#        dist/Antigravity v<version> for Android64 Build #<N>.apk.sha256
#
# Usage:
#   bash scripts/build-release-apk.sh [BUILD_NUMBER]
#   BUILD_NUMBER=5 bash scripts/build-release-apk.sh
#
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

APP_VERSION="$(grep -E 'versionName\s*=' app/build.gradle.kts | head -n1 | sed -E 's/.*"([^"]+)".*/\1/')"
APP_VERSION="${APP_VERSION:-2.42.0}"

BUILD_NUM="${1:-${BUILD_NUMBER:-}}"
if [ -z "$BUILD_NUM" ]; then
  if [ -n "${GITHUB_RUN_NUMBER:-}" ]; then
    BUILD_NUM="$GITHUB_RUN_NUMBER"
  elif [ -f ".build-number" ]; then
    PREV="$(tr -d '[:space:]' < .build-number)"
    if [[ "$PREV" =~ ^[0-9]+$ ]]; then
      BUILD_NUM="$((PREV + 1))"
    else
      BUILD_NUM="1"
    fi
  else
    BUILD_NUM="1"
  fi
fi

if ! [[ "$BUILD_NUM" =~ ^[0-9]+$ ]]; then
  echo "Erro: número de build inválido: '$BUILD_NUM' (esperado inteiro positivo)" >&2
  exit 1
fi

APK_NAME="Antigravity v${APP_VERSION} for Android64 Build #${BUILD_NUM}.apk"
OUT_DIR="$ROOT_DIR/dist"
OUT_APK="$OUT_DIR/${APK_NAME}"
OUT_SHA="$OUT_DIR/${APK_NAME}.sha256"

echo "============================================================"
echo " Antigravity Android64 Complete Builder"
echo " Version : v${APP_VERSION}"
echo " Build # : ${BUILD_NUM}"
echo " Output  : dist/${APK_NAME}"
echo "============================================================"

echo "[1/4] Building and validating web bundles..."
bash web/build.sh
if command -v node >/dev/null 2>&1; then
  node --check web/main.js
fi

echo "[2/4] Running automated unit & Robolectric tests..."
./gradlew :app:testDebugUnitTest

echo "[3/4] Assembling Release APK..."
./gradlew :app:assembleRelease

SRC_APK="$ROOT_DIR/app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$SRC_APK" ]; then
  echo "Erro: APK de release não encontrado em $SRC_APK" >&2
  exit 1
fi

echo "[4/4] Packaging versioned APK and SHA-256 checksum..."
mkdir -p "$OUT_DIR"
cp "$SRC_APK" "$OUT_APK"

if [ -n "${ANDROID_SDK_ROOT:-}" ]; then
  APKSIGNER="$(ls -d "${ANDROID_SDK_ROOT}"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -n1 || true)"
  if [ -n "$APKSIGNER" ] && [ -x "$APKSIGNER" ]; then
    "$APKSIGNER" verify --print-certs "$OUT_APK"
  fi
fi

(cd "$OUT_DIR" && sha256sum "$APK_NAME" > "${APK_NAME}.sha256")
printf '%s\n' "$BUILD_NUM" > "$ROOT_DIR/.build-number"

echo "============================================================"
echo " Build concluído com sucesso!"
ls -lh "$OUT_APK" "$OUT_SHA"
cat "$OUT_SHA"
echo "============================================================"
