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

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.lossless.dsp.VectorOps;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.LZ77_WINDOW_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.MAX_LENGTH;
import static com.soberlemur.webp.internal.FormatConstants.MAX_LENGTH_BITS;

/**
 * The best match (offset and length) at each pixel. The 20 most significant bits of each entry contain the offset at
 * which the best match is found. These 20 bits are the limit defined by GetWindowSizeForHashChain (through
 * LZ77_WINDOW_SIZE = 1<<20). The lower 12 bits contain the length of the match. The 12 bit limit is defined in
 * MaxFindCopyLength with MAX_LENGTH=4096.
 *
 * @libwebp src/enc/backward_references_enc.h VP8LHashChain
 */
final class HashChain {

    private static final int HASH_BITS = 18;
    private static final int HASH_SIZE = 1 << HASH_BITS;
    private static final int K_HASH_MULTIPLIER_HI = 0xc6a4a793;
    private static final int K_HASH_MULTIPLIER_LO = 0x5bd1e996;

    private final int[] offsetLength;
    // This is the maximum size of the hash_chain that can be constructed. Typically this is the pixel count (width x
    // height) for a given image.
    private final int size;

    /**
     * @libwebp src/enc/backward_references_enc.c VP8LHashChainInit
     */
    public HashChain(int size) {
        this.offsetLength = new int[size];
        this.size = size;
    }

