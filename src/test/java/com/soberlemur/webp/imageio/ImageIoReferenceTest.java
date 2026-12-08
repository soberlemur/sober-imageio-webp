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
package com.soberlemur.webp.imageio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import javax.imageio.IIOImage;
import javax.imageio.ImageWriteParam;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.MetadataReferences;
import com.soberlemur.webp.testing.Pam;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The exit criterion of phases 3 and 4 (docs/DESIGN.md §10): for every image kind, the lossless or lossy file written
 * through ImageIO equals the file cwebp writes for the equivalent PAM, the reference pixels as 8-bit RGBA. The writer is
 * configured like the cwebp options: explicit lossless or lossy mode, the compression quality from {@code -q}, the rest
 * in the base config. With metadata, the file equals cwebp's output with {@code -metadata} for the carrier of the same
 * pixels and payloads (see {@link MetadataReferences}).
 */
@Tag("live")
class ImageIoReferenceTest {

    private static final int WIDTH = 37;
    private static final int HEIGHT = 29;
    private static final List<String> OPTIONS = List.of("-lossless -q 75 -m 4", "-lossless -q 0 -m 0", "-lossless -q 100 -m 6",
            "-lossless -q 53 -m 3 -exact", "-near_lossless 60 -q 75 -m 4", "-q 75 -m 4", "-q 0 -m 0", "-q 100 -m 6", "-q 53 -m 2 -sharp_yuv",
            "-q 75 -m 3 -pre 2", "-q 90 -m 6 -af", "-q 75 -m 4 -exact -alpha_filter best", "-size 2000 -m 4");

    // options under which cwebp imports a WebP input as ARGB, see MetadataReferences
    private static final List<String> METADATA_OPTIONS = List.of("-lossless -q 75 -m 4", "-q 75 -m 4 -sharp_yuv", "-q 70 -m 3 -pre 2");
    private static final List<String> METADATA = List.of("all", "icc", "exif,xmp", "none");

    static Stream<Arguments> cases() {
        return Arrays.stream(ImageKind.values()).flatMap(kind -> OPTIONS.stream().map(options -> Arguments.of(kind, options)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("cases")
    void matchesCwebpOnTheEquivalentPam(ImageKind kind, String options, @TempDir Path tmp) throws Exception {
        var image = kind.create(WIDTH, HEIGHT, kind.ordinal() + 1L);
        var args = List.of(options.split(" "));
        var actual = WebPImageWriterTest.write(new WebPImageWriter(new WebPImageWriterSpi()), new IIOImage(image, null, null), param(args));

        var in = tmp.resolve("in.pam");
        Pam.fromArgb(WIDTH, HEIGHT, ReferenceArgb.of(image)).write(in);
        var harness = Harness.require();
        var cwebp = tmp.resolve("cwebp.webp");
        var cwebpArgs = new ArrayList<>(args);
        cwebpArgs.addAll(List.of("-quiet", in.toString(), "-o", cwebp.toString()));
        harness.run("cwebp", cwebpArgs.toArray(String[]::new));
        var fdlibm = tmp.resolve("fdlibm.webp");
        var harnessArgs = new ArrayList<>(List.of("encode", in.toString(), fdlibm.toString()));
        harnessArgs.addAll(args);
        harness.run(Harness.FDLIBM_LOG, "webp_harness", harnessArgs.toArray(String[]::new));

        // cwebp uses glibc's log; where it differs from fdlibm's (StrictMath's), the port must match the fdlibm reference
        var expected = Files.readAllBytes(cwebp);
        var fdlibmExpected = Files.readAllBytes(fdlibm);
        if (!Arrays.equals(expected, fdlibmExpected)) {
            System.out.printf("LIBM DIFFERENCE %s [%s]: cwebp %d bytes, fdlibm reference %d bytes%n", kind, options, expected.length,
                    fdlibmExpected.length);
            expected = fdlibmExpected;
        }
        assertThat(Arrays.mismatch(actual, expected)).as("first differing byte (sizes %d vs %d)", actual.length, expected.length).isEqualTo(-1);
    }

    static Stream<Arguments> metadataCases() {
        return Arrays.stream(ImageKind.values())
                .flatMap(kind -> METADATA_OPTIONS.stream().flatMap(options -> METADATA.stream().map(metadata -> Arguments.of(kind, options, metadata))));
    }

    @ParameterizedTest(name = "{0}: {1} -metadata {2}")
    @MethodSource("metadataCases")
    void metadataMatchesCwebpOnTheCarrier(ImageKind kind, String options, String metadata, @TempDir Path tmp) throws Exception {
        var image = kind.create(WIDTH, HEIGHT, kind.ordinal() + 1L);
        var pam = Pam.fromArgb(WIDTH, HEIGHT, ReferenceArgb.of(image));
        var args = new ArrayList<>(List.of(options.split(" ")));
        args.addAll(List.of("-metadata", metadata));
        var payloads = MetadataReferences.payloads(kind.ordinal());
        var kept = MetadataReferences.select(payloads, CwebpArgs.parse(args).keepMetadata());
        var webpMetadata = new WebPMetadata();
        webpMetadata.icc(kept.iccp());
        webpMetadata.exif(kept.exif());
        webpMetadata.xmp(kept.xmp());

        var actual = WebPImageWriterTest.write(new WebPImageWriter(new WebPImageWriterSpi()), new IIOImage(image, null, webpMetadata), param(args));

        MetadataReferences.requireNoLibmDifference(pam, args, tmp);
        var expected = MetadataReferences.cwebp(pam, args, payloads, tmp);
        assertThat(Arrays.mismatch(actual, expected)).as("first differing byte (sizes %d vs %d)", actual.length, expected.length).isEqualTo(-1);
    }

    private static WebPWriteParam param(List<String> args) {
        var config = CwebpArgs.parse(args).config();
        var param = WebPImageWriterTest.param(config);
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionType(config.lossless() ? WebPWriteParam.LOSSLESS : WebPWriteParam.LOSSY);
        param.setCompressionQuality(config.quality() / 100f);
        return param;
    }
}
