/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8i_enc.h, src/enc/token_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import java.util.ArrayList;
import java.util.List;

import com.soberlemur.webp.internal.bits.Vp8BitWriter;

import static com.soberlemur.webp.internal.lossy.Costs.bitCost;
import static com.soberlemur.webp.internal.lossy.Costs.encBand;
import static com.soberlemur.webp.internal.lossy.Costs.recordStats;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_BANDS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_CTX;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_PROBAS;

/**
 * Paginated token buffer: tokens are written in pages to reduce the number of copies. A page is a {@code char[]} of
 * {@code page_size} tokens filled from its end, like C's {@code tokens[--left]}; the token data is not preceded by a
 * {@code next} pointer, the pages are kept in order in a list. A failed page allocation is an
 * {@link OutOfMemoryError}, so there is no {@code error} flag.
 *
 * @libwebp src/enc/vp8i_enc.h VP8TBuffer
 */
final class TokenBuffer {

    private static final int MIN_PAGE_SIZE = 8192;  // minimum number of token per page
    private static final int FIXED_PROBA_BIT = 1 << 14;

    // token_t: bit #15: bit value, bit #14: flags for constant proba or idx, bits #0..13: slot or constant proba
    private final List<char[]> pages = new ArrayList<>();
    private char[] tokens;  // set to the last page
    private int left;  // how many free tokens left before the page is full
    private final int pageSize;  // number of tokens per page

    /**
     * @libwebp src/enc/token_enc.c VP8TBufferInit
     */
    TokenBuffer(int pageSize) {
        this.pageSize = (pageSize < MIN_PAGE_SIZE) ? MIN_PAGE_SIZE : pageSize;
    }

    /**
     * Drops all the pages.
     *
     * @libwebp src/enc/token_enc.c VP8TBufferClear
     */
    void clear() {
        pages.clear();
        tokens = null;
        left = 0;
    }

    /**
     * @libwebp src/enc/token_enc.c TBufferNewPage
     */
    private void newPage() {
        final char[] page = new char[pageSize];
        pages.add(page);
        left = pageSize;
        tokens = page;
    }

    /**
     * @libwebp src/enc/token_enc.c TOKEN_ID
     */
    private static int tokenId(int t, int b, int ctx) {
        return NUM_PROBAS * ((ctx) + NUM_CTX * ((b) + NUM_BANDS * (t)));
    }

    /**
     * @param probaIdx the index of the probability in the flattened {@code coeffs}
     * @param stats    the index of the statistics to record in {@code statsArray}
     * @return {@code bit}
     * @libwebp src/enc/token_enc.c AddToken
     */
    private int addToken(int bit, int probaIdx, int[] statsArray, int stats) {
        assert probaIdx < FIXED_PROBA_BIT;
        assert bit <= 1;
        if (left <= 0) {
            newPage();
        }
        final int slot = --left;
        tokens[slot] = (char) ((bit << 15) | probaIdx);
        recordStats(bit, statsArray, stats);
        return bit;
    }

    /**
     * @libwebp src/enc/token_enc.c AddConstantToken
     */
    private void addConstantToken(int bit, int proba) {
        assert proba < 256;
        assert bit <= 1;
        if (left <= 0) {
            newPage();
        }
        final int slot = --left;
        tokens[slot] = (char) ((bit << 15) | FIXED_PROBA_BIT | proba);
    }

    private static int bit(boolean value) {
        return value ? 1 : 0;
    }

    /**
     * Records the tokens of the residual {@code res} under context {@code ctx}.
     *
     * @return true if the residual has a non-zero coefficient
     * @libwebp src/enc/token_enc.c VP8RecordCoeffTokens
     */
    boolean recordCoeffTokens(int ctx, Vp8Residual res) {
        final short[] coeffs = res.coeffs();
        final int coeffsIndex = res.coeffsIndex();
        final int coeffType = res.coeffType();
        final int last = res.last();
        final int[] stats = res.stats();
        int n = res.first();
        int baseId = tokenId(coeffType, n, ctx);
        // should be stats[VP8EncBands[n]], but it's equivalent for n=0 or 1
        int s = res.statsIndex(n, ctx);
        boolean nonZero = addToken(bit(last >= 0), baseId, stats, s) != 0;
        boolean eob = !nonZero;
        while (n < 16 && !eob) {
            final int c = coeffs[coeffsIndex + n++];
            final boolean sign = c < 0;
            final int v = sign ? -c : c;
            if (addToken(bit(v != 0), baseId + 1, stats, s + 1) == 0) {
                baseId = tokenId(coeffType, encBand(n), 0);  // ctx=0
                s = res.statsIndex(encBand(n), 0);
            } else {
                if (addToken(bit(v > 1), baseId + 2, stats, s + 2) == 0) {
                    baseId = tokenId(coeffType, encBand(n), 1);  // ctx=1
                    s = res.statsIndex(encBand(n), 1);
                } else {
                    recordLevelTokens(v, baseId, stats, s);
                    baseId = tokenId(coeffType, encBand(n), 2);  // ctx=2
                    s = res.statsIndex(encBand(n), 2);
                }
                addConstantToken(bit(sign), 128);
                eob = n == 16 || addToken(bit(n <= last), baseId, stats, s) == 0;  // EOB
            }
        }
        return nonZero;
    }

