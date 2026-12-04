#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/cpp/slimt"

SLIMT_REPO=https://github.com/DavidVentura/slimt.git
SLIMT_COMMIT=fdc0f98706b193bf17cb419f2fe08bf1d9913607
ZSTD_REPO=https://github.com/facebook/zstd.git
ZSTD_COMMIT=f8745da6ff1ad1e7bab384bd1f9d742439278e99

API=29
NDK_VERSION="$(sed -n 's/^NDK_VERSION=//p' "$ROOT/scripts/fetch-proot.sh")"
SDK="${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" 2>/dev/null)}"
NDK="$SDK/ndk/$NDK_VERSION"
[ -d "$NDK" ] || { echo "no NDK at $NDK; install ndk;$NDK_VERSION with sdkmanager" >&2; exit 1; }
CMAKE_DIR="$(ls -d "$SDK"/cmake/* | sort -V | tail -1)/bin"
[ -x "$CMAKE_DIR/cmake" ] || { echo "no CMake in $SDK/cmake; install one with sdkmanager" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

fetch() {
  local dir=$1 repo=$2 commit=$3
  echo "fetching $repo"
  git init -q "$dir"
  git -C "$dir" fetch -q --depth 1 "$repo" "$commit"
  git -C "$dir" checkout -q FETCH_HEAD
  [ "$(git -C "$dir" rev-parse HEAD)" = "$commit" ] || { echo "$repo: not commit $commit" >&2; exit 1; }
}

fetch "$WORK/slimt" "$SLIMT_REPO" "$SLIMT_COMMIT"
git -C "$WORK/slimt" submodule update -q --init --recursive --depth 1
fetch "$WORK/zstd" "$ZSTD_REPO" "$ZSTD_COMMIT"

cmake_android() {
  "$CMAKE_DIR/cmake" -G Ninja -DCMAKE_MAKE_PROGRAM="$CMAKE_DIR/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release "$@"
}

echo "building zstd"
cmake_android -S "$WORK/zstd/build/cmake" -B "$WORK/b-zstd" -DZSTD_BUILD_SHARED=OFF -DZSTD_BUILD_PROGRAMS=OFF -DZSTD_BUILD_TESTS=OFF >/dev/null
"$CMAKE_DIR/cmake" --build "$WORK/b-zstd" --target libzstd_static >/dev/null

echo "building slimt"
cmake_android -S "$WORK/slimt" -B "$WORK/b-slimt" -DUSE_NEON=ON -DBUILD_SHARED=OFF -DWITH_TESTS=OFF >/dev/null
"$CMAKE_DIR/cmake" --build "$WORK/b-slimt" --target slimt-static >/dev/null

rm -rf "$OUT"
mkdir -p "$OUT/arm64-v8a" "$OUT/include/slimt"
find "$WORK/b-slimt" -name '*.a' -exec cp {} "$OUT/arm64-v8a/" \;
cp "$(find "$WORK/b-zstd" -name libzstd.a)" "$OUT/arm64-v8a/"
cp "$WORK/slimt/slimt/"*.hh "$WORK/b-slimt/slimt/"*.hh "$OUT/include/slimt/"
cp "$WORK/slimt/3rd-party/sentencepiece/src/sentencepiece_processor.h" "$OUT/include/"
cp "$WORK/zstd/lib/zstd.h" "$WORK/zstd/lib/zstd_errors.h" "$OUT/include/"
cp "$WORK/slimt/LICENSE" "$OUT/LICENSE"
shasum -a 256 "$0" | cut -d" " -f1 > "$OUT/.source"
echo "slimt in $OUT"
