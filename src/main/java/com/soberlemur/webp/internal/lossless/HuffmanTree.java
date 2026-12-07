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
 * The pre-allocated array of Huffman tree nodes ({@code 3 * num_symbols} entries) that {@code VP8LCreateHuffmanTree}
 * works in, as parallel arrays of the struct members.
 *
 * @libwebp src/utils/huffman_encode_utils.h HuffmanTree
 */
public final class HuffmanTree {

    final int[] totalCount;  // Symbol frequency (uint32_t).
    final int[] value;  // Symbol value.
    final int[] poolIndexLeft;  // Index for the left sub-tree.
    final int[] poolIndexRight;  // Index for the right sub-tree.

    /**
     * @param size the number of nodes, {@code 3 * num_symbols} for the largest code
     */
    public HuffmanTree(int size) {
        totalCount = new int[size];
        value = new int[size];
        poolIndexLeft = new int[size];
        poolIndexRight = new int[size];
    }

    /**
     * Struct assignment {@code tree[to] = tree[from]}.
     */
    void copy(int from, int to) {
        totalCount[to] = totalCount[from];
        value[to] = value[from];
        poolIndexLeft[to] = poolIndexLeft[from];
        poolIndexRight[to] = poolIndexRight[from];
    }

    /**
     * {@code memmove(tree + to, tree + from, count * sizeof(*tree))}.
     */
    void move(int from, int to, int count) {
        System.arraycopy(totalCount, from, totalCount, to, count);
        System.arraycopy(value, from, value, to, count);
        System.arraycopy(poolIndexLeft, from, poolIndexLeft, to, count);
        System.arraycopy(poolIndexRight, from, poolIndexRight, to, count);
    }
}
