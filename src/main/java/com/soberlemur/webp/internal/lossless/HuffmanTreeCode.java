/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/huffman_encode_utils.h. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * Struct to represent the tree codes (depth and bits array). In C all the codes of an image share one allocation; here
 * each code owns its arrays, nothing reads across codes.
 *
 * @libwebp src/utils/huffman_encode_utils.h HuffmanTreeCode
 */
public final class HuffmanTreeCode {

    private final int numSymbols;  // Number of symbols.
    private final int[] codeLengths;  // Code lengths of the symbols (uint8_t).
    private final int[] codes;  // Symbol Codes (uint16_t).

    public HuffmanTreeCode(int numSymbols) {
        this.numSymbols = numSymbols;
        this.codeLengths = new int[numSymbols];
        this.codes = new int[numSymbols];
    }

    public int numSymbols() {
        return numSymbols;
    }

    public int[] codeLengths() {
        return codeLengths;
    }

    public int[] codes() {
        return codes;
    }
}
