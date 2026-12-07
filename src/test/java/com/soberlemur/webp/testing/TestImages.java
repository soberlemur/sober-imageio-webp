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
package com.soberlemur.webp.testing;

/**
 * Deterministic synthetic images for tests and golden files.
 */
public final class TestImages {

    public enum Kind {
        /** random RGB, opaque */
        NOISE_RGB,
        /** random RGB and alpha */
        NOISE_RGBA,
        /** smooth RGB with an alpha ramp */
        GRADIENT_RGBA,
        /** smooth RGB, opaque */
        GRADIENT_RGB,
        /** 11 random colors with some transparency, in runs (palette of at most 16 colors) */
        PALETTE_SMALL,
        /** 230 random opaque colors over a smooth pattern (large palette) */
        PALETTE_LARGE,
        /** a single random color */
        SOLID
    }

    private TestImages() {
        // static factories only
    }

    public static Pam create(Kind kind, int width, int height, long seed) {
        return switch (kind) {
            case PALETTE_SMALL -> palette(width, height, seed, 11, 0, true);
            case PALETTE_LARGE -> palette(width, height, seed, 230, 3, false);
            case SOLID -> palette(width, height, seed, 1, 0, true);
            default -> smoothOrNoise(kind, width, height, seed);
        };
    }

    private static Pam palette(int width, int height, long seed, int colors, int noise, boolean alpha) {
        var random = new SplitMix64(seed);
        var palette = new int[colors];
        for (int i = 0; i < colors; i++) {
            int argb = random.nextInt();
            palette[i] = alpha ? argb : argb | 0xff000000;
        }
        var pixels = new byte[width * height * 4];
        int i = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int jitter = noise > 0 ? Math.floorMod(random.nextInt(), noise) : 0;
                int color = palette[(x / 3 + y / 2 + jitter) % colors];
                pixels[i] = (byte) (color >>> 16);
                pixels[i + 1] = (byte) (color >>> 8);
                pixels[i + 2] = (byte) color;
                pixels[i + 3] = (byte) (color >>> 24);
                i += 4;
            }
        }
        return new Pam(width, height, 4, pixels);
    }

    private static Pam smoothOrNoise(Kind kind, int width, int height, long seed) {
        var random = new SplitMix64(seed);
        int depth = kind == Kind.NOISE_RGBA || kind == Kind.GRADIENT_RGBA ? 4 : 3;
        var pixels = new byte[width * height * depth];
        int i = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean noise = kind == Kind.NOISE_RGB || kind == Kind.NOISE_RGBA;
                pixels[i] = (byte) (noise ? random.nextInt() : x * 255 / Math.max(1, width - 1));
                pixels[i + 1] = (byte) (noise ? random.nextInt() : y * 255 / Math.max(1, height - 1));
                pixels[i + 2] = (byte) (noise ? random.nextInt() : (x + y) * 4);
                if (depth == 4) {
                    pixels[i + 3] = (byte) (noise ? random.nextInt() : (x * y) % 256);
                }
                i += depth;
            }
        }
        return new Pam(width, height, depth, pixels);
    }
}
