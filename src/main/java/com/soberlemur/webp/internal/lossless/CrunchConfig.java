/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.List;

/**
 * Set of parameters to be used in each iteration of the cruncher.
 *
 * @param entropyIdx         the EntropyIx of the transforms to apply
 * @param paletteSortingType the PaletteSorting method of the palette
 * @param subConfigs         at most CRUNCH_SUBCONFIGS_MAX LZ77 configurations
 * @libwebp src/enc/vp8l_enc.c CrunchConfig
 */
record CrunchConfig(int entropyIdx, int paletteSortingType, List<SubConfig> subConfigs) {

    CrunchConfig {
        subConfigs = List.copyOf(subConfigs);
    }

    /**
     * @param lz77      the LZ77 types to try (kLZ77Standard, kLZ77RLE, kLZ77Box), or kLZ77None
     * @param doNoCache whether to also try without color cache
     * @libwebp src/enc/vp8l_enc.c CrunchSubConfig
     */
    record SubConfig(int lz77, boolean doNoCache) {
    }
}
