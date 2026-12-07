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
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live comparison with the libwebp harness on synthetic images of random sizes ({@code -Dwebp.live.seed} picks them,
 * {@code -Dwebp.live.count} sets how many per kind). The Java output must equal the harness in fdlibm mode; if it also
 * differs from the harness with glibc's log, the difference is reported as a libm difference only when the two
 * references differ from each other (docs/DESIGN.md §3.6).
 */
@Tag("live")
class LosslessReferenceTest {

    private static final List<String> OPTIONS = List.of( //
            "-lossless -q 0 -m 0", "-lossless -q 30 -m 1", "-lossless -q 60 -m 2", "-lossless -q 80 -m 3", "-lossless -q 75 -m 4",
            "-lossless -q 95 -m 5", "-lossless -q 100 -m 6", "-lossless -q 50 -m 4 -exact", "-near_lossless 20 -q 60 -m 5",
            "-near_lossless 80 -q 90 -m 6", "-lossless -z 8", "-lossless -q 75 -m 4 -hint graph", "-lossless -q 75 -m 4 -noalpha");

    /**
     * The outputs of the two references for one encode.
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
                cases.add(Arguments.of(kind, width, height, random.nextLong(), OPTIONS.get(random.nextInt(OPTIONS.size()))));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} {1}x{2} seed {3}: {4}")
    @MethodSource("cases")
    void matchesLibwebp(Kind kind, int width, int height, long seed, String options, @TempDir Path tmp) throws Exception {
        var pam = TestImages.create(kind, width, height, seed);
        var actual = encode(pam, CwebpArgs.parse(List.of(options.split(" "))));
        assertMatches(actual, references(pam, options, tmp), "%s %dx%d seed %d [%s]".formatted(kind, width, height, seed, options));
    }

    /**
     * Encodes {@code pam} with the harness in both log modes.
     */
    static References references(Pam pam, String options, Path tmp) throws Exception {
        var in = tmp.resolve("in.pam");
        pam.write(in);
        return new References(harnessEncode(Harness.FDLIBM_LOG, in, tmp.resolve("fdlibm.webp"), options),
                harnessEncode(Map.of(), in, tmp.resolve("glibc.webp"), options));
    }

    private static byte[] harnessEncode(Map<String, String> environment, Path in, Path out, String options) throws Exception {
        var args = new ArrayList<>(List.of("encode", in.toString(), out.toString()));
        args.addAll(List.of(options.split(" ")));
        Harness.require().run(environment, "webp_harness", args.toArray(String[]::new));
        var bytes = Files.readAllBytes(out);
        assertThat(bytes).hasSizeGreaterThan(20);
        return bytes;
    }

    /**
     * Requires {@code actual} to equal the fdlibm reference, and the glibc reference unless the two references differ.
     */
    static void assertMatches(byte[] actual, References references, String description) {
        assertThat(Arrays.mismatch(actual, references.fdlibm())).as("%s: first byte differing from the fdlibm reference (sizes %d vs %d)",
                description, actual.length, references.fdlibm().length).isEqualTo(-1);
        if (references.libmDifference()) {
            System.out.printf("LIBM DIFFERENCE %s: glibc reference %d bytes, fdlibm reference and Java %d bytes%n", description,
                    references.glibc().length, actual.length);
        }
    }

    static byte[] encode(Pam pam, CwebpArgs args) throws Exception {
        var picture = new ArgbPicture(pam.width(), pam.height(), pam.argb(args.keepAlpha()), pam.width());
        var writer = new MemoryWriter();
        WebPEncoder.encode(args.config(), picture, writer, null, null);
        return Arrays.copyOf(writer.mem(), writer.size());
    }
}
