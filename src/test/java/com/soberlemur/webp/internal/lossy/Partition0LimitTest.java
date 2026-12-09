/*
 * Created on 09/12/26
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
package com.soberlemur.webp.internal.lossy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.soberlemur.webp.WebPEncodingError.PARTITION0_OVERFLOW;
import static com.soberlemur.webp.testing.ReferenceEncodes.assertMatches;
import static com.soberlemur.webp.testing.ReferenceEncodes.encode;
import static com.soberlemur.webp.testing.ReferenceEncodes.references;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The limit of partition #0, which holds the prediction modes: 512 KB in the bitstream ({@code VP8_MAX_PARTITION0_SIZE}),
 * and a little less in the estimates of {@code StatLoop} and {@code VP8EncTokenLoop} ({@code PARTITION0_SIZE_LIMIT}),
 * which halve {@code max_i4_header_bits} and start over when the estimate passes it. Noise at high quality takes intra
 * 4x4 modes, the ones that cost the most header bits.
 * <p>
 * The estimates count header bits only with {@code RD_OPT_BASIC}: from method 3, or with a target size or PSNR. They
 * pass the limit from about 16 million pixels, so starting over takes 15 to 25 seconds and runs in the live profile only,
 * against the harness. The two live cases were checked to start over, once in VP8EncTokenLoop and twice in StatLoop.
 */
class Partition0LimitTest {

    // Methods 0 to 2 without a target estimate no header bits, so they never start over: the modes of 61,504
    // macroblocks take more than 512 KB.
    private static final int OVERFLOW_SIZE = 3968;
    private static final String OVERFLOW_OPTIONS = "-q 100 -m 1";

    private static Pam noise(int size) {
        return TestImages.create(Kind.NOISE_RGB, size, size, 1);
    }

    private static List<String> args(String options) {
        return List.of(options.split(" "));
    }

    @Test
    @DisplayName("Modes that still take more than 512 KB fail with PARTITION0_OVERFLOW")
    void partition0Overflow() {
        assertThatThrownBy(() -> encode(noise(OVERFLOW_SIZE), CwebpArgs.parse(args(OVERFLOW_OPTIONS)))).isInstanceOfSatisfying(
                WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(PARTITION0_OVERFLOW));
    }

    /**
     * StatLoop runs with -low_memory, which keeps methods 3 to 6 off the token loop.
     */
    @ParameterizedTest(name = "{0}x{0} [{1}]")
    @Tag("live")
    @CsvSource({ "4096, -q 100 -m 4 -low_memory", "5632, -q 70 -m 3" })
    void startingOverMatchesLibwebp(int size, String options, @TempDir Path tmp) throws Exception {
        var pam = noise(size);
        assertMatches(encode(pam, CwebpArgs.parse(args(options))), references(pam, options, tmp), "noise %dx%d [%s]".formatted(size, size, options));
    }

    @Test
    @Tag("live")
    void libwebpOverflowsToo(@TempDir Path tmp) throws Exception {
        var in = tmp.resolve("in.pam");
        noise(OVERFLOW_SIZE).write(in);
        var command = new ArrayList<>(List.of("encode", in.toString(), tmp.resolve("out.webp").toString()));
        command.addAll(args(OVERFLOW_OPTIONS));
        // 6 is VP8_ENC_ERROR_PARTITION0_OVERFLOW
        assertThatThrownBy(() -> Harness.require().run(Harness.FDLIBM_LOG, "webp_harness", command.toArray(String[]::new)))
                .hasMessageContaining("encode: error 6");
    }
}