    int size() {
        return size;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h VP8LHashChainFindOffset
     */
    public int findOffset(int basePosition) {
        return offsetLength[basePosition] >>> MAX_LENGTH_BITS;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h VP8LHashChainFindLength
     */
    public int findLength(int basePosition) {
        return offsetLength[basePosition] & ((1 << MAX_LENGTH_BITS) - 1);
    }

    void set(int position, int offset, int length) {
        offsetLength[position] = (offset << MAX_LENGTH_BITS) | length;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c GetPixPairHash64
     */
    private static int pixPairHash64(int argb0, int argb1) {
        int key = argb1 * K_HASH_MULTIPLIER_HI;
        key += argb0 * K_HASH_MULTIPLIER_LO;
        return key >>> (32 - HASH_BITS);
    }

    /**
     * @return the maximum number of hash chain lookups to do for a given compression quality, in range [8, 86]
     * @libwebp src/enc/backward_references_enc.c GetMaxItersForQuality
     */
    static int maxItersForQuality(int quality) {
        return 8 + (quality * quality) / 128;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c GetWindowSizeForHashChain
     */
    static int windowSizeForHashChain(int quality, int xsize) {
        int maxWindowSize = xsize << 4;
        if (quality > 75) {
            maxWindowSize = LZ77_WINDOW_SIZE;
        } else if (quality > 50) {
            maxWindowSize = xsize << 8;
        } else if (quality > 25) {
            maxWindowSize = xsize << 6;
        }
        return Math.min(maxWindowSize, LZ77_WINDOW_SIZE);
    }

    /**
     * @libwebp src/enc/backward_references_enc.c MaxFindCopyLength
     */
    static int maxFindCopyLength(int len) {
        return Math.min(len, MAX_LENGTH);
    }

    /**
     * Returns the exact index where array1 and array2 are different. For an index inferior or equal to best_len_match,
     * the return value just has to be strictly inferior to best_len_match. The current behavior is to return 0 if this
     * index is best_len_match, and the index itself otherwise. If no two elements are the same, it returns max_limit.
     *
     * @libwebp src/enc/backward_references_enc.c FindMatchLength
     */
    static int findMatchLength(int[] argb, int offset1, int offset2, int bestLenMatch, int maxLimit) {
        // Before 'expensive' linear match, check if the two arrays match at the current best length index.
        return argb[offset1 + bestLenMatch] != argb[offset2 + bestLenMatch] ? 0
                : VectorOps.vectorMismatch(argb, offset1, argb, offset2, maxLimit);
    }

    /**
     * Pre-compute the best matches for argb.
     *
     * @libwebp src/enc/backward_references_enc.c VP8LHashChainFill
     */
    public void fill(int quality, int[] argb, int xsize, int ysize, boolean lowEffort, Progress progress, int percentRange)
            throws WebPEncodingException {
        final int pixels = xsize * ysize;
        if (pixels <= 2) {
            offsetLength[0] = 0;
            offsetLength[pixels - 1] = 0;
        } else {
            int remainingPercent = percentRange;
            final int percentStart = progress.percent();
            final int firstRange = remainingPercent / 2;
            remainingPercent -= firstRange;
            fillChain(argb, pixels, progress, percentStart, firstRange);
            progress.report(percentStart + firstRange);
            findBestMatches(quality, argb, xsize, pixels, lowEffort, progress, percentStart + firstRange, remainingPercent);
        }
    }

    /**
     * Fill the chain linking pixels with the same hash, temporarily using offset_length as the chain.
     *
     * @libwebp src/enc/backward_references_enc.c part of VP8LHashChainFill
     */
    private void fillChain(int[] argb, int pixels, Progress progress, int percentStart, int percentRange)
            throws WebPEncodingException {
        final int[] chain = offsetLength;
        // Set the int32_t array to -1.
        final var hashToFirstIndex = new int[HASH_SIZE];
        Arrays.fill(hashToFirstIndex, -1);
        boolean argbComp = argb[0] == argb[1];
        int pos = 0;
        while (pos < pixels - 2) {
            final boolean argbCompNext = argb[pos + 1] == argb[pos + 2];
            if (argbComp && argbCompNext) {
                pos = fillRepeated(argb, pixels, chain, hashToFirstIndex, pos);
                argbComp = false;
            } else {
                // Just move one pixel forward.
                final int hashCode = pixPairHash64(argb[pos], argb[pos + 1]);
                chain[pos] = hashToFirstIndex[hashCode];
                hashToFirstIndex[hashCode] = pos++;
                argbComp = argbCompNext;
            }
            // C multiplies in int, which overflows when percent_range * pos exceeds 2^31 - 1, on the largest images:
            // this port multiplies in long, so the percent stays in its range
            progress.report(percentStart + (int) ((long) percentRange * pos / (pixels - 2)));
        }
        // Process the penultimate pixel.
        chain[pos] = hashToFirstIndex[pixPairHash64(argb[pos], argb[pos + 1])];
    }

    /**
     * Consecutive pixels with the same color will share the same hash. We therefore use a different hash: the color and
     * its repetition length.
     *
     * @return the position after the repeated pixels
     * @libwebp src/enc/backward_references_enc.c part of VP8LHashChainFill
     */
    private static int fillRepeated(int[] argb, int pixels, int[] chain, int[] hashToFirstIndex, int start) {
        int pos = start;
        int len = 1;
        final int color = argb[pos];
        // Figure out how far the pixels are the same. The last pixel has a different 64 bit hash, as its next pixel does
        // not have the same color, so we just need to get to the last pixel equal to its follower.
        while (pos + len + 2 < pixels && argb[pos + len + 2] == argb[pos]) {
            ++len;
        }
        if (len > MAX_LENGTH) {
            // Skip the pixels that match for distance=1 and length>MAX_LENGTH because they are linked to their
            // predecessor and we automatically check that in the main for loop below. Skipping means setting no
            // predecessor in the chain, hence -1.
            Arrays.fill(chain, pos, pos + len - MAX_LENGTH, -1);
            pos += len - MAX_LENGTH;
            len = MAX_LENGTH;
        }
        // Process the rest of the hash chain.
        while (len != 0) {
            final int hashCode = pixPairHash64(color, len--);
            chain[pos] = hashToFirstIndex[hashCode];
            hashToFirstIndex[hashCode] = pos++;
        }
        return pos;
    }

    /**
     * Find the best match interval at each pixel, defined by an offset to the pixel and a length. The right-most pixel
     * cannot match anything to the right (hence a best length of 0) and the left-most pixel nothing to the left (hence
     * an offset of 0).
     *
     * @libwebp src/enc/backward_references_enc.c part of VP8LHashChainFill
     */
    private void findBestMatches(int quality, int[] argb, int xsize, int pixels, boolean lowEffort, Progress progress,
            int percentStart, int percentRange) throws WebPEncodingException {
        final int[] chain = offsetLength;
        final int iterMax = maxItersForQuality(quality);
        final int windowSize = windowSizeForHashChain(quality, xsize);
        offsetLength[0] = 0;
        offsetLength[pixels - 1] = 0;
        int basePosition = pixels - 2;
        while (basePosition > 0) {
            final int maxLen = maxFindCopyLength(pixels - 1 - basePosition);
            final int argbStart = basePosition;
            int iter = iterMax;
            int bestLength = 0;
            int bestDistance = 0;
            final int minPos = (basePosition > windowSize) ? basePosition - windowSize : 0;
            final int lengthMax = Math.min(maxLen, 256);
            int pos = chain[basePosition];
            if (!lowEffort) {
                // Heuristic: use the comparison with the above line as an initialization.
                if (basePosition >= xsize) {
                    final int currLength = findMatchLength(argb, argbStart - xsize, argbStart, bestLength, maxLen);
                    if (currLength > bestLength) {
                        bestLength = currLength;
                        bestDistance = xsize;
                    }
                    --iter;
                }
                // Heuristic: compare to the previous pixel.
                final int currLength = findMatchLength(argb, argbStart - 1, argbStart, bestLength, maxLen);
                if (currLength > bestLength) {
                    bestLength = currLength;
                    bestDistance = 1;
                }
                --iter;
                // Skip the for loop if we already have the maximum.
                if (bestLength == MAX_LENGTH) {
                    pos = minPos - 1;
                }
            }
            int bestArgb = argb[argbStart + bestLength];
            boolean done = false;
            for (; !done && pos >= minPos && --iter != 0; pos = chain[pos]) {
                if (argb[pos + bestLength] == bestArgb) {
                    final int currLength = VectorOps.vectorMismatch(argb, pos, argb, argbStart, maxLen);
                    if (bestLength < currLength) {
                        bestLength = currLength;
                        bestDistance = basePosition - pos;
                        bestArgb = argb[argbStart + bestLength];
                        // Stop if we have reached a good enough length.
                        done = bestLength >= lengthMax;
                    }
                }
            }
            basePosition = extendLeft(argb, basePosition, bestLength, bestDistance);
            // C multiplies in uint32_t, which wraps as in fillChain: this port multiplies in long
            progress.report(percentStart + (int) ((long) percentRange * (pixels - 2 - basePosition) / (pixels - 2)));
        }
        progress.report(percentStart + percentRange);
    }

    /**
     * We have the best match but in case the two intervals continue matching to the left, we have the best matches for
     * the left-extended pixels.
     *
     * @return the next base position to process
     * @libwebp src/enc/backward_references_enc.c part of VP8LHashChainFill
     */
    private int extendLeft(int[] argb, int start, int length, int bestDistance) {
        int basePosition = start;
        int bestLength = length;
        int maxBasePosition = basePosition;
        boolean extend = true;
        while (extend) {
            set(basePosition, bestDistance, bestLength);
            --basePosition;
            // Stop if we don't have a match or if we are out of bounds.
            // Stop if we cannot extend the matching intervals to the left.
            // Stop if we are matching at its limit because there could be a closer matching interval with the same
            // maximum length. Then again, if the matching interval is as close as possible (best_distance == 1), we will
            // never find anything better so let's continue.
            extend = bestDistance != 0 && basePosition != 0 && basePosition >= bestDistance
                    && argb[basePosition - bestDistance] == argb[basePosition]
                    && !(bestLength == MAX_LENGTH && bestDistance != 1 && basePosition + MAX_LENGTH < maxBasePosition);
            if (extend && bestLength < MAX_LENGTH) {
                ++bestLength;
                maxBasePosition = basePosition;
            }
        }
        return basePosition;
    }
}
