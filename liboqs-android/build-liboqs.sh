#!/usr/bin/env bash
#
# Builds liboqs (git submodule at jni/liboqs) as a shared library for one Android ABI.
#
# Output: build/liboqs/<abi>/lib/liboqs.so and build/liboqs/<abi>/include/oqs/*.h,
# which jni/Android.mk links and includes. Called by the buildLiboqs* tasks in build.gradle.
#
# Usage: ./build-liboqs.sh <ndk-dir> <abi> [min-sdk]
#
# Environment (optional):
#   CMAKE  path to cmake (default: cmake on PATH)
#   NINJA  path to ninja; when set, the Ninja generator is used

set -euo pipefail

# Post-quantum KEMs used for the WireGuard pre-shared key. Order and names must match KemAlgorithm in KemHelper.kt.
MECHANISMS="KEM_ml_kem_1024;KEM_hqc_5"

if [ $# -lt 2 ]; then
    echo "Usage: $0 <ndk-dir> <abi> [min-sdk]" >&2
    exit 1
fi

NDK="$1"
ABI="$2"
MIN_SDK="${3:-28}"

case "$ABI" in
    armeabi-v7a|arm64-v8a|x86|x86_64) ;;
    *) echo "Unsupported ABI: $ABI" >&2; exit 1 ;;
esac

TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
if [ ! -f "$TOOLCHAIN" ]; then
    echo "Android NDK toolchain not found: $TOOLCHAIN" >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC_DIR="$SCRIPT_DIR/jni/liboqs"
BUILD_DIR="$SCRIPT_DIR/build/liboqs/$ABI"
CMAKE="${CMAKE:-cmake}"

if [ ! -f "$SRC_DIR/CMakeLists.txt" ]; then
    echo "liboqs sources not found in $SRC_DIR. Run: git submodule update --init liboqs-android/jni/liboqs" >&2
    exit 1
fi

GENERATOR_ARGS=()
if [ -n "${NINJA:-}" ]; then
    GENERATOR_ARGS=(-G Ninja -DCMAKE_MAKE_PROGRAM="$NINJA")
fi

# A cache from another generator can't be reused.
if [ -f "$BUILD_DIR/CMakeCache.txt" ] && [ -n "${NINJA:-}" ] && ! grep -q "CMAKE_GENERATOR:INTERNAL=Ninja" "$BUILD_DIR/CMakeCache.txt"; then
    rm -rf "$BUILD_DIR"
fi

echo "Building liboqs for $ABI (android-$MIN_SDK): $MECHANISMS"

"$CMAKE" -S "$SRC_DIR" -B "$BUILD_DIR" "${GENERATOR_ARGS[@]}" \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
    -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM="android-$MIN_SDK" \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=ON \
    -DOQS_USE_OPENSSL=OFF \
    -DOQS_DIST_BUILD=ON \
    -DOQS_BUILD_ONLY_LIB=ON \
    -DOQS_MINIMAL_BUILD="$MECHANISMS"

"$CMAKE" --build "$BUILD_DIR"

if [ ! -f "$BUILD_DIR/lib/liboqs.so" ] || [ ! -f "$BUILD_DIR/include/oqs/oqs.h" ]; then
    echo "liboqs build for $ABI did not produce lib/liboqs.so and include/oqs/oqs.h" >&2
    exit 1
fi
