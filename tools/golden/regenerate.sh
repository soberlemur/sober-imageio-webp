#!/usr/bin/env bash
#
# Created on 25/11/26
# Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
# Licensed under the BSD-3-Clause license in LICENSE.
#
# Regenerates the committed golden files under src/test/resources/golden from the pinned libwebp reference
# (docs/DESIGN.md §8.4). Builds the reference if needed, then runs the tests tagged 'regenerate'.
#
# Usage: LIBWEBP_DIR=/path/to/libwebp tools/golden/regenerate.sh [extra maven args]
#   LIBWEBP_DIR is optional: without it the reference build clones libwebp.
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
cd "$HERE/../.."

mvn --batch-mode -Plibwebp-live test -Djacoco.skip=true \
  -Dlibwebp.dir="${LIBWEBP_DIR:-}" \
  -Dwebp.excludedGroups=none -Dgroups=regenerate "$@"

echo "Golden files regenerated; review 'git status src/test/resources/golden' before committing."
