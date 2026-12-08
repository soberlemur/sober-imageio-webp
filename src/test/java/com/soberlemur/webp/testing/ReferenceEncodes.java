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
package com.soberlemur.webp.testing;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Encodes test pictures with the Java encoder and with the reference harness, and compares the two.
 */
public final class ReferenceEncodes {

    private ReferenceEncodes() {
        // static helpers only
    }

    /**
     * Random live cases: {@code -Dwebp.live.count} images of random size per {@link Kind}, each with one of
     * {@code options}, chosen from the seed {@code -Dwebp.live.seed}.
     *
     * @return arguments (kind, width, height, seed, options)
     */
    public static Stream<Arguments> randomCases(List<String> options) {
        var random = new SplitMix64(Long.getLong("webp.live.seed", 2026));
        var count = Integer.getInteger("webp.live.count", 6);
        var cases = new ArrayList<Arguments>();
        for (Kind kind : Kind.values()) {
            for (int i = 0; i < count; i++) {
                int width = 1 + random.nextInt(i % 3 == 0 ? 8 : 300);
                int height = 1 + random.nextInt(i % 3 == 1 ? 8 : 200);
                cases.add(Arguments.of(kind, width, height, random.nextLong(), options.get(random.nextInt(options.size()))));
            }
        }
        return cases.stream();
    }

    /**
     * The outputs of the two references for one encode.
     */
    public record References(byte[] fdlibm, byte[] glibc) {

        public boolean libmDifference() {
            return !Arrays.equals(fdlibm, glibc);
        }
    }

    /**
     * Encodes {@code pam} with the harness in both log modes.
     */
    public static References references(Pam pam, String options, Path tmp) throws Exception {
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
    public static void assertMatches(byte[] actual, References references, String description) {
        assertThat(Arrays.mismatch(actual, references.fdlibm())).as("%s: first byte differing from the fdlibm reference (sizes %d vs %d)",
                description, actual.length, references.fdlibm().length).isEqualTo(-1);
        if (references.libmDifference()) {
            System.out.printf("LIBM DIFFERENCE %s: glibc reference %d bytes, fdlibm reference and Java %d bytes%n", description,
                    references.glibc().length, actual.length);
        }
    }

    /**
     * Encodes {@code pam} with the Java encoder, as cwebp would with {@code args}.
     */
    public static byte[] encode(Pam pam, CwebpArgs args) throws WebPEncodingException {
        var picture = new ArgbPicture(pam.width(), pam.height(), pam.argb(args.keepAlpha()), pam.width());
        var writer = new MemoryWriter();
        WebPEncoder.encode(args.config(), picture, writer, null, null);
        return Arrays.copyOf(writer.mem(), writer.size());
    }
}
