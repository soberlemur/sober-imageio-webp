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
 * Ported from libwebp src/enc/backward_references_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.lossless.dsp.PrefixCodes;

import static com.soberlemur.webp.internal.FormatConstants.MAX_LENGTH;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LENGTH_CODES;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LITERAL_CODES;

/**
 * Evaluates the best backward references (LZ77, RLE, box LZ77, cost-based) and the best color cache size.
 */
final class BackwardReferences {

    /** The maximum allowed limit is 11. */
    public static final int MAX_COLOR_CACHE_BITS = 10;
    /** maximum number of reference blocks the image will be segmented into */
    public static final int MAX_REFS_BLOCK_PER_IMAGE = 16;

    // enum VP8LLZ77Type
    public static final int K_LZ77_STANDARD = 1;
    public static final int K_LZ77_RLE = 2;
    public static final int K_LZ77_BOX = 4;
    // With kLZ77None, LZ77 is not even tried. For now, this is only used for 1-color images.
    public static final int K_LZ77_NONE = 8;

    // Minimum number of pixels for which it is cheaper to encode a distance + length instead of each pixel as a literal.
    private static final int MIN_LENGTH = 4;
    // Compute an LZ77 by forcing matches to happen within a given distance cost. We therefore limit the algorithm to the
    // lowest 32 values in the PlaneCode definition.
    private static final int WINDOW_OFFSETS_SIZE_MAX = 32;

    private static final int[] PLANE_TO_CODE_LUT = { //
            96, 73, 55, 39, 23, 13, 5, 1, 255, 255, 255, 255, 255, 255, 255, 255, //
            101, 78, 58, 42, 26, 16, 8, 2, 0, 3, 9, 17, 27, 43, 59, 79, //
            102, 86, 62, 46, 32, 20, 10, 6, 4, 7, 11, 21, 33, 47, 63, 87, //
            105, 90, 70, 52, 37, 28, 18, 14, 12, 15, 19, 29, 38, 53, 71, 91, //
            110, 99, 82, 66, 48, 35, 30, 24, 22, 25, 31, 36, 49, 67, 83, 100, //
            115, 108, 94, 76, 64, 50, 44, 40, 34, 41, 45, 51, 65, 77, 95, 109, //
            118, 113, 103, 92, 80, 68, 60, 56, 54, 57, 61, 69, 81, 93, 104, 114, //
            119, 116, 111, 106, 97, 88, 84, 74, 72, 75, 85, 89, 98, 107, 112, 117 };

