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

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Encodes edge sizes and edge contents losslessly and decodes them back with an independent decoder (TwelveMonkeys
 * imageio-webp): the pixels must survive, except the RGB of fully transparent pixels when {@code exact} is off.
 */
class LosslessDecodeBackTest {

    enum Content {
        SOLID, TRANSPARENT, NOISE, GRADIENT, FEW_COLORS, MANY_COLORS
    }

    static int[] pixels(Content content, int width, int height) {
        var random = new SplitMix64(width * 7919L + height);
        var palette = new int[] { 0xff000000, 0xffffffff, 0x80ff0000, 0x00123456, 0xff00ff00, 0x40404040, 0xff0000ff };
        var argb = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                argb[y * width + x] = switch (content) {
                    case SOLID -> 0xff336699;
                    case TRANSPARENT -> random.nextInt() & 0x00ffffff;
                    case NOISE -> random.nextInt();
                    case GRADIENT -> 0xff000000 | (x & 0xff) << 16 | (y & 0xff) << 8 | ((x + y) & 0xff);
                    case FEW_COLORS -> palette[(x / 2 + y) % palette.length];
                    case MANY_COLORS -> 0xff000000 | random.nextInt(300) * 0x010307;
                };
            }
        }
        return argb;
    }

    static Stream<Arguments> cases() {
        var cases = new ArrayList<Arguments>();
        int[][] sizes = { { 1, 1 }, { 1, 37 }, { 37, 1 }, { 3, 5 }, { 63, 65 }, { 130, 3 } };
        for (int[] size : sizes) {
            for (Content content : Content.values()) {
                cases.add(Arguments.of(content, size[0], size[1], 4, false));
            }
        }
        for (int method = 0; method <= 6; method++) {
            cases.add(Arguments.of(Content.NOISE, 40, 30, method, method % 2 == 0));
            cases.add(Arguments.of(Content.FEW_COLORS, 40, 30, method, false));
            cases.add(Arguments.of(Content.MANY_COLORS, 40, 30, method, true));
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} {1}x{2} method {3} exact {4}")
    @MethodSource("cases")
    void decodesBackToTheInput(Content content, int width, int height, int method, boolean exact) throws Exception {
        var input = pixels(content, width, height);
        var config = WebPConfig.defaults().withLosslessPreset(6).toBuilder().method(method).exact(exact).build();
        var encoded = encode(config, new ArgbPicture(width, height, input.clone(), width), null);
        var decoded = ImageIO.read(new ByteArrayInputStream(encoded));
        assertThat(decoded).isNotNull();
        assertThat(decoded.getWidth()).isEqualTo(width);
        assertThat(decoded.getHeight()).isEqualTo(height);
        var actual = decoded.getRGB(0, 0, width, height, null, 0, width);
        for (int i = 0; i < input.length; i++) {
            int expected = (!exact && (input[i] >>> 24) == 0) ? 0 : input[i];
            if ((expected >>> 24) == 0) {
                // decoders may return any RGB for fully transparent pixels when converting through premultiplied data
                assertThat(actual[i] >>> 24).as("alpha of pixel %d", i).isZero();
            } else {
                assertThat(actual[i]).as("pixel %d", i).isEqualTo(expected);
            }
        }
    }

    @Test
    void transparentPixelsAreClearedUnlessExact() throws Exception {
        var input = pixels(Content.TRANSPARENT, 8, 8);
        var cleared = new ArgbPicture(8, 8, input.clone(), 8);
        encode(WebPConfig.defaults().withLosslessPreset(6), cleared, null);
        assertThat(cleared.argb()).containsOnly(0);
        var kept = new ArgbPicture(8, 8, input.clone(), 8);
        encode(WebPConfig.defaults().withLosslessPreset(6).toBuilder().exact(true).build(), kept, null);
        assertThat(kept.argb()).containsExactly(input);
    }

    @Test
    void largestDimensionIsAccepted() throws Exception {
        var picture = new ArgbPicture(16383, 2, pixels(Content.GRADIENT, 16383, 2), 16383);
        var encoded = encode(WebPConfig.defaults().withLosslessPreset(0), picture, null);
        var decoded = ImageIO.read(new ByteArrayInputStream(encoded));
        assertThat(decoded.getWidth()).isEqualTo(16383);
        assertThat(decoded.getHeight()).isEqualTo(2);
    }

    @Test
    void dimensionsAboveTheMaximumAreRejected() {
        var config = WebPConfig.defaults().withLosslessPreset(0);
        assertThatThrownBy(() -> encode(config, new ArgbPicture(16384, 1, new int[16384], 16384), null))
                .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(WebPEncodingError.BAD_DIMENSION));
        assertThatThrownBy(() -> encode(config, new ArgbPicture(1, 16384, new int[16384], 1), null))
                .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(WebPEncodingError.BAD_DIMENSION));
    }

    @Test
    void statsDescribeTheLosslessEncoding() throws Exception {
        var stats = new EncodeStats();
        var encoded = encode(WebPConfig.defaults().withLosslessPreset(6), new ArgbPicture(40, 30, pixels(Content.FEW_COLORS, 40, 30), 40),
                stats);
        assertThat(stats.codedSize()).isEqualTo(encoded.length);
        assertThat(stats.losslessSize()).isEqualTo(encoded.length);
        assertThat(stats.losslessFeatures() & 8).as("color indexing").isEqualTo(8);
        assertThat(stats.paletteSize()).isEqualTo(7);
        assertThat(stats.psnr()).containsOnly(99f);
    }

    @Test
    void progressIsReportedUpTo100() throws Exception {
        var reported = new ArrayList<Integer>();
        var writer = new MemoryWriter();
        WebPEncoder.encode(WebPConfig.defaults().withLosslessPreset(9), new ArgbPicture(40, 30, pixels(Content.NOISE, 40, 30), 40), writer,
                percent -> reported.add(percent) || true, null);
        assertThat(reported).isNotEmpty().isSorted().endsWith(100);
    }

    @Test
    void progressHookCanAbort() {
        var writer = new MemoryWriter();
        assertThatThrownBy(() -> WebPEncoder.encode(WebPConfig.defaults().withLosslessPreset(6), new ArgbPicture(4, 4, new int[16], 4),
                writer, percent -> percent < 50, null)).isInstanceOfSatisfying(WebPEncodingException.class,
                e -> assertThat(e.error()).isEqualTo(WebPEncodingError.USER_ABORT));
    }

    static byte[] encode(WebPConfig config, ArgbPicture picture, EncodeStats stats) throws WebPEncodingException {
        var writer = new MemoryWriter();
        WebPEncoder.encode(config, picture, writer, null, stats);
        return Arrays.copyOf(writer.mem(), writer.size());
    }
}
