/*
 * Created on 08/12/26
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

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.riff.Metadata;
import com.soberlemur.webp.internal.riff.MetadataWriter;

import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_ALL;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_EXIF;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_ICC;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_XMP;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cwebp reference of the metadata tests. The reference cwebp has no PNG, JPEG or TIFF library, so it reads metadata
 * from WebP input only: it encodes a carrier, the lossless exact WebP file of the same pixels with every payload. The
 * options must make cwebp import ARGB samples (lossless, {@code -sharp_yuv} or {@code -pre}): decoding the carrier then
 * gives back the original pixels, and cwebp's output equals what it writes for the PAM, plus the metadata.
 */
public final class MetadataReferences {

    private MetadataReferences() {
        // static helpers only
    }

    /**
     * @return payloads of pseudo-random bytes, with odd and even sizes depending on {@code seed}
     */
    public static Metadata payloads(long seed) {
        var random = new SplitMix64(seed);
        return new Metadata(bytes(random, 64 + (int) ((seed >> 1) & 1)), bytes(random, 128 + (int) (seed & 1)),
                bytes(random, 37 + (int) ((seed >> 2) & 1)));
    }

    private static byte[] bytes(SplitMix64 random, int size) {
        var bytes = new byte[size];
        random.nextBytes(bytes);
        return bytes;
    }

    /**
     * @return the payloads of {@code metadata} selected by the {@code METADATA_*} bits of {@code keep}
     */
    public static Metadata select(Metadata metadata, int keep) {
        return new Metadata((keep & METADATA_EXIF) != 0 ? metadata.exif() : null, (keep & METADATA_ICC) != 0 ? metadata.iccp() : null,
                (keep & METADATA_XMP) != 0 ? metadata.xmp() : null);
    }

    /**
     * @return the WebP file {@code webp} with the metadata selected by {@code keep}, as the port writes it
     */
    public static byte[] withMetadata(byte[] webp, int width, int height, Metadata metadata, int keep) throws WebPEncodingException {
        var image = new MemoryWriter();
        image.write(webp, 0, webp.length);
        var file = new MemoryWriter();
        new MetadataWriter(file).writeWebPWithMetadata(width, height, image, metadata, keep);
        return Arrays.copyOf(file.mem(), file.size());
    }

    /**
     * @return the port's output for {@code args} with {@code -metadata}: the encoder output with the kept payloads
     */
    public static byte[] encode(Pam pam, List<String> args, Metadata metadata) throws WebPEncodingException {
        var cwebpArgs = CwebpArgs.parse(args);
        return withMetadata(ReferenceEncodes.encode(pam, cwebpArgs), pam.width(), pam.height(), metadata, cwebpArgs.keepMetadata());
    }

    /**
     * @return cwebp's output for {@code args}, which may include {@code -metadata}, on the carrier of {@code pam}
     * @throws IllegalArgumentException if the options don't make cwebp import ARGB samples
     */
    public static byte[] cwebp(Pam pam, List<String> args, Metadata metadata, Path tmp) throws Exception {
        var config = CwebpArgs.parse(args).config();
        if (!(config.lossless() || config.useSharpYuv() || config.preprocessing() > 0)) {
            throw new IllegalArgumentException("cwebp imports YUV samples of a WebP input for " + args);
        }
        var carrier = tmp.resolve("carrier.webp");
        var lossless = ReferenceEncodes.encode(pam, CwebpArgs.parse(List.of("-lossless", "-exact")));
        Files.write(carrier, withMetadata(lossless, pam.width(), pam.height(), metadata, METADATA_ALL));
        var out = tmp.resolve("cwebp.webp");
        var cwebpArgs = new ArrayList<>(args);
        cwebpArgs.addAll(List.of("-quiet", carrier.toString(), "-o", out.toString()));
        Harness.require().run("cwebp", cwebpArgs.toArray(String[]::new));
        return Files.readAllBytes(out);
    }

    /**
     * Requires the encoder options of {@code args} to give the same file with glibc's and fdlibm's log, so that cwebp's
     * output is the reference of the port (docs/DESIGN.md §3.6).
     */
    public static void requireNoLibmDifference(Pam pam, List<String> args, Path tmp) throws Exception {
        var encoderOptions = new ArrayList<String>();
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i).equals("-metadata")) {
                i++;
            } else {
                encoderOptions.add(args.get(i));
            }
        }
        var references = ReferenceEncodes.references(pam, String.join(" ", encoderOptions), tmp);
        assertThat(references.libmDifference()).as("libm difference for %s", args).isFalse();
    }
}