    private BackwardReferences() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/backward_references_enc.c VP8LDistanceToPlaneCode
     */
    public static int distanceToPlaneCode(int xsize, int dist) {
        final int yoffset = dist / xsize;
        final int xoffset = dist - yoffset * xsize;
        int code = dist + 120;
        if (xoffset <= 8 && yoffset < 8) {
            code = PLANE_TO_CODE_LUT[yoffset * 16 + 8 - xoffset] + 1;
        } else if (xoffset > xsize - 8 && yoffset < 7) {
            code = PLANE_TO_CODE_LUT[(yoffset + 1) * 16 + 8 + (xsize - xoffset)] + 1;
        }
        return code;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c AddSingleLiteral
     */
    private static void addSingleLiteral(int pixel, boolean useColorCache, ColorCache hashers, BackwardRefs refs) {
        long v;
        if (useColorCache) {
            final int key = hashers.index(pixel);
            if (hashers.lookup(key) == pixel) {
                v = PixOrCopy.createCacheIdx(key);
            } else {
                v = PixOrCopy.createLiteral(pixel);
                hashers.set(key, pixel);
            }
        } else {
            v = PixOrCopy.createLiteral(pixel);
        }
        refs.add(v);
    }

    /**
     * @libwebp src/enc/backward_references_enc.c BackwardReferencesRle
     */
    static void backwardReferencesRle(int xsize, int ysize, int[] argb, int cacheBits, BackwardRefs refs) {
        final int pixCount = xsize * ysize;
        final boolean useColorCache = cacheBits > 0;
        final ColorCache hashers = useColorCache ? new ColorCache(cacheBits) : null;
        refs.clear();
        // Add first pixel as literal.
        addSingleLiteral(argb[0], useColorCache, hashers, refs);
        int i = 1;
        while (i < pixCount) {
            final int maxLen = HashChain.maxFindCopyLength(pixCount - i);
            final int rleLen = HashChain.findMatchLength(argb, i, i - 1, 0, maxLen);
            final int prevRowLen = (i < xsize) ? 0 : HashChain.findMatchLength(argb, i, i - xsize, 0, maxLen);
            if (rleLen >= prevRowLen && rleLen >= MIN_LENGTH) {
                refs.add(PixOrCopy.createCopy(1, rleLen));
                // We don't need to update the color cache here since it is always the same pixel being copied, and that
                // does not change the color cache state.
                i += rleLen;
            } else if (prevRowLen >= MIN_LENGTH) {
                refs.add(PixOrCopy.createCopy(xsize, prevRowLen));
                if (useColorCache) {
                    hashers.insert(argb, i, i + prevRowLen);
                }
                i += prevRowLen;
            } else {
                addSingleLiteral(argb[i], useColorCache, hashers, refs);
                i++;
            }
        }
    }

    /**
     * @libwebp src/enc/backward_references_enc.c BackwardReferencesLz77
     */
    static void backwardReferencesLz77(int xsize, int ysize, int[] argb, int cacheBits, HashChain hashChain, BackwardRefs refs) {
        int iLastCheck = -1;
        final boolean useColorCache = cacheBits > 0;
        final int pixCount = xsize * ysize;
        final ColorCache hashers = useColorCache ? new ColorCache(cacheBits) : null;
        refs.clear();
        for (int i = 0; i < pixCount;) {
            // Alternative#1: Code the pixels starting at 'i' using backward reference.
            final int offset = hashChain.findOffset(i);
            int len = hashChain.findLength(i);
            if (len >= MIN_LENGTH) {
                final int lenIni = len;
                int maxReach = 0;
                final int jMax = (i + lenIni >= pixCount) ? pixCount - 1 : i + lenIni;
                // Only start from what we have not checked already.
                iLastCheck = Math.max(i, iLastCheck);
                // We know the best match for the current pixel but we try to find the best matches for the current pixel
                // AND the next one combined. The naive method would use the intervals:
                // [i,i+len) + [i+len, length of best match at i+len)
                // while we check if we can use:
                // [i,j) (where j<=i+len) + [j, length of best match at j)
                for (int j = iLastCheck + 1; j <= jMax; ++j) {
                    final int lenJ = hashChain.findLength(j);
                    final int reach = j + (lenJ >= MIN_LENGTH ? lenJ : 1);  // 1 for single literal.
                    if (reach > maxReach) {
                        len = j - i;
                        maxReach = reach;
                        if (maxReach >= pixCount) {
                            break;
                        }
                    }
                }
            } else {
                len = 1;
            }
            // Go with literal or backward reference.
            if (len == 1) {
                addSingleLiteral(argb[i], useColorCache, hashers, refs);
            } else {
                refs.add(PixOrCopy.createCopy(offset, len));
                if (useColorCache) {
                    hashers.insert(argb, i, i + len);
                }
            }
            i += len;
        }
    }

    /**
     * Figure out the window offsets around a pixel. They are stored in a spiraling order around the pixel as defined by
     * VP8LDistanceToPlaneCode.
     *
     * @return the number of window offsets
     * @libwebp src/enc/backward_references_enc.c part of BackwardReferencesLz77Box
     */
    private static int windowOffsets(int xsize, int[] windowOffsets) {
        for (int y = 0; y <= 6; ++y) {
            for (int x = -6; x <= 6; ++x) {
                final int offset = y * xsize + x;
                // Ignore offsets that bring us after the pixel.
                if (offset > 0) {
                    final int planeCode = distanceToPlaneCode(xsize, offset) - 1;
                    if (planeCode < WINDOW_OFFSETS_SIZE_MAX) {
                        windowOffsets[planeCode] = offset;
                    }
                }
            }
        }
        // For narrow images, not all plane codes are reached, so remove those.
        int windowOffsetsSize = 0;
        for (int i = 0; i < WINDOW_OFFSETS_SIZE_MAX; ++i) {
            if (windowOffsets[i] != 0) {
                windowOffsets[windowOffsetsSize++] = windowOffsets[i];
            }
        }
        return windowOffsetsSize;
    }

    /**
     * Given a pixel P, find the offsets that reach pixels unreachable from P-1 with any of the offsets in
     * window_offsets[].
     *
     * @return the number of new window offsets
     * @libwebp src/enc/backward_references_enc.c part of BackwardReferencesLz77Box
     */
    private static int windowOffsetsNew(int[] windowOffsets, int windowOffsetsSize, int[] windowOffsetsNew) {
        int windowOffsetsNewSize = 0;
        for (int i = 0; i < windowOffsetsSize; ++i) {
            boolean isReachable = false;
            for (int j = 0; j < windowOffsetsSize && !isReachable; ++j) {
                isReachable = windowOffsets[i] == windowOffsets[j] + 1;
            }
            if (!isReachable) {
                windowOffsetsNew[windowOffsetsNewSize] = windowOffsets[i];
                ++windowOffsetsNewSize;
            }
        }
        return windowOffsetsNewSize;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c BackwardReferencesLz77Box
     */
    static void backwardReferencesLz77Box(int xsize, int ysize, int[] argb, int cacheBits, HashChain hashChainBest,
            HashChain hashChain, BackwardRefs refs) {
        final int pixCount = xsize * ysize;
        final var windowOffsets = new int[WINDOW_OFFSETS_SIZE_MAX];
        final var windowOffsetsNew = new int[WINDOW_OFFSETS_SIZE_MAX];
        // counts[i] counts how many times a pixel is repeated starting at position i.
        final var counts = new int[pixCount];
        counts[pixCount - 1] = 1;
        for (int i = pixCount - 2; i >= 0; --i) {
            if (argb[i] == argb[i + 1]) {
                // Max out the counts to MAX_LENGTH.
                counts[i] = counts[i + 1] + (counts[i + 1] != MAX_LENGTH ? 1 : 0);
            } else {
                counts[i] = 1;
            }
        }
        final int windowOffsetsSize = windowOffsets(xsize, windowOffsets);
        final int windowOffsetsNewSize = windowOffsetsNew(windowOffsets, windowOffsetsSize, windowOffsetsNew);
        int bestOffsetPrev = -1;
        int bestLengthPrev = -1;
        hashChain.set(0, 0, 0);
        for (int i = 1; i < pixCount; ++i) {
            int bestLength = hashChainBest.findLength(i);
            int bestOffset = 0;
            boolean doCompute = true;
            if (bestLength >= MAX_LENGTH) {
                // Do not recompute the best match if we already have a maximal one in the window.
                bestOffset = hashChainBest.findOffset(i);
                for (int ind = 0; ind < windowOffsetsSize && doCompute; ++ind) {
                    doCompute = bestOffset != windowOffsets[ind];
                }
            }
            if (doCompute) {
                // Figure out if we should use the offset/length from the previous pixel as an initial guess and therefore
                // only inspect the offsets in window_offsets_new[].
                final boolean usePrev = (bestLengthPrev > 1) && (bestLengthPrev < MAX_LENGTH);
                final int[] offsets = usePrev ? windowOffsetsNew : windowOffsets;
                final int numInd = usePrev ? windowOffsetsNewSize : windowOffsetsSize;
                bestLength = usePrev ? bestLengthPrev - 1 : 0;
                bestOffset = usePrev ? bestOffsetPrev : 0;
                // Find the longest match in a window around the pixel.
                for (int ind = 0; ind < numInd; ++ind) {
                    final int currLength = boxMatchLength(argb, counts, pixCount, i, i - offsets[ind]);
                    if (bestLength < currLength) {
                        bestOffset = offsets[ind];
                        if (currLength >= MAX_LENGTH) {
                            bestLength = MAX_LENGTH;
                            break;
                        }
                        bestLength = currLength;
                    }
                }
            }
            if (bestLength <= MIN_LENGTH) {
                hashChain.set(i, 0, 0);
                bestOffsetPrev = 0;
                bestLengthPrev = 0;
            } else {
                hashChain.set(i, bestOffset, bestLength);
                bestOffsetPrev = bestOffset;
                bestLengthPrev = bestLength;
            }
        }
        hashChain.set(0, 0, 0);
        backwardReferencesLz77(xsize, ysize, argb, cacheBits, hashChain, refs);
    }

    /**
     * The longest match between the pixels at i and at j_offset is the sum of how many times each pixel is repeated.
     *
     * @return the length of the match, 0 if the first pixels differ or j_offset is out of the image
     * @libwebp src/enc/backward_references_enc.c part of BackwardReferencesLz77Box
     */
    private static int boxMatchLength(int[] argb, int[] counts, int pixCount, int i, int startOffset) {
        int currLength = 0;
        if (startOffset >= 0 && argb[startOffset] == argb[i]) {
            int j = i;
            int jOffset = startOffset;
            do {
                final int countsJOffset = counts[jOffset];
                final int countsJ = counts[j];
                if (countsJOffset != countsJ) {
                    currLength += Math.min(countsJOffset, countsJ);
                    break;
                }
                // The same color is repeated counts_pos times at j_offset and j.
                currLength += countsJOffset;
                jOffset += countsJOffset;
                j += countsJOffset;
            } while (currLength <= MAX_LENGTH && j < pixCount && argb[jOffset] == argb[j]);
        }
        return currLength;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c BackwardReferences2DLocality
     */
    static void backwardReferences2DLocality(int xsize, BackwardRefs refs) {
        for (int i = 0; i < refs.size(); ++i) {
            final long v = refs.get(i);
            if (PixOrCopy.isCopy(v)) {
                final int dist = PixOrCopy.argbOrDistance(v);
                refs.set(i, PixOrCopy.withArgbOrDistance(v, distanceToPlaneCode(xsize, dist)));
            }
        }
    }

    /**
     * Evaluate optimal cache bits for the local color cache. 'bestCacheBits' sets the maximum cache bits to use
     * (passing 0 implies disabling the local color cache). The local color cache is also disabled for the lower (<= 25)
     * quality.
     *
     * @return the best cache bits
     * @libwebp src/enc/backward_references_enc.c CalculateBestCacheSize
     */
    static int calculateBestCacheSize(int[] argb, int quality, BackwardRefs refs, int bestCacheBits) {
        final int cacheBitsMax = (quality <= 25) ? 0 : bestCacheBits;
        int result = 0;
        if (cacheBitsMax != 0) {
            final var histos = new Histogram[cacheBitsMax + 1];
            final var hashers = new ColorCache[cacheBitsMax + 1];
            for (int i = 0; i <= cacheBitsMax; ++i) {
                histos[i] = new Histogram(i);
                histos[i].init(i, true);
                hashers[i] = i == 0 ? null : new ColorCache(i);
            }
            countForEachCacheSize(argb, refs, cacheBitsMax, histos, hashers);
            long entropyMin = -1L;
            for (int i = 0; i <= cacheBitsMax; ++i) {
                final long entropy = histos[i].estimateBits();
                if (i == 0 || Long.compareUnsigned(entropy, entropyMin) < 0) {
                    entropyMin = entropy;
                    result = i;
                }
            }
        }
        return result;
    }

    /**
     * Find the cache_bits giving the lowest entropy. The search is done in a brute-force way as the function (entropy
     * w.r.t cache_bits) can be anything in practice.
     *
     * @libwebp src/enc/backward_references_enc.c part of CalculateBestCacheSize
     */
    private static void countForEachCacheSize(int[] argb, BackwardRefs refs, int cacheBitsMax, Histogram[] histos,
            ColorCache[] hashers) {
        int pixel = 0;
        for (int r = 0; r < refs.size(); ++r) {
            final long v = refs.get(r);
            if (PixOrCopy.isLiteral(v)) {
                final int pix = argb[pixel++];
                final int a = pix >>> 24;
                final int red = (pix >> 16) & 0xff;
                final int g = (pix >> 8) & 0xff;
                final int b = pix & 0xff;
                // The keys of the caches can be derived from the longest one.
                int key = ColorCache.hashPix(pix, 32 - cacheBitsMax);
                // Do not use the color cache for cache_bits = 0.
                ++histos[0].blue()[b];
                ++histos[0].literal()[g];
                ++histos[0].red()[red];
                ++histos[0].alpha()[a];
                // Deal with cache_bits > 0.
                for (int i = cacheBitsMax; i >= 1; --i, key >>= 1) {
                    if (hashers[i].lookup(key) == pix) {
                        ++histos[i].literal()[NUM_LITERAL_CODES + NUM_LENGTH_CODES + key];
                    } else {
                        hashers[i].set(key, pix);
                        ++histos[i].blue()[b];
                        ++histos[i].literal()[g];
                        ++histos[i].red()[red];
                        ++histos[i].alpha()[a];
                    }
                }
            } else {
                // We should compute the contribution of the (distance,length) histograms but those are the same
                // independently from the cache size. As those constant contributions are in the end added to the other
                // histogram contributions, we can ignore them, except for the length prefix that is part of the
                // 'literal' histogram.
                int len = PixOrCopy.length(v);
                int argbPrev = argb[pixel] ^ 0xffffffff;
                final int code = PrefixCodes.code(len);
                for (int i = 0; i <= cacheBitsMax; ++i) {
                    ++histos[i].literal()[NUM_LITERAL_CODES + code];
                }
                // Update the color caches.
                do {
                    if (argb[pixel] != argbPrev) {
                        // Efficiency: insert only if the color changes.
                        int key = ColorCache.hashPix(argb[pixel], 32 - cacheBitsMax);
                        for (int i = cacheBitsMax; i >= 1; --i, key >>= 1) {
                            hashers[i].set(key, argb[pixel]);
                        }
                        argbPrev = argb[pixel];
                    }
                    pixel++;
                } while (--len != 0);
            }
        }
    }

    /**
     * Update (in-place) backward references for specified cache_bits.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsWithLocalCache
     */
    static void backwardRefsWithLocalCache(int[] argb, int cacheBits, BackwardRefs refs) {
        int pixelIndex = 0;
        final var hashers = new ColorCache(cacheBits);
        for (int r = 0; r < refs.size(); ++r) {
            final long v = refs.get(r);
            if (PixOrCopy.isLiteral(v)) {
                final int argbLiteral = PixOrCopy.argbOrDistance(v);
                final int ix = hashers.contains(argbLiteral);
                if (ix >= 0) {
                    // hashers contains argb_literal
                    refs.set(r, PixOrCopy.createCacheIdx(ix));
                } else {
                    hashers.insert(argbLiteral);
                }
                ++pixelIndex;
            } else {
                // refs was created without local cache, so it can not have cache indexes.
                hashers.insert(argb, pixelIndex, pixelIndex + PixOrCopy.length(v));
                pixelIndex += PixOrCopy.length(v);
            }
        }
    }

    /**
     * @return the cache bits, always 0
     * @libwebp src/enc/backward_references_enc.c GetBackwardReferencesLowEffort
     */
    private static int backwardReferencesLowEffort(int width, int height, int[] argb, HashChain hashChain, BackwardRefs refsLz77) {
        backwardReferencesLz77(width, height, argb, 0, hashChain, refsLz77);
        backwardReferences2DLocality(width, refsLz77);
        return 0;
    }

    /**
     * Index 0 of the best results is for a color cache, index 1 for no cache (if needed).
     */
    private static final class Best {
        private final int[] lz77Types = { 0, 0 };
        private final long[] bitCosts = { -1L, -1L };  // WEBP_UINT64_MAX
        private int cacheBits;
    }

    /**
     * @return the best cache bits
     * @libwebp src/enc/backward_references_enc.c GetBackwardReferences
     */
    private static int backwardReferences(int width, int height, int[] argb, int quality, int lz77TypesToTry, int cacheBitsMax,
            boolean doNoCache, HashChain hashChain, BackwardRefs[] refs) {
        final var histo = new Histogram(MAX_COLOR_CACHE_BITS);
        final BackwardRefs refsTmp = refs[doNoCache ? 2 : 1];
        final var best = new Best();
        HashChain hashChainBox = null;
        int typesToTry = lz77TypesToTry;
        for (int lz77Type = 1; typesToTry != 0; typesToTry &= ~lz77Type, lz77Type <<= 1) {
            if ((typesToTry & lz77Type) != 0) {
                if (lz77Type == K_LZ77_BOX) {
                    hashChainBox = new HashChain(width * height);
                }
                computeLz77(lz77Type, width, height, argb, hashChain, hashChainBox, refsTmp);
                evaluateLz77(lz77Type, argb, quality, cacheBitsMax, doNoCache, histo, refs, refsTmp, best);
            }
        }
        // Improve on simple LZ77 but only for high quality (TraceBackwards is costly).
        boolean done = false;
        for (int i = 1; i >= 0 && !done; --i) {
            if (i == 0 || doNoCache) {
                if ((best.lz77Types[i] == K_LZ77_STANDARD || best.lz77Types[i] == K_LZ77_BOX) && quality >= 25) {
                    final HashChain hashChainTmp = (best.lz77Types[i] == K_LZ77_STANDARD) ? hashChain : hashChainBox;
                    final int cacheBits = (i == 1) ? 0 : best.cacheBits;
                    TraceBackwards.backwardReferencesTraceBackwards(width, height, argb, cacheBits, hashChainTmp, refs[i], refsTmp);
                    histo.create(refsTmp, cacheBits);
                    final long bitCostTrace = histo.estimateBits();
                    if (Long.compareUnsigned(bitCostTrace, best.bitCosts[i]) < 0) {
                        refsTmp.swap(refs[i]);
                    }
                }
                backwardReferences2DLocality(width, refs[i]);
                if (i == 1 && best.lz77Types[0] == best.lz77Types[1] && best.cacheBits == 0) {
                    // If the best cache size is 0 and we have the same best LZ77, just copy the data over and stop here.
                    refs[0].cloneFrom(refs[1]);
                    done = true;
                }
            }
        }
        return best.cacheBits;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c part of GetBackwardReferences
     */
    private static void computeLz77(int lz77Type, int width, int height, int[] argb, HashChain hashChain, HashChain hashChainBox,
            BackwardRefs refsTmp) {
        if (lz77Type == K_LZ77_RLE) {
            backwardReferencesRle(width, height, argb, 0, refsTmp);
        } else if (lz77Type == K_LZ77_STANDARD) {
            // Compute LZ77 with no cache (0 bits), as the ideal LZ77 with a color cache is not that different in
            // practice.
            backwardReferencesLz77(width, height, argb, 0, hashChain, refsTmp);
        } else {
            backwardReferencesLz77Box(width, height, argb, 0, hashChain, hashChainBox, refsTmp);
        }
    }

    /**
     * Start with the no color cache case, then try with a color cache.
     *
     * @libwebp src/enc/backward_references_enc.c part of GetBackwardReferences
     */
    private static void evaluateLz77(int lz77Type, int[] argb, int quality, int cacheBitsMax, boolean doNoCache, Histogram histo,
            BackwardRefs[] refs, BackwardRefs refsTmp, Best best) {
        long bitCost = 0;
        for (int i = 1; i >= 0; --i) {
            if (i == 0 || doNoCache) {
                int cacheBits = (i == 1) ? 0 : cacheBitsMax;
                if (i == 0) {
                    // Try with a color cache.
                    cacheBits = calculateBestCacheSize(argb, quality, refsTmp, cacheBits);
                    if (cacheBits > 0) {
                        backwardRefsWithLocalCache(argb, cacheBits, refsTmp);
                    }
                }
                // When i == 0 && do_no_cache && cache_bits == 0, no need to re-compute bit_cost as it was computed at
                // i == 1.
                if (!(i == 0 && doNoCache && cacheBits == 0)) {
                    histo.create(refsTmp, cacheBits);
                    bitCost = histo.estimateBits();
                }
                if (Long.compareUnsigned(bitCost, best.bitCosts[i]) < 0) {
                    if (i == 1) {
                        // Do not swap as the full cache analysis would have the wrong VP8LBackwardRefs to start with.
                        refs[1].cloneFrom(refsTmp);
                    } else {
                        refsTmp.swap(refs[0]);
                    }
                    best.bitCosts[i] = bitCost;
                    best.lz77Types[i] = lz77Type;
                    if (i == 0) {
                        best.cacheBits = cacheBits;
                    }
                }
            }
        }
    }

    /**
     * Evaluates best possible backward references for specified quality. 'cacheBitsMax' sets the maximum cache bits to
     * use (passing 0 implies disabling the local color cache). If do_no_cache == 0, refs is an array of 2 values and the
     * best VP8LBackwardRefs is put in the first element. If do_no_cache != 0, refs is an array of 3 values and the best
     * VP8LBackwardRefs is put in the first element, the best value with no-cache in the second element. In both cases,
     * the last element is used as temporary internally.
     *
     * @return the optimal cache bits for the refs in refs[0]
     * @libwebp src/enc/backward_references_enc.c VP8LGetBackwardReferences
     */
    public static int getBackwardReferences(int width, int height, int[] argb, int quality, boolean lowEffort, int lz77TypesToTry,
            int cacheBitsMax, boolean doNoCache, HashChain hashChain, BackwardRefs[] refs, Progress progress, int percentRange)
            throws WebPEncodingException {
        int cacheBitsBest;
        if (lowEffort) {
            cacheBitsBest = backwardReferencesLowEffort(width, height, argb, hashChain, refs[0]);
        } else {
            cacheBitsBest = backwardReferences(width, height, argb, quality, lz77TypesToTry, cacheBitsMax, doNoCache, hashChain, refs);
        }
        progress.report(progress.percent() + percentRange);
        return cacheBitsBest;
    }
}
