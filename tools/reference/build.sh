#!/usr/bin/env bash
#
# Created on 25/11/26
# Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
# Licensed under the BSD-3-Clause license in LICENSE.
#
# Builds the pinned libwebp reference and the C harness used to verify the Java port (see docs/DESIGN.md §8.1).
#
# Usage: tools/reference/build.sh [output-dir]
#
#   output-dir   where sources, builds and binaries go
#                (default: ${XDG_CACHE_HOME:-$HOME/.cache}/imageio-webp/reference/<commit>)
#
# Environment:
#   LIBWEBP_DIR       an existing libwebp git repository containing the pinned commit. It is only read
#                     (git archive), never modified. When unset, libwebp is cloned into the output dir.
#   LIBPNG_DIR        the same for libpng, which builds cwebp_png: cwebp with PNG input, for the PNG metadata tests.
#                     zlib's headers and library must be installed.
#   WEBP_REFERENCE_O  optimization level for an extra build used by the -O0/-O2 sanity check (default: unset)
#
# Produces <output-dir>/bin/{cwebp,cwebp_png,dwebp,webpinfo,webp_harness,webp_harness_patched} and
# <output-dir>/reference.properties. Re-running is cheap: nothing is rebuilt when the stamp matches.
set -euo pipefail

readonly COMMIT=940c869211dd8d93ab593df546db75f47dfb86b3
readonly CMAKE_VERSION=3.31.6
readonly LIBWEBP_URL=https://github.com/webmproject/libwebp.git
# libpng v1.6.43
readonly LIBPNG_COMMIT=ed217e3e601d8e462f7fd1e04bed43ac42212429
readonly LIBPNG_URL=https://github.com/pnggroup/libpng.git

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly ROOT="$HERE/../.."
readonly OUT=${1:-${XDG_CACHE_HOME:-$HOME/.cache}/imageio-webp/reference/$COMMIT}
readonly OPT_LEVEL=${WEBP_REFERENCE_O:-2}

# The reference must not pick up flags from the caller's environment (e.g. -march=native, which enables FMA).
unset CFLAGS CPPFLAGS LDFLAGS CXXFLAGS

c_flags() {
  echo "-O$1 -DNDEBUG -ffp-contract=off"
}

