#!/usr/bin/env bash
# Copies a built library to natives/, where the JVM bindings pick it up.
# Usage: stage-native.sh <rust-triple> [cargo output directory]
set -euo pipefail
cd "$(dirname "$0")/.."

TRIPLE="$1"
OUT="${2:-target/$TRIPLE/release}"

case "$TRIPLE" in
  x86_64-*) ARCH=x64 ;;
  aarch64-*) ARCH=arm64 ;;
  *) echo "stage-native: unknown architecture: $TRIPLE" >&2; exit 2 ;;
esac
case "$TRIPLE" in
  *-windows-msvc) OS=windows; FROM=wgpu_packer.dll; TO=littlekt_wgpu.dll ;;
  *-apple-darwin) OS=macos; FROM=libwgpu_packer.dylib; TO=liblittlekt_wgpu.dylib ;;
  *-linux-gnu) OS=linux; FROM=libwgpu_packer.so; TO=liblittlekt_wgpu.so ;;
  *) echo "stage-native: unknown platform: $TRIPLE" >&2; exit 2 ;;
esac

DIR="natives/$OS-$ARCH"
mkdir -p "$DIR"
cp "$OUT/$FROM" "$DIR/$TO"
case "$OS" in
  # Apple's own strip keeps the string pool aligned (see Cargo.toml). It breaks the signature, so sign again.
  macos) /usr/bin/strip -x "$DIR/$TO"; codesign --force --sign - "$DIR/$TO" ;;
  linux) strip --strip-unneeded "$DIR/$TO" ;;
esac
ls -l "$DIR/$TO"
