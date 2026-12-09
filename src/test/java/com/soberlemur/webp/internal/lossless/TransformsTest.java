/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 *Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
 *
 *1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
 *
 *2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
 *
 *3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
 *
 *THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES 
 *OF MERCHANTABILITY AND FITNESS FOR A  *PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, 
 *INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED  TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;  
 *OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING   
 *NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.lossless.dsp.ColorTransformDsp;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;

/**
 * Each VP8L transform, checked by inverting it as the decoder does (RFC 9649 §4): subtract green, predictor, cross
 * color and color indexing. The inverses are written here from the specification, independently of the port.
 */
class TransformsTest {

    private static int[] smoothImage(int width, int height, long seed, boolean alpha) {
        var random = new SplitMix64(seed);
        var argb = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = (x * 7 + y * 3 + random.nextInt(9)) & 0xff;
                int g = (x * 2 + y * 5 + random.nextInt(5)) & 0xff;
                int b = (r + g + random.nextInt(17)) & 0xff;
                int a = alpha ? (random.chance(20) ? 0 : (x * y + random.nextInt(3)) & 0xff) : 0xff;
                argb[y * width + x] = a << 24 | r << 16 | g << 8 | b;
            }
        }
        return argb;
    }

    // --- subtract green -------------------------------------------------------------------------------------------

    @Test
    void subtractGreen() {
        var argb = new int[] { 0xff102030, 0x80ff0001, 0x00000000, 0x12345678 };
        var original = argb.clone();
        ColorTransformDsp.subtractGreenFromBlueAndRed(argb, 0, argb.length);
        // red 0x10 - 0x20 and blue 0x30 - 0x20, modulo 256
        assertThat(argb[0]).isEqualTo(0xfff02010);
        for (int i = 0; i < argb.length; i++) {
            int green = (argb[i] >>> 8) & 0xff;
            int red = (((argb[i] >>> 16) & 0xff) + green) & 0xff;
            int blue = ((argb[i] & 0xff) + green) & 0xff;
            assertThat((argb[i] & 0xff00ff00) | red << 16 | blue).isEqualTo(original[i]);
        }
    }

    // --- predictor ------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}x{1} bits {2}..{3} low effort {4}")
    @CsvSource({ "1, 1, 2, 2, false", "1, 9, 2, 3, false", "9, 1, 2, 3, false", "37, 23, 2, 5, false", "64, 64, 3, 4, false",
            "100, 41, 2, 6, false", "37, 23, 4, 4, true" })
    void predictorTransformInverts(int width, int height, int minBits, int maxBits, boolean lowEffort) throws Exception {
        var original = smoothImage(width, height, width * 31L + height, true);
        var argb = original.clone();
        var image = new int[subSampleSize(width, 2) * subSampleSize(height, 2)];
        int bits = PredictorTransform.residualImage(width, height, minBits, maxBits, lowEffort, argb, new PredictorTransform.Scratch(width),
                image, 100, true, false, new Progress(null), 0);
        // VP8LOptimizeSampling may raise the bits up to MAX_TRANSFORM_BITS when the predictor image is uniform
        assertThat(bits).isBetween(minBits, PredictorTransform.MAX_TRANSFORM_BITS);
        assertThat(inversePredictor(argb, width, height, bits, image)).containsExactly(original);
    }

    @Test
    void predictorTransformMayDropTheColorOfTransparentPixels() throws Exception {
        int width = 40;
        int height = 30;
        var original = smoothImage(width, height, 5, true);
        var argb = original.clone();
        var image = new int[subSampleSize(width, 2) * subSampleSize(height, 2)];
        int bits = PredictorTransform.residualImage(width, height, 2, 4, false, argb, new PredictorTransform.Scratch(width), image, 100,
                false, false, new Progress(null), 0);
        var decoded = inversePredictor(argb, width, height, bits, image);
        for (int i = 0; i < original.length; i++) {
            if ((original[i] >>> 24) != 0) {
                assertThat(decoded[i]).as("pixel %d", i).isEqualTo(original[i]);
            } else {
                assertThat(decoded[i] >>> 24).as("alpha of pixel %d", i).isZero();
            }
        }
    }

    private static int[] inversePredictor(int[] residuals, int width, int height, int bits, int[] modes) {
        var out = new int[residuals.length];
        int tilesPerRow = subSampleSize(width, bits);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int prediction;
                if (y == 0) {
                    prediction = x == 0 ? 0xff000000 : out[i - 1];
                } else if (x == 0) {
                    prediction = out[i - width];
                } else {
                    int mode = (modes[(y >> bits) * tilesPerRow + (x >> bits)] >>> 8) & 0xf;
                    // the top-right of the rightmost pixel is the leftmost pixel of the current row
                    prediction = predict(mode, out[i - 1], out[i - width], out[i - width + 1], out[i - width - 1]);
                }
                out[i] = addPixels(residuals[i], prediction);
            }
        }
        return out;
    }

    private static int channel(int argb, int shift) {
        return (argb >>> shift) & 0xff;
    }

    private static int perChannel(int a, int b, java.util.function.IntBinaryOperator op) {
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            out |= (op.applyAsInt(channel(a, shift), channel(b, shift)) & 0xff) << shift;
        }
        return out;
    }

    private static int addPixels(int a, int b) {
        return perChannel(a, b, Integer::sum);
    }

    private static int average2(int a, int b) {
        return perChannel(a, b, (x, y) -> (x + y) / 2);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    private static int predict(int mode, int l, int t, int tr, int tl) {
        return switch (mode) {
            case 0 -> 0xff000000;
            case 1 -> l;
            case 2 -> t;
            case 3 -> tr;
            case 4 -> tl;
            case 5 -> average2(average2(l, tr), t);
            case 6 -> average2(l, tl);
            case 7 -> average2(l, t);
            case 8 -> average2(tl, t);
            case 9 -> average2(t, tr);
            case 10 -> average2(average2(l, tl), average2(t, tr));
            case 11 -> select(l, t, tl);
            case 12 -> {
                int out = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    out |= clamp(channel(l, shift) + channel(t, shift) - channel(tl, shift)) << shift;
                }
                yield out;
            }
            case 13 -> {
                int avg = average2(l, t);
                int out = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int a = channel(avg, shift);
                    out |= clamp(a + (a - channel(tl, shift)) / 2) << shift;
                }
                yield out;
            }
            default -> throw new IllegalArgumentException("mode " + mode);
        };
    }

    private static int select(int l, int t, int tl) {
        int pl = 0;
        int pt = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int estimate = channel(l, shift) + channel(t, shift) - channel(tl, shift);
            pl += Math.abs(estimate - channel(l, shift));
            pt += Math.abs(estimate - channel(t, shift));
        }
        return pl < pt ? l : t;
    }

    // --- cross color ----------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}x{1} bits {2} quality {3}")
    @CsvSource({ "1, 1, 2, 75", "33, 17, 2, 75", "64, 40, 3, 100", "50, 50, 5, 0" })
    void crossColorTransformInverts(int width, int height, int bits, int quality) throws Exception {
        var original = smoothImage(width, height, bits * 1000L + quality, false);
        var argb = original.clone();
        var image = new int[subSampleSize(width, 2) * subSampleSize(height, 2)];
        int bestBits = CrossColorTransform.colorSpaceTransform(width, height, bits, quality, argb, image, new Progress(null), 0);
        int tilesPerRow = subSampleSize(width, bestBits);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int code = image[(y >> bestBits) * tilesPerRow + (x >> bestBits)];
                assertThat(inverseCrossColor(code, argb[y * width + x])).isEqualTo(original[y * width + x]);
            }
        }
    }

    private static int delta(int t, int c) {
        return ((byte) t * (byte) c) >> 5;
    }

    private static int inverseCrossColor(int code, int argb) {
        int greenToRed = code & 0xff;
        int greenToBlue = (code >>> 8) & 0xff;
        int redToBlue = (code >>> 16) & 0xff;
        int green = (argb >>> 8) & 0xff;
        int red = ((argb >>> 16) + delta(greenToRed, green)) & 0xff;
        int blue = (argb + delta(greenToBlue, green)) & 0xff;
        blue = (blue + delta(redToBlue, red)) & 0xff;
        return (argb & 0xff00ff00) | red << 16 | blue;
    }

    // --- color indexing -------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} colors")
    @ValueSource(ints = { 1, 2, 3, 4, 5, 11, 16, 17, 100, 256 })
    void colorIndexingInverts(int numColors) {
        int width = 29;
        int height = 7;
        var random = new SplitMix64(numColors);
        var palette = new int[numColors];
        for (int i = 0; i < numColors; i++) {
            // distinct colors; small palettes get distinct greens, large ones random values
            palette[i] = numColors <= 100 ? 0xff000000 | random.nextInt(1 << 16) << 16 | i << 8 | random.nextInt(256) : random.nextInt();
        }
        assertThat(Arrays.stream(palette).distinct().count()).isEqualTo(numColors);
        var argb = new int[width * height];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = palette[random.nextInt(numColors)];
        }
        int xbits = numColors <= 2 ? 3 : numColors <= 4 ? 2 : numColors <= 16 ? 1 : 0;
        int packedWidth = subSampleSize(width, xbits);
        var packed = new int[packedWidth * height];
        PaletteEncoder.applyPalette(argb, width, packed, packedWidth, palette, numColors, width, height, xbits);
        int bitsPerPixel = 8 >> xbits;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int green = (packed[y * packedWidth + (x >> xbits)] >>> 8) & 0xff;
                int index = (green >>> (bitsPerPixel * (x & ((1 << xbits) - 1)))) & ((1 << bitsPerPixel) - 1);
                assertThat(palette[index]).as("pixel %d,%d", x, y).isEqualTo(argb[y * width + x]);
                assertThat(packed[y * packedWidth + (x >> xbits)] & 0xffff00ff).isEqualTo(0xff000000);
            }
        }
    }
}
