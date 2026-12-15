#!/usr/bin/env bash
#
# Created on 10/12/26
# Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
# Licensed under the BSD-3-Clause license in LICENSE.
#
# Reports what needs doing to follow libwebp (docs/DESIGN.md §8.7):
#   - for master: the commits and C functions that changed since the pinned commit in the ported files (listed in
#     docs/ENCODER_MAP.md or named by a @libwebp tag), the Java classes whose tags name those functions, and changes
#     to libwebp's licence files;
#   - for releases: the libwebp revision in Chrome stable and, when it is newer than the latest release's, the commit
#     of this repository to cut the release branch from.
#
# Usage: tools/reference/upstream-diff.sh [target]
#
#   target   the libwebp revision master should follow (default: main)
#
# Environment:
#   WEBP_UPSTREAM_DIR   where this script keeps its own blobless clone of libwebp
#                       (default: ${XDG_CACHE_HOME:-$HOME/.cache}/imageio-webp/upstream)
#
# Needs the history and tags of this repository (in CI, a checkout with fetch-depth 0) and network access to GitHub,
# chromiumdash.appspot.com and chromium.googlesource.com. Prints a Markdown report on standard output. Exit status: 0
# when there is nothing to do, 3 when master needs porting or a release is due, anything else on errors.
set -euo pipefail

readonly LIBWEBP_URL=https://github.com/webmproject/libwebp.git
readonly CHROME_STABLE_URL='https://chromiumdash.appspot.com/fetch_releases?channel=Stable&platform=Linux&num=1'
readonly CHROMIUM_TAGS_URL=https://chromium.googlesource.com/chromium/src/+/refs/tags
readonly LICENCE_FILES="COPYING PATENTS AUTHORS"
readonly TODO=3

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
ROOT=$(cd "$HERE/../.." && pwd)
readonly ROOT
readonly TARGET=${1:-main}
readonly CLONE=${WEBP_UPSTREAM_DIR:-${XDG_CACHE_HOME:-$HOME/.cache}/imageio-webp/upstream}/libwebp.git

log() {
  echo "[upstream] $*" >&2
}

die() {
  log "$*"
  exit 1
}

upstream() {
  git -C "$CLONE" "$@"
}

ours() {
  git -C "$ROOT" "$@"
}

pom_commit() {
  sed -n 's|.*<libwebp.commit>\([0-9a-f]*\)</libwebp.commit>.*|\1|p'
}

pinned_commit() {
  local pom build
  pom=$(pom_commit < "$ROOT/pom.xml")
  build=$(sed -n 's|^readonly COMMIT=\([0-9a-f]*\)$|\1|p' "$HERE/build.sh")
  [[ -n $pom ]] || die "no <libwebp.commit> in pom.xml"
  [[ $pom == "$build" ]] || die "pom.xml pins $pom but tools/reference/build.sh pins $build"
  echo "$pom"
}

# the C files and headers the port maps: every path in docs/ENCODER_MAP.md before its "Not ported" section, and every
# file a @libwebp tag names, since the map shortens some paths
ported_files() {
  {
    sed '/^## [0-9]*\. Not ported/,$d' "$ROOT/docs/ENCODER_MAP.md" \
      | grep -oE '`(src|sharpyuv)/[A-Za-z0-9_/]+\.[ch]`' | tr -d '`'
    grep -rhoE '@libwebp +[a-z]+/[A-Za-z0-9_/]+\.[ch]' "$ROOT/src/main/java" | sed -E 's/^@libwebp +//'
  } | sort -u
}

update_clone() {
  if [[ ! -d $CLONE ]]; then
    log "cloning $LIBWEBP_URL into $CLONE"
    mkdir -p "$(dirname "$CLONE")"
    git clone --quiet --bare --filter=blob:none "$LIBWEBP_URL" "$CLONE"
    # git's C function-name patterns for the hunk headers the function list is read from
    printf '*.c diff=cpp\n*.h diff=cpp\n' > "$CLONE/info/attributes"
  fi
  upstream fetch --quiet --force --tags origin '+refs/heads/*:refs/heads/*'
}

