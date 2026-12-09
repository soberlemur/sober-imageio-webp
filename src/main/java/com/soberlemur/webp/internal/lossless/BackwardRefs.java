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
 * Ported from libwebp src/enc/backward_references_enc.c, src/enc/backward_references_enc.h. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

/**
 * The sequence of backward references, packed {@link PixOrCopy} values. Like libwebp, it stores them in blocks of a
 * common size, allocated as the sequence grows and kept when it is cleared, as C keeps them in its free list: memory
 * grows by one block at a time, without the copies and the up to twice the needed capacity of a growing array. The
 * block size is the C one rounded up to a power of two, so an index finds its block with a shift. Blocks only change
 * memory use: no algorithm reads across them, so the order and content are the same. The {@code VP8LRefsCursor}
 * iteration becomes an index loop over {@link #size()} and {@link #get(int)}.
 *
 * @libwebp src/enc/backward_references_enc.h VP8LBackwardRefs
 */
final class BackwardRefs {

    private static final int MIN_BLOCK_SIZE = 256;  // minimum block size for backward references

    private final int blockBits;
    private final int blockMask;
    private long[][] blocks = new long[0][];
    private int size;

    /**
     * @param blockSize the common block size (typically, width * height / MAX_REFS_BLOCK_PER_IMAGE)
     * @libwebp src/enc/backward_references_enc.c VP8LBackwardRefsInit
     */
    BackwardRefs(int blockSize) {
        this.blockBits = 32 - Integer.numberOfLeadingZeros(Math.max(blockSize, MIN_BLOCK_SIZE) - 1);
        this.blockMask = (1 << blockBits) - 1;
    }

    /**
     * Empties the sequence, keeping its blocks.
     *
     * @libwebp src/enc/backward_references_enc.c VP8LClearBackwardRefs
     */
    public void clear() {
        size = 0;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c VP8LBackwardRefsCursorAdd
     */
    public void add(long v) {
        final int block = size >>> blockBits;
        if (block == blocks.length) {
            newBlock();
        }
        blocks[block][size & blockMask] = v;
        ++size;
    }

    /**
     * Create a new block, either from the free list or allocated. Here the blocks past the size are the free list, so a
     * new one is always allocated.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsNewBlock
     */
    private void newBlock() {
        blocks = Arrays.copyOf(blocks, blocks.length + 1);
        blocks[blocks.length - 1] = new long[blockMask + 1];
    }

    /**
     * Copies the references of {@code from} into this, block by block.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsClone
     */
    public void cloneFrom(BackwardRefs from) {
        final int usedBlocks = (from.size + blockMask) >>> blockBits;
        while (blocks.length < usedBlocks) {
            newBlock();
        }
        for (int b = 0; b < usedBlocks; ++b) {
            System.arraycopy(from.blocks[b], 0, blocks[b], 0, Math.min(blockMask + 1, from.size - (b << blockBits)));
        }
        size = from.size;
    }

    /**
     * Swaps the content of two VP8LBackwardRefs.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsSwap
     */
    public void swap(BackwardRefs other) {
        final long[][] tmpBlocks = blocks;
        final int tmpSize = size;
        blocks = other.blocks;
        size = other.size;
        other.blocks = tmpBlocks;
        other.size = tmpSize;
    }

    public int size() {
        return size;
    }

    public long get(int index) {
        return blocks[index >>> blockBits][index & blockMask];
    }

    void set(int index, long v) {
        blocks[index >>> blockBits][index & blockMask] = v;
    }
}
