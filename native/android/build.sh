#!/usr/bin/env bash
# Rebuild libtorrent4j JNI for Android API 21 and 16 KiB pages.
# Requires Linux x86-64, git, curl, unzip, tar, perl, Python 3, CMake 3.28+, make, and a C++ compiler.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
work=$(realpath -m "${WORK_DIR:-/tmp/popcorntime-native-build}")
output=$(realpath -m "${OUTPUT_DIR:-$root/native/android/lib}")
jobs=${JOBS_PER_ARCH:-3}
read -r -a arches <<< "${ARCHES:-arm arm64 x86 x86_64}"
for arch in "${arches[@]}"; do
    case "$arch" in arm|arm64|x86|x86_64) ;; *) echo "Unsupported architecture: $arch" >&2; exit 1 ;; esac
done
mkdir -p "$work" "$output"
cd "$work"

download() {
    local url=$1 file=$2 digest=$3
    if [[ ! -f $file ]]; then curl --fail --location --retry 3 "$url" --output "$file"; fi
    echo "$digest  $file" | sha256sum --check --status || { echo "Checksum mismatch: $file" >&2; exit 1; }
}
download https://dl.google.com/android/repository/android-ndk-r27c-linux.zip ndk.zip \
    59c2f6dc96743b5daf5d1626684640b20a6bd2b1d85b13156b90333741bad5cc
download https://archives.boost.io/release/1.90.0/source/boost_1_90_0.tar.gz boost.tar.gz \
    5e93d582aff26868d581a52ae78c7d8edf3f3064742c6e77901a1f18a437eea9
download https://github.com/openssl/openssl/releases/download/openssl-3.5.5/openssl-3.5.5.tar.gz openssl.tar.gz \
    b28c91532a8b65a1f983b4c28b7488174e4a01008e29ce8e69bd789f28bc2a89
[[ -d android-ndk-r27c ]] || unzip -q ndk.zip
[[ -d boost_1_90_0 ]] || tar -xzf boost.tar.gz
[[ -d openssl-3.5.5 ]] || tar -xzf openssl.tar.gz
if [[ ! -d libtorrent4j/.git ]]; then
    git clone --branch v2.1.0-39 --depth 1 https://github.com/aldenml/libtorrent4j.git libtorrent4j
fi
[[ $(git -C libtorrent4j rev-parse HEAD) == da7d2403f06a0939bc2c51a88e67a6c4a85512ef ]]
git -C libtorrent4j submodule update --init --recursive
[[ -x boost_1_90_0/b2 ]] || (cd boost_1_90_0 && ./bootstrap.sh --with-libraries=system)

toolchain="$work/android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64"
PLAN0_CMAKE=$(command -v cmake) || { echo "CMake is required" >&2; exit 1; }
export PLAN0_CMAKE
export ANDROID_NDK_ROOT="$work/android-ndk-r27c"
python3 "$root/native/android/prepare.py" "$work/libtorrent4j"
source_root="$work/libtorrent4j"
for config in "$source_root"/swig/config/android-*-config.jam; do
    git -C "$source_root" checkout -- "swig/config/$(basename "$config")"
    sed -i 's/android28-clang/android21-clang/g; s/androideabi28-clang/androideabi21-clang/g; /<linkflags>-Wl,--no-rosegment/a\    <linkflags>-Wl,-z,max-page-size=16384' "$config"
done

pids=()
for arch in "${arches[@]}"; do
    (
        case "$arch" in
            arm) compiler=armv7a-linux-androideabi21; target=linux-armv4 ;;
            arm64) compiler=aarch64-linux-android21; target=linux-aarch64 ;;
            x86) compiler=i686-linux-android21; target=linux-elf ;;
            x86_64) compiler=x86_64-linux-android21; target=linux-x86_64 ;;
        esac
        if [[ ! -f "$work/openssl-$arch/lib/libcrypto.a" ]]; then
            mkdir -p "$work/openssl-build-$arch"
            cd "$work/openssl-build-$arch"
            export PATH="$toolchain/bin:$PATH" CC="$toolchain/bin/$compiler-clang"
            export AR="$toolchain/bin/llvm-ar" RANLIB="$toolchain/bin/llvm-ranlib"
            perl "$work/openssl-3.5.5/Configure" "$target" no-shared no-tests no-ui-console no-zlib no-threads \
                -fno-strict-aliasing -fvisibility=hidden -O3 -fPIC --prefix="$work/openssl-$arch" --libdir=lib
            make -j"$jobs" build_sw
            make install_sw
        fi
    ) > "$work/openssl-$arch.log" 2>&1 &
    pids+=("$!")
done
for pid in "${pids[@]}"; do wait "$pid"; done

pids=()
for arch in "${arches[@]}"; do
    (
        case "$arch" in
            arm) compiler=armv7a-linux-androideabi21; toolset=clang-linux-arm; abi=armeabi-v7a ;;
            arm64) compiler=aarch64-linux-android21; toolset=clang-arm64; abi=arm64-v8a ;;
            x86) compiler=i686-linux-android21; toolset=clang-x86; abi=x86 ;;
            x86_64) compiler=x86_64-linux-android21; toolset=clang-x86_64; abi=x86_64 ;;
        esac
        export ANDROID_TOOLCHAIN="$toolchain" BOOST_ROOT="$work/boost_1_90_0" OPENSSL_ROOT="$work/openssl-$arch"
        export LIBTORRENT_ROOT="$source_root/swig/deps/libtorrent"
        export CC="$toolchain/bin/$compiler-clang" CXX="$toolchain/bin/$compiler-clang++"
        export AR="$toolchain/bin/llvm-ar" LD="$toolchain/bin/ld" RANLIB="$toolchain/bin/llvm-ranlib"
        export PLAN0_ANDROID_ABI="$abi"
        export PATH="$root/native/android/tools:$toolchain/bin:$PATH"
        cd "$source_root/swig"
        "$BOOST_ROOT/b2" -j"$jobs" --user-config="config/android-$arch-config.jam" \
            variant=release "toolset=$toolset" target-os=android "location=bin/release/android/$abi"
        binary="bin/release/android/$abi/libtorrent4j.so"
        "$toolchain/bin/llvm-strip" --strip-unneeded -x "$binary"
        mkdir -p "$output/$abi"
        cp "$binary" "$output/$abi/libtorrent4j.so"
    ) > "$work/jni-$arch.log" 2>&1 &
    pids+=("$!")
done
for pid in "${pids[@]}"; do wait "$pid"; done
echo "Android JNI libraries written to $output"