    /**
     * The tokens of a level {@code v > 1}.
     *
     * @libwebp src/enc/token_enc.c part of VP8RecordCoeffTokens
     */
    private void recordLevelTokens(int v, int baseId, int[] stats, int s) {
        if (addToken(bit(v > 4), baseId + 3, stats, s + 3) == 0) {
            if (addToken(bit(v != 2), baseId + 4, stats, s + 4) != 0) {
                addToken(bit(v == 4), baseId + 5, stats, s + 5);
            }
        } else if (addToken(bit(v > 10), baseId + 6, stats, s + 6) == 0) {
            if (addToken(bit(v > 6), baseId + 7, stats, s + 7) == 0) {
                addConstantToken(bit(v == 6), 159);
            } else {
                addConstantToken(bit(v >= 9), 165);
                addConstantToken(bit((v & 1) == 0), 145);
            }
        } else {
            recordCategoryTokens(v - 3, baseId, stats, s);
        }
    }

    /**
     * The tokens of a level {@code v > 10}, as {@code residue = v - 3}: the category and its extra bits.
     *
     * @libwebp src/enc/token_enc.c part of VP8RecordCoeffTokens
     */
    private void recordCategoryTokens(int residue, int baseId, int[] stats, int s) {
        final int mask;
        final int category;
        final int extra;
        if (residue < (8 << 1)) {  // VP8Cat3  (3b)
            addToken(0, baseId + 8, stats, s + 8);
            addToken(0, baseId + 9, stats, s + 9);
            extra = residue - (8 << 0);
            mask = 1 << 2;
            category = 3;
        } else if (residue < (8 << 2)) {  // VP8Cat4  (4b)
            addToken(0, baseId + 8, stats, s + 8);
            addToken(1, baseId + 9, stats, s + 9);
            extra = residue - (8 << 1);
            mask = 1 << 3;
            category = 4;
        } else {
            addToken(1, baseId + 8, stats, s + 8);
            if (residue < (8 << 3)) {  // VP8Cat5  (5b)
                addToken(0, baseId + 10, stats, s + 10);
                extra = residue - (8 << 2);
                mask = 1 << 4;
                category = 5;
            } else {  // VP8Cat6 (11b)
                addToken(1, baseId + 10, stats, s + 10);
                extra = residue - (8 << 3);
                mask = 1 << 10;
                category = 6;
            }
        }
        int t = 0;
        for (int m = mask; m != 0; m >>= 1) {
            addConstantToken(bit((extra & m) != 0), CoeffCoding.catProba(category, t++));
        }
    }

    /**
     * Final coding pass, with known probabilities.
     *
     * @param probas the flattened {@code coeffs} probabilities
     * @libwebp src/enc/token_enc.c VP8EmitTokens
     */
    void emitTokens(Vp8BitWriter bw, int[] probas, boolean finalPass) {
        for (int i = 0; i < pages.size(); ++i) {
            final char[] page = pages.get(i);
            final int last = (i == pages.size() - 1) ? left : 0;
            int n = pageSize;
            while (n-- > last) {
                final int token = page[n];
                final int bit = (token >> 15) & 1;
                if ((token & FIXED_PROBA_BIT) != 0) {
                    bw.putBit(bit, token & 0xff);  // constant proba
                } else {
                    bw.putBit(bit, probas[token & 0x3fff]);
                }
            }
        }
        if (finalPass) {  // always true: VP8EmitTokens is only called for the final pass
            pages.clear();
        }
    }

    /**
     * Size estimation.
     *
     * @param probas the flattened {@code coeffs} probabilities
     * @libwebp src/enc/token_enc.c VP8EstimateTokenSize
     */
    long estimateTokenSize(int[] probas) {
        long size = 0;
        for (int i = 0; i < pages.size(); ++i) {
            final char[] page = pages.get(i);
            final int last = (i == pages.size() - 1) ? left : 0;
            int n = pageSize;
            while (n-- > last) {
                final int token = page[n];
                final int bit = token & (1 << 15);
                if ((token & FIXED_PROBA_BIT) != 0) {
                    size += bitCost(bit, token & 0xff);
                } else {
                    size += bitCost(bit, probas[token & 0x3fff]);
                }
            }
        }
        return size;
    }
}