stamp_content() {
  {
    echo "commit=$COMMIT"
    echo "libpng=$LIBPNG_COMMIT"
    echo "cflags=$(c_flags "$OPT_LEVEL")"
    cat "$HERE"/patches/*.patch "$ROOT"/tools/harness/*.c "$ROOT"/tools/harness/*.h "$0"
  } | sha256sum | cut -d' ' -f1
}

log() {
  echo "[reference] $*" >&2
}

find_cmake() {
  if command -v cmake > /dev/null 2>&1; then
    command -v cmake
    return
  fi
  local tools="$OUT/../tools/cmake-$CMAKE_VERSION"
  if [[ ! -x "$tools/cmake/data/bin/cmake" ]]; then
    log "installing cmake $CMAKE_VERSION into $tools"
    python3 -m pip install --quiet --disable-pip-version-check --target "$tools" "cmake==$CMAKE_VERSION"
  fi
  echo "$tools/cmake/data/bin/cmake"
}

# Exports <commit> of the repository <repo>, or of a bare clone of <url> in the output dir when <repo> is empty.
export_sources() {
  local dest=$1 repo=$2 url=$3 commit=$4
  rm -rf "$dest"
  mkdir -p "$dest"
  if [[ -z "$repo" ]]; then
    repo="$OUT/$(basename "$url")"
    if [[ ! -d "$repo" ]]; then
      log "cloning $url"
      git clone --quiet --bare --filter=blob:none "$url" "$repo"
    fi
  fi
  if ! git -C "$repo" cat-file -e "$commit^{commit}" 2> /dev/null; then
    echo "commit $commit not found in $repo" >&2
    exit 1
  fi
  git -C "$repo" archive --format=tar "$commit" | tar -x -C "$dest"
}

# Builds libwebp and its tools; arguments after the third are added to the cmake configuration.
build_libwebp() {
  local src=$1 build=$2 opt=$3
  "$CMAKE" -S "$src" -B "$build" -G "Unix Makefiles" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS_RELEASE="$(c_flags "$opt")" \
    -DWEBP_ENABLE_SIMD=OFF \
    -DWEBP_BUILD_ANIM_UTILS=OFF -DWEBP_BUILD_GIF2WEBP=OFF -DWEBP_BUILD_IMG2WEBP=OFF \
    -DWEBP_BUILD_VWEBP=OFF -DWEBP_BUILD_WEBPMUX=OFF -DWEBP_BUILD_EXTRAS=OFF \
    "${@:4}" \
    > "$build.configure.log"
  "$CMAKE" --build "$build" --parallel "$(nproc)" > "$build.build.log"
}

# Builds the static libpng and installs it into <prefix>.
build_libpng() {
  local src=$1 build=$2 prefix=$3
  "$CMAKE" -S "$src" -B "$build" -G "Unix Makefiles" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS_RELEASE="$(c_flags "$OPT_LEVEL")" \
    -DCMAKE_INSTALL_PREFIX="$prefix" \
    -DPNG_SHARED=OFF -DPNG_TESTS=OFF -DPNG_TOOLS=OFF \
    > "$build.configure.log"
  "$CMAKE" --build "$build" --parallel "$(nproc)" --target install > "$build.build.log"
}

check_png_support() {
  local tool=$1
  # grep reads the whole list: with -q it would stop early and nm's SIGPIPE would fail the pipeline (pipefail)
  if ! nm "$tool" | grep " T png_read_info$" > /dev/null; then
    echo "$tool was built without libpng, see $OUT/build/png.configure.log" >&2
    exit 1
  fi
}

build_harness() {
  local src=$1 build=$2 opt=$3 output=$4 defines=$5
  # HAVE_CONFIG_H makes src/dsp/cpu.h honour WEBP_ENABLE_SIMD=OFF inside the harness translation units too.
  # shellcheck disable=SC2086
  gcc $(c_flags "$opt") -std=c11 -Wall -Wextra -DHAVE_CONFIG_H $defines \
    -I"$src" -I"$src/src" -I"$build" -I"$ROOT/tools/harness" \
    "$ROOT"/tools/harness/*.c \
    "$build/libwebp.a" "$build/libsharpyuv.a" -lm -lpthread -o "$output"
}

check_no_simd() {
  local lib=$1 found=0 address size type name
  # With SIMD disabled the *_sse2.c/*_avx2.c files only contribute empty init stubs (a few bytes each).
  while read -r address size type name; do
    if [[ "$type" == [Tt] && "$name" =~ (SSE2|SSE41|AVX2|NEON) ]] && ((16#$size > 16)); then
      echo "SIMD code found in $lib: $name ($address)" >&2
      found=1
    fi
  done < <(nm -S "$lib" 2> /dev/null)
  if ((found)); then
    exit 1
  fi
}

write_properties() {
  local cmake_version gcc_version glibc_version
  # sed reads the whole output: head would stop early and the tool's SIGPIPE would fail the pipeline (pipefail)
  cmake_version=$("$CMAKE" --version | sed -n 1p)
  gcc_version=$(gcc --version | sed -n 1p)
  glibc_version=$(ldd --version | sed -n 1p)
  cat > "$OUT/reference.properties" << EOF
libwebp.commit=$COMMIT
libpng.commit=$LIBPNG_COMMIT
cflags=$(c_flags "$OPT_LEVEL")
simd=OFF
cmake=$cmake_version
gcc=$gcc_version
glibc=$glibc_version
built=$(date -u +%Y-%m-%dT%H:%M:%SZ)
EOF
}

main() {
  mkdir -p "$OUT"
  local stamp
  stamp=$(stamp_content)
  if [[ -f "$OUT/stamp" && "$(cat "$OUT/stamp")" == "$stamp" ]]; then
    log "up to date: $OUT"
    echo "$OUT"
    return
  fi
  CMAKE=$(find_cmake)
  readonly CMAKE

  log "exporting libwebp $COMMIT"
  export_sources "$OUT/src/pristine" "${LIBWEBP_DIR:-}" "$LIBWEBP_URL" "$COMMIT"
  log "exporting libpng $LIBPNG_COMMIT"
  export_sources "$OUT/src/libpng" "${LIBPNG_DIR:-}" "$LIBPNG_URL" "$LIBPNG_COMMIT"
  rm -rf "$OUT/src/patched"
  cp -a "$OUT/src/pristine" "$OUT/src/patched"
  for patch in "$HERE"/patches/*.patch; do
    patch --quiet -p1 -d "$OUT/src/patched" < "$patch"
  done

  rm -rf "$OUT/build" "$OUT/bin"
  mkdir -p "$OUT/build" "$OUT/bin"
  log "building pristine libwebp (-O$OPT_LEVEL)"
  build_libwebp "$OUT/src/pristine" "$OUT/build/pristine" "$OPT_LEVEL"
  log "building patched libwebp (-O$OPT_LEVEL)"
  build_libwebp "$OUT/src/patched" "$OUT/build/patched" "$OPT_LEVEL"
  check_no_simd "$OUT/build/pristine/libwebp.a"

  log "building harness"
  build_harness "$OUT/src/pristine" "$OUT/build/pristine" "$OPT_LEVEL" "$OUT/bin/webp_harness" ""
  build_harness "$OUT/src/patched" "$OUT/build/patched" "$OPT_LEVEL" "$OUT/bin/webp_harness_patched" \
    "-DWEBP_HARNESS_PATCHED"
  cp "$OUT/build/pristine/cwebp" "$OUT/build/pristine/dwebp" "$OUT/build/pristine/webpinfo" "$OUT/bin/"

  log "building libpng and cwebp with PNG input"
  build_libpng "$OUT/src/libpng" "$OUT/build/libpng" "$OUT/build/libpng-install"
  build_libwebp "$OUT/src/pristine" "$OUT/build/png" "$OPT_LEVEL" \
    -DPNG_PNG_INCLUDE_DIR="$OUT/build/libpng-install/include" -DPNG_LIBRARY="$OUT/build/libpng-install/lib/libpng16.a"
  check_png_support "$OUT/build/png/cwebp"
  cp "$OUT/build/png/cwebp" "$OUT/bin/cwebp_png"

  if [[ "$OPT_LEVEL" == 2 ]]; then
    log "building pristine libwebp (-O0) for the optimization sanity check"
    build_libwebp "$OUT/src/pristine" "$OUT/build/pristine-O0" 0
    build_harness "$OUT/src/pristine" "$OUT/build/pristine-O0" 0 "$OUT/bin/webp_harness_O0" ""
  fi

  write_properties
  echo "$stamp" > "$OUT/stamp"
  log "done: $OUT"
  echo "$OUT"
}

main
