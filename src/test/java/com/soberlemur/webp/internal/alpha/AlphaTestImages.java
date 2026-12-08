/*
 * Created on 07/12/26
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
package com.soberlemur.webp.internal.alpha;

import com.soberlemur.webp.internal.picture.YuvPicture;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.TestImages;

/**
 * Deterministic RGBA images for the alpha encoder tests: the TestImages kinds with alpha, plus alpha planes with few
 * levels or many smooth levels. Only the alpha channel matters to the alpha encoder; the RGB of the local kinds is a
 * plain pattern.
 */
final class AlphaTestImages {

    enum Kind {
        /** TestImages: random alpha */
        NOISE_RGBA,
        /** TestImages: alpha (x * y) % 256 */
        GRADIENT_RGBA,
        /** TestImages: runs of 11 random colors, random alpha */
        PALETTE_SMALL,
        /** TestImages: a single random color */
        SOLID,
        /** 0 and 255: a disc, plus some random transparent pixels */
        BINARY,
        /** three levels in diagonal bands */
        LEVELS_3,
        /** four levels at random */
        LEVELS_4,
        /** a single value other than 255 */
        CONSTANT,
        /** a horizontal ramp with a little noise: many smooth levels */
        RAMP
    }

    private static final int[] THREE_LEVELS = { 0, 128, 255 };
    private static final int[] FOUR_LEVELS = { 0, 85, 170, 255 };

    private AlphaTestImages() {
        // static factories only
    }

    static Pam create(Kind kind, int width, int height, long seed) {
        return switch (kind) {
            case NOISE_RGBA, GRADIENT_RGBA, PALETTE_SMALL, SOLID -> TestImages.create(TestImages.Kind.valueOf(kind.name()), width, height, seed);
            default -> withAlpha(width, height, alpha(kind, width, height, seed));
        };
    }

    private static byte[] alpha(Kind kind, int width, int height, long seed) {
        var random = new SplitMix64(seed);
        var alpha = new byte[width * height];
        int constant = random.nextInt(0, 254);
        int radius = Math.max(1, Math.min(width, height) / 3);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int dx = x - width / 2;
                int dy = y - height / 2;
                int value = switch (kind) {
                    case BINARY -> dx * dx + dy * dy < radius * radius || random.chance(10) ? 0 : 255;
                    case LEVELS_3 -> THREE_LEVELS[(x / 5 + y / 4) % 3];
                    case LEVELS_4 -> FOUR_LEVELS[random.nextInt(4)];
                    case CONSTANT -> constant;
                    default -> (int) Math.clamp(x * 255L / Math.max(1, width - 1) + random.nextInt(-3, 3), 0, 255);
                };
                alpha[y * width + x] = (byte) value;
            }
        }
        if (kind != Kind.CONSTANT) {
            // at least one transparent pixel, so that the picture has an alpha plane
            alpha[0] = 0;
        }
        return alpha;
    }

    private static Pam withAlpha(int width, int height, byte[] alpha) {
        var pixels = new byte[width * height * 4];
        for (int y = 0, i = 0; y < height; y++) {
            for (int x = 0; x < width; x++, i++) {
                pixels[4 * i] = (byte) (x * 7);
                pixels[4 * i + 1] = (byte) (y * 5);
                pixels[4 * i + 2] = (byte) (x + y);
                pixels[4 * i + 3] = alpha[i];
            }
        }
        return new Pam(width, height, 4, pixels);
    }

    /**
     * @return the alpha channel of an RGBA image, or null if the image is opaque (libwebp then writes no ALPH chunk)
     */
    static byte[] alphaPlane(Pam pam) {
        var alpha = new byte[pam.width() * pam.height()];
        boolean transparent = false;
        for (int i = 0; i < alpha.length; i++) {
            alpha[i] = pam.pixels()[4 * i + 3];
            transparent |= alpha[i] != (byte) 0xff;
        }
        return transparent ? alpha : null;
    }

    /**
     * @return a YUVA picture allocated as libwebp does, with the alpha plane {@code alpha}; the other planes are zero
     */
    static YuvPicture picture(int width, int height, byte[] alpha) {
        var picture = YuvPicture.allocate(width, height, true);
        for (int y = 0; y < height; y++) {
            System.arraycopy(alpha, y * width, picture.a(), y * picture.aStride(), width);
        }
        return picture;
    }
}
