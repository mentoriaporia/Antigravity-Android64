#!/usr/bin/env bash
# build.sh - compile liblse_compat.so targeting strict baseline ARMv8.0-A
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$DIR/../.." && pwd)"
CC="${CC:-clang}"
TARGET_FLAG="${TARGET_FLAG:---target=aarch64-linux-gnu}"
CFLAGS="${CFLAGS:--march=armv8-a -mno-outline-atomics -fno-builtin -O2 -Wall -Wextra -fPIC -shared -nostdlib -fuse-ld=lld -Wl,-z,now,-z,max-page-size=16384,--no-undefined}"

"$CC" $TARGET_FLAG $CFLAGS "$DIR/liblse_compat.c" "$REPO_ROOT/core/glibc/libc.so.6" -o "$DIR/liblse_compat.so"
cp -f "$DIR/liblse_compat.so" "$REPO_ROOT/core/glibc/liblse_compat.so"
echo "Built: $DIR/liblse_compat.so (synced to core/glibc/liblse_compat.so)"
