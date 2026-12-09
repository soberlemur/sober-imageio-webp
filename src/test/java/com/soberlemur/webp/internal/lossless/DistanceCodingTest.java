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
 * Ported from libwebp src/dec/vp8l_dec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.internal.lossless.dsp.PrefixCodes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Backward reference distance coding: the 120-entry distance map (plane codes) and the prefix coding of lengths and
 * distances. The expected values come from the decoder side of libwebp ({@code kCodeToPlane} and
 * {@code PlaneCodeToDistance} in src/dec/vp8l_dec.c) and from RFC 9649 §5.2.2.
 */
class DistanceCodingTest {

    // src/dec/vp8l_dec.c kCodeToPlane: (yoffset << 4) | (8 - xoffset) of each plane code - 1.
    private static final int[] K_CODE_TO_PLANE = { 0x18, 0x07, 0x17, 0x19, 0x28, 0x06, 0x27, 0x29, 0x16, 0x1a, 0x26, 0x2a, 0x38, 0x05,
            0x37, 0x39, 0x15, 0x1b, 0x36, 0x3a, 0x25, 0x2b, 0x48, 0x04, 0x47, 0x49, 0x14, 0x1c, 0x35, 0x3b, 0x46, 0x4a, 0x24, 0x2c, 0x58,
            0x45, 0x4b, 0x34, 0x3c, 0x03, 0x57, 0x59, 0x13, 0x1d, 0x56, 0x5a, 0x23, 0x2d, 0x44, 0x4c, 0x55, 0x5b, 0x33, 0x3d, 0x68, 0x02,
            0x67, 0x69, 0x12, 0x1e, 0x66, 0x6a, 0x22, 0x2e, 0x54, 0x5c, 0x43, 0x4d, 0x65, 0x6b, 0x32, 0x3e, 0x78, 0x01, 0x77, 0x79, 0x53,
            0x5d, 0x11, 0x1f, 0x64, 0x6c, 0x42, 0x4e, 0x76, 0x7a, 0x21, 0x2f, 0x75, 0x7b, 0x31, 0x3f, 0x63, 0x6d, 0x52, 0x5e, 0x00, 0x74,
            0x7c, 0x41, 0x4f, 0x10, 0x20, 0x62, 0x6e, 0x30, 0x73, 0x7d, 0x51, 0x5f, 0x40, 0x72, 0x7e, 0x61, 0x6f, 0x50, 0x71, 0x7f, 0x60,
            0x70 };

    /**
     * @libwebp src/dec/vp8l_dec.c PlaneCodeToDistance (test oracle)
     */
    private static int planeCodeToDistance(int xsize, int planeCode) {
        if (planeCode > 120) {
            return planeCode - 120;
        }
        int distCode = K_CODE_TO_PLANE[planeCode - 1];
        int yoffset = distCode >> 4;
        int xoffset = 8 - (distCode & 0xf);
        int dist = yoffset * xsize + xoffset;
        return dist >= 1 ? dist : 1;  // dist < 1 can happen if xsize is very small
    }

    @ParameterizedTest(name = "xsize {0}")
    @ValueSource(ints = { 17, 18, 64, 100, 1000, 16383 })
    void everyPlaneCodeRoundTrips(int xsize) {
        assertThat(K_CODE_TO_PLANE).hasSize(120);
        for (int code = 1; code <= 120; code++) {
            int dist = planeCodeToDistance(xsize, code);
            assertThat(BackwardReferences.distanceToPlaneCode(xsize, dist)).as("plane code %d (distance %d)", code, dist).isEqualTo(code);
        }
    }

    @Test
    void distancesOutsideTheMapAreShiftedBy120() {
        int xsize = 100;
        // 9 pixels to the left on the same row, or 8 rows up: outside the 120-entry neighbourhood
        assertThat(BackwardReferences.distanceToPlaneCode(xsize, 9)).isEqualTo(9 + 120);
        assertThat(BackwardReferences.distanceToPlaneCode(xsize, 8 * xsize)).isEqualTo(8 * xsize + 120);
        assertThat(BackwardReferences.distanceToPlaneCode(xsize, 1_000_000)).isEqualTo(1_000_000 + 120);
    }

    @Test
    void decodedDistanceIsTheEncodedOne() {
        for (int xsize : new int[] { 1, 2, 5, 16, 17, 33, 300 }) {
            for (int dist = 1; dist < 20 * xsize + 50; dist++) {
                int code = BackwardReferences.distanceToPlaneCode(xsize, dist);
                assertThat(planeCodeToDistance(xsize, code)).as("xsize %d, distance %d, code %d", xsize, dist, code).isEqualTo(dist);
            }
        }
    }

    @Test
    void prefixCodesRoundTrip() {
        for (int value = 1; value <= (1 << 20) + 5; value++) {
            assertPrefixRoundTrip(value);
        }
        for (long value = 1L << 20; value < (1L << 30); value = value * 3 + 1) {
            assertPrefixRoundTrip((int) value);
        }
    }

    private static void assertPrefixRoundTrip(int value) {
        int code = PrefixCodes.code(value);
        int extraBits = PrefixCodes.extraBits(value);
        int extraBitsValue = PrefixCodes.extraBitsValue(value);
        // RFC 9649 §5.2.2: decoding of a prefix code and its extra bits
        int decoded;
        if (code < 4) {
            assertThat(extraBits).isZero();
            decoded = code + 1;
        } else {
            int expectedExtraBits = (code - 2) >> 1;
            assertThat(extraBits).as("extra bits of %d", value).isEqualTo(expectedExtraBits);
            int offset = (2 + (code & 1)) << expectedExtraBits;
            decoded = offset + extraBitsValue + 1;
        }
        assertThat(extraBitsValue).isBetween(0, (1 << extraBits) - 1);
        assertThat(decoded).as("prefix code %d for %d", code, value).isEqualTo(value);
    }

    @Test
    void prefixCodesOfTheLengthAndDistanceAlphabets() {
        // The largest length (4096) needs code 23 of the 24 length codes, the largest distance code is 39.
        assertThat(PrefixCodes.code(4096)).isEqualTo(23);
        assertThat(PrefixCodes.code(1 << 20)).isEqualTo(39);
        assertThat(PrefixCodes.code(1)).isZero();
        assertThat(PrefixCodes.code(5)).isEqualTo(4);
    }
}
