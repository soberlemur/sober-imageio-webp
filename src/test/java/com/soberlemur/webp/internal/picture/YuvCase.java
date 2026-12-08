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
package com.soberlemur.webp.internal.picture;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;

/**
 * One ARGB to YUV(A) conversion case, run by the Java port and by the harness {@code yuv} command
 * (tools/harness/harness_yuv.c).
 *
 * @param source  the input generator
 * @param width   image width
 * @param height  image height
 * @param seed    generator seed
 * @param mode    the conversion
 * @param cleanup true to run the transparent-area cleanup afterwards, as WebPEncode does unless 'exact'
 */
record YuvCase(Source source, int width, int height, long seed, Mode mode, boolean cleanup) {

    /**
     * Input images: the {@link TestImages} kinds, plus 8x8 blocks that are fully transparent with garbage RGB, opaque or
     * mixed, for the cleanup.
     */
    enum Source {
        NOISE_RGB, NOISE_RGBA, GRADIENT_RGBA, GRADIENT_RGB, PALETTE_SMALL, PALETTE_LARGE, SOLID, TRANSPARENT_BLOCKS;

        Pam create(int width, int height, long seed) {
            return this == TRANSPARENT_BLOCKS ? transparentBlocks(width, height, seed) : TestImages.create(Kind.valueOf(name()), width, height, seed);
        }

        boolean hasAlpha() {
            return this != NOISE_RGB && this != GRADIENT_RGB && this != PALETTE_LARGE;
        }

        private static Pam transparentBlocks(int width, int height, long seed) {
            var random = new SplitMix64(seed);
            int blocksPerRow = (width + 7) / 8;
            var blockTypes = new int[blocksPerRow * ((height + 7) / 8)];
            for (int i = 0; i < blockTypes.length; i++) {
                blockTypes[i] = Math.floorMod(random.nextInt(), 5);
            }
            var pixels = new byte[width * height * 4];
            for (int y = 0, i = 0; y < height; y++) {
                for (int x = 0; x < width; x++, i += 4) {
                    int type = blockTypes[(y / 8) * blocksPerRow + x / 8];
                    int rgb = random.nextInt();
                    pixels[i] = (byte) (rgb >>> 16);
                    pixels[i + 1] = (byte) (rgb >>> 8);
                    pixels[i + 2] = (byte) rgb;
                    pixels[i + 3] = (byte) switch (type) {
                        case 0, 1 -> 0;  // fully transparent, garbage RGB
                        case 2 -> 0xff;
                        default -> (rgb >>> 24) % 3 == 0 ? 0 : rgb >>> 24;  // mixed, a third transparent
                    };
                }
            }
            return new Pam(width, height, 4, pixels);
        }
    }

    /**
     * The conversions WebPEncode makes: plain (also cwebp's direct import), dithered as for {@code -pre 2} at some
     * qualities, and sharp YUV.
     */
    enum Mode {
        PLAIN(-1), DITHER_Q0(0), DITHER_Q50(50), DITHER_Q75(75), DITHER_Q100(100), SHARP(-1);

        private final int quality;

        Mode(int quality) {
            this.quality = quality;
        }

        /**
         * @return the dithering amplitude, computed in float exactly as WebPEncode does for {@code preprocessing & 2}
         */
        float dithering() {
            float dithering = 0f;
            if (quality >= 0) {
                final float x = quality / 100f;
                final float x2 = x * x;
                dithering = 1.0f + (0.5f - 1.0f) * x2 * x2;
            }
            return dithering;
        }
    }

    /**
     * The planes of a YUV(A) picture, from Java or from a harness dump.
     */
    record Planes(int yStride, int uvStride, int aStride, byte[] y, byte[] u, byte[] v, byte[] a) {

        static Planes of(YuvPicture picture) {
            return new Planes(picture.yStride(), picture.uvStride(), picture.aStride(), picture.y(), picture.u(), picture.v(), picture.a());
        }

        long[] crc32s() {
            return new long[] { crc32(y), crc32(u), crc32(v), a == null ? -1 : crc32(a) };
        }

        int[] strides() {
            return new int[] { yStride, uvStride, aStride };
        }

        private static long crc32(byte[] bytes) {
            var crc = new CRC32();
            crc.update(bytes);
            return crc.getValue();
        }
    }

    String id() {
        return "%s_%dx%d_%s%s".formatted(source.name().toLowerCase(), width, height, mode.name().toLowerCase(), cleanup ? "_cleanup" : "");
    }

    Pam input() {
        return source.create(width, height, seed);
    }

    /**
     * @return the arguments of the harness {@code yuv} command for the ARGB route WebPEncode takes, or for cwebp's
     * direct import ({@code direct}, plain mode only)
     */
    List<String> harnessArgs(Path in, Path out, boolean direct) {
        var args = new ArrayList<>(List.of("yuv", in.toString(), out.toString()));
        if (direct) {
            args.add("import");
        } else if (mode == Mode.SHARP) {
            args.add("sharp");
        } else {
            args.addAll(List.of("argb", "--dithering", Float.toHexString(mode.dithering())));
        }
        if (cleanup) {
            args.add("--cleanup");
        }
        return args;
    }

    /**
     * Runs the Java conversion as WebPEncode does on an ARGB picture of {@code pam}.
     */
    YuvPicture convert(ArgbPicture picture) {
        var yuv = mode == Mode.SHARP ? YuvConversion.sharpArgbToYuva(picture) : YuvConversion.argbToYuva(picture, mode.dithering());
        if (cleanup) {
            yuv.cleanupTransparentArea();
        }
        return yuv;
    }

    /**
     * Runs cwebp's direct import ({@code use_argb = 0}) in Java: {@code ImportYUVAFromRGBA} on the RGB(A) bytes of the
     * PAM, with step 3 or 4 and no dithering, then the cleanup if asked.
     */
    YuvPicture convertDirect(Pam pam) {
        var bytes = pam.pixels();
        var packed = new int[(bytes.length + 3) / 4];
        for (int i = 0; i < bytes.length; i++) {
            packed[i >> 2] |= (bytes[i] & 0xff) << ((i & 3) << 3);
        }
        boolean hasAlpha = new ArgbPicture(pam.width(), pam.height(), pam.argb(true), pam.width()).hasTransparency();
        var yuv = YuvPicture.allocate(pam.width(), pam.height(), hasAlpha);
        var tmpRgb = new int[4 * ((pam.width() + 1) >> 1)];
        int step = pam.depth();
        YuvConversion.importPlain(packed, 0, 1, 2, step == 4 ? 3 : -1, step, step * pam.width(), hasAlpha, yuv, tmpRgb);
        if (cleanup) {
            yuv.cleanupTransparentArea();
        }
        return yuv;
    }
}
