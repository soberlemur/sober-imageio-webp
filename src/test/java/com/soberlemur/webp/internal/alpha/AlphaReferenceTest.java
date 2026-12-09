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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.soberlemur.webp.internal.alpha.AlphaTestImages.Kind;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;
import static com.soberlemur.webp.internal.bits.BufferLimits.MAX_BUFFER_SIZE;

/**
 * Live comparison of the alpha encoder with libwebp on random images, sizes and alpha options
 * ({@code -Dwebp.live.seed} picks them, {@code -Dwebp.live.count} sets how many per kind). In a lossy encode the alpha
 * encoder receives the input alpha plane unchanged, so the ALPH chunk of the harness output is the reference for
 * {@link AlphaEncoder#compressAlpha}. The Java output must equal the harness in fdlibm mode; a difference from the
 * harness with glibc's log is reported as a libm difference when the two references differ (docs/DESIGN.md §3.6).
 */
@Tag("live")
class AlphaReferenceTest {

    private static final String[] FILTERS = { "none", "fast", "best" };

    /**
     * The ALPH payloads of the two references for one encode, null when the file has no ALPH chunk.
     */
    record References(byte[] fdlibm, byte[] glibc) {

        boolean libmDifference() {
            return !Arrays.equals(fdlibm, glibc);
        }
    }

    static Stream<Arguments> cases() {
        var random = new SplitMix64(Long.getLong("webp.live.seed", 2026));
        var count = Integer.getInteger("webp.live.count", 6);
        var cases = new ArrayList<Arguments>();
        for (Kind kind : Kind.values()) {
            for (int i = 0; i < count; i++) {
                int width = 1 + random.nextInt(i % 3 == 0 ? 8 : 300);
                int height = 1 + random.nextInt(i % 3 == 1 ? 8 : 200);
                cases.add(Arguments.of(kind, width, height, random.nextLong(), randomOptions(random)));
            }
            // a large plane: histogram counts of 2^16 and more take the log() path of the entropy costs
            cases.add(Arguments.of(kind, random.nextInt(400, 1024), random.nextInt(300, 768), random.nextLong(), randomOptions(random)));
        }
        return cases.stream();
    }

    private static String randomOptions(SplitMix64 random) {
        int alphaQuality = random.chance(30) ? 100 : random.nextInt(0, 100);
        return "-m %d -alpha_q %d -alpha_method %d -alpha_filter %s -q %d".formatted(random.nextInt(0, 6), alphaQuality, random.chance(85) ? 1 : 0,
                FILTERS[random.nextInt(FILTERS.length)], random.nextInt(0, 100));
    }

    @ParameterizedTest(name = "{0} {1}x{2} seed {3}: {4}")
    @MethodSource("cases")
    void matchesLibwebp(Kind kind, int width, int height, long seed, String options, @TempDir Path tmp) throws Exception {
        var pam = AlphaTestImages.create(kind, width, height, seed);
        var references = references(pam, List.of(options.split(" ")), tmp);
        var description = "%s %dx%d seed %d [%s]".formatted(kind, width, height, seed, options);
        if (AlphaTestImages.alphaPlane(pam) == null) {
            assertThat(references.fdlibm()).as("%s: ALPH chunk of an opaque image", description).isNull();
        } else {
            assertMatches(compress(pam, List.of(options.split(" "))), references, description);
        }
    }

    /**
     * Encodes {@code pam} with the harness in both log modes.
     */
    static References references(Pam pam, List<String> options, Path tmp) throws Exception {
        var in = tmp.resolve("in.pam");
        pam.write(in);
        return new References(referenceAlpha(Harness.FDLIBM_LOG, in, tmp.resolve("fdlibm.webp"), options),
                referenceAlpha(Map.of(), in, tmp.resolve("glibc.webp"), options));
    }

    /**
     * @return the ALPH payload of the lossy file the harness writes for {@code in}, or null if it has no ALPH chunk
     */
    private static byte[] referenceAlpha(Map<String, String> environment, Path in, Path out, List<String> options) throws Exception {
        var args = new ArrayList<>(List.of("encode", in.toString(), out.toString()));
        args.addAll(options);
        Harness.require().run(environment, "webp_harness", args.toArray(String[]::new));
        return RiffChunks.parse(Files.readAllBytes(out)).chunk("ALPH").map(RiffChunks.Chunk::payload).orElse(null);
    }

    /**
     * Requires {@code actual} to equal the fdlibm reference, and the glibc reference unless the two references differ.
     */
    static void assertMatches(byte[] actual, References references, String description) {
        assertThat(references.fdlibm()).as("%s: ALPH chunk of the fdlibm reference", description).isNotNull();
        assertThat(Arrays.mismatch(actual, references.fdlibm())).as("%s: first byte differing from the fdlibm reference (sizes %d vs %d)",
                description, actual.length, references.fdlibm().length).isEqualTo(-1);
        if (references.libmDifference()) {
            System.out.printf("LIBM DIFFERENCE %s: glibc reference %d bytes, fdlibm reference and Java %d bytes%n", description,
                    references.glibc().length, actual.length);
        }
    }

    /**
     * @return the ALPH payload of {@link AlphaEncoder#compressAlpha} for the alpha plane of {@code pam}
     */
    static byte[] compress(Pam pam, List<String> options) throws Exception {
        var alpha = AlphaTestImages.alphaPlane(pam);
        var picture = AlphaTestImages.picture(pam.width(), pam.height(), alpha);
        return AlphaEncoder.compressAlpha(CwebpArgs.parse(options).config(), picture, null, new long[1], MAX_BUFFER_SIZE);
    }
}
