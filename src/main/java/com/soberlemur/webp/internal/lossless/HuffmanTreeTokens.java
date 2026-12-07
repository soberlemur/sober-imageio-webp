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
 * An array of the struct for holding the tree header in coded form.
 *
 * @libwebp src/utils/huffman_encode_utils.h HuffmanTreeToken
 */
public final class HuffmanTreeTokens {

    private final int[] code;  // value (0..15) or escape code (16,17,18)
    private final int[] extraBits;  // extra bits for escape codes

    public HuffmanTreeTokens(int capacity) {
        this.code = new int[capacity];
        this.extraBits = new int[capacity];
    }

    public int code(int index) {
        return code[index];
    }

    public int extraBits(int index) {
        return extraBits[index];
    }

    void set(int index, int tokenCode, int tokenExtraBits) {
        code[index] = tokenCode;
        extraBits[index] = tokenExtraBits;
    }
}