describe() {
  echo "\`${1:0:8}\` ($(upstream log -1 --format=%cs "$1"), $(upstream describe --tags "$1"))"
}

# function or declaration names touched by the diff of one file: the hunk headers, plus the top-level lines
# (definitions) among the changed lines
changed_functions() {
  upstream diff --unified=0 --no-color "$PIN" "$TARGET_COMMIT" -- "$1" \
    | sed -nE -e 's/^@@ [^@]* @@ ?(.+)$/\1/p' -e 's/^[+-]([A-Za-z_].*)$/\1/p' \
    | awk '{
        name = ""
        if (match($0, /[A-Za-z_][A-Za-z0-9_]*[ \t]*\(/)) {
          name = substr($0, RSTART, RLENGTH); sub(/[ \t]*\($/, "", name)
        } else if (match($0, /(struct|enum|union)[ \t]+[A-Za-z_][A-Za-z0-9_]*/)) {
          name = substr($0, RSTART, RLENGTH); sub(/^(struct|enum|union)[ \t]+/, "", name)
        } else if (match($0, /[A-Za-z_][A-Za-z0-9_]*[ \t]*(\[|=)/)) {
          name = substr($0, RSTART, RLENGTH); sub(/[ \t]*(\[|=)$/, "", name)
        }
        if (name != "" && name !~ /^(if|for|while|switch|return|sizeof|defined)$/) { print name }
      }' \
    | sort -u
}

java_classes() {
  local file=$1 function=$2
  { grep -rlE "@libwebp $file (part of )?$function([^A-Za-z0-9_]|$)" "$ROOT/src/main/java" || true; } \
    | sed "s|^$ROOT/src/main/java/com/soberlemur/webp/||" | sort -u | paste -sd ' ' -
}

report_commits() {
  local commits
  commits=$(upstream log --reverse --format='- %cs `%h` %s' "$PIN..$TARGET_COMMIT" -- "${FILES[@]}")
  echo "### Commits that touch ported files"
  echo
  if [[ -n $commits ]]; then
    echo "$commits"
    echo
    echo "Port each one as its own commit, in this order, citing it as \`libwebp <hash>\` in the message."
    STATUS=$TODO
  else
    echo "None."
  fi
  echo
}

report_functions() {
  local file function functions classes changed
  changed=$(upstream diff --name-only "$PIN" "$TARGET_COMMIT" -- "${FILES[@]}")
  [[ -n $changed ]] || return 0
  echo "### Changed functions and the Java classes to update"
  echo
  echo "| File | Function or declaration | Java (\`@libwebp\` tag) |"
  echo "|---|---|---|"
  for file in $changed; do
    functions=$(changed_functions "$file")
    if [[ -z $functions ]]; then
      echo "| \`$file\` | see the diff | |"
    fi
    for function in $functions; do
      classes=$(java_classes "$file" "$function")
      echo "| \`$file\` | \`$function\` | ${classes:-no tag} |"
    done
  done
  echo
  echo "Names come from git's hunk headers: check each commit's diff, since a hunk at the top of a function can be"
  echo "listed under the function before it."
  echo
}

report_licences() {
  local changed
  # shellcheck disable=SC2086
  changed=$(upstream diff --name-only "$PIN" "$TARGET_COMMIT" -- $LICENCE_FILES | paste -sd ' ' -)
  echo "### Licence files"
  echo
  if [[ -n $changed ]]; then
    echo "Changed: $changed. Refresh licenses/libwebp/ (docs/LICENSING.md)."
    STATUS=$TODO
  else
    echo "COPYING, PATENTS and AUTHORS are unchanged."
  fi
  echo
}

chrome_stable_version() {
  curl --silent --show-error --fail "$CHROME_STABLE_URL" | sed -nE 's/.*"version":"([0-9.]+)".*/\1/p'
}

# the libwebp commit in the DEPS file of a Chrome version
chrome_libwebp() {
  curl --silent --show-error --fail "$CHROMIUM_TAGS_URL/$1/DEPS?format=TEXT" | base64 --decode \
    | sed -n "\|'src/third_party/libwebp/src'|,\|'@'|p" | grep -oE '[0-9a-f]{40}'
}

# where to cut the release branch for libwebp commit $1: the commit of this repository whose message cites the newest
# upstream commit that touches ported files, between the latest release's pin ($2) and $1
report_branch_point() {
  local revision=$1 since=$2 tag=$3 hash port branch="" missing=""
  for hash in $(upstream rev-list "$since..$revision" -- "${FILES[@]}"); do
    port=$(ours log --format=%h --fixed-strings --grep="libwebp ${hash:0:8}" HEAD | sed -n 1p)
    if [[ -z $port ]]; then
      missing+=" \`${hash:0:8}\`"
    elif [[ -z $branch ]]; then
      branch="\`$port\`, which ports libwebp \`${hash:0:8}\`"
    fi
  done
  if [[ -n $missing ]]; then
    echo "Not ported on master yet:$missing. Port them first."
  else
    echo "Cut the release branch from ${branch:-$tag}, set the pin to \`$revision\`, regenerate the goldens and run"
    echo "the live suite (docs/DESIGN.md §8.7)."
  fi
}

report_chrome() {
  local version revision tag release_pin
  version=$(chrome_stable_version) || die "can't read the Chrome stable version"
  [[ -n $version ]] || die "can't read the Chrome stable version"
  revision=$(chrome_libwebp "$version") || die "can't read libwebp's revision in Chrome $version"
  upstream cat-file -e "$revision^{commit}" 2> /dev/null || die "Chrome's libwebp revision $revision is not in libwebp"
  tag=$(ours tag --list 'v[0-9]*' --sort=-v:refname | sed -n 1p)
  echo "## Releases: libwebp in Chrome stable"
  echo
  echo "Chrome $version uses $(describe "$revision")."
  echo
  if [[ -z $tag ]]; then
    echo "No imageio-webp release yet."
  else
    release_pin=$(ours show "$tag:pom.xml" | pom_commit)
    if [[ $release_pin == "$revision" ]]; then
      echo "The latest release, $tag, is pinned to it. Nothing to release."
    elif upstream merge-base --is-ancestor "$release_pin" "$revision"; then
      echo "It is newer than $tag's pin, $(describe "$release_pin"): a release is due."
      report_branch_point "$revision" "$release_pin" "$tag"
      STATUS=$TODO
    else
      echo "It isn't newer than $tag's pin, $(describe "$release_pin"). Nothing to release."
    fi
  fi
  echo
}

main() {
  PIN=$(pinned_commit)
  update_clone
  upstream cat-file -e "$PIN^{commit}" 2> /dev/null || die "the pinned commit $PIN is not in libwebp"
  TARGET_COMMIT=$(upstream rev-parse --verify --quiet "$TARGET^{commit}") || die "unknown libwebp revision: $TARGET"
  mapfile -t FILES < <(ported_files)
  [[ ${#FILES[@]} -gt 0 ]] || die "no ported files found in docs/ENCODER_MAP.md and src/main/java"
  STATUS=0

  echo "# Following libwebp"
  echo
  echo "## Master"
  echo
  echo "- Pinned: $(describe "$PIN")"
  echo "- \`$TARGET\`: $(describe "$TARGET_COMMIT")," \
    "$(upstream rev-list --count "$PIN..$TARGET_COMMIT") commits after the pin"
  echo "- Ported files watched: ${#FILES[@]} (docs/ENCODER_MAP.md and the \`@libwebp\` tags)"
  echo
  report_commits
  report_functions
  report_licences
  report_chrome
  if [[ $STATUS -eq 0 ]]; then
    echo "Nothing to do."
  fi
  exit "$STATUS"
}

main
