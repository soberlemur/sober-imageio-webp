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
package com.soberlemur.webp.imageio;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;

import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static com.soberlemur.webp.imageio.IccProfiles.GRAY;
import static com.soberlemur.webp.imageio.IccProfiles.RGB;
import static com.soberlemur.webp.imageio.IccProfiles.TAG_COUNT;
import static com.soberlemur.webp.imageio.IccProfiles.deflate;
import static com.soberlemur.webp.imageio.IccProfiles.followedByAnInvalidBlock;
import static com.soberlemur.webp.imageio.IccProfiles.resized;
import static com.soberlemur.webp.imageio.IccProfiles.withInt;
import static com.soberlemur.webp.imageio.IccProfiles.withSignature;
import static com.soberlemur.webp.imageio.MetadataFiles.ascii;
import static com.soberlemur.webp.imageio.MetadataFiles.png;
import static com.soberlemur.webp.imageio.MetadataFiles.read;
import static com.soberlemur.webp.imageio.PngChunks.exif;
import static com.soberlemur.webp.imageio.PngChunks.iccp;
import static com.soberlemur.webp.imageio.PngChunks.rawProfile;
import static com.soberlemur.webp.imageio.PngChunks.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Compares the metadata the writer takes from PNG files with what cwebp built with libpng 1.6.43 writes for them. The
 * JDK writes the files. The differences listed in docs/PROGRESS.md (phase 5) are left out: they need files the JDK
 * can't write or read, or texts of one keyword in chunks of different types, whose file order the JDK's tree loses.
 */
@Tag("live")
class PngMetadataReferenceTest {

    private static final String CWEBP_PNG = "cwebp_png";
    private static final String METADATA_ERROR = "Error extracting PNG metadata!";
    private static final int RANDOM_PROFILES = 500;
    private static final byte[] EXIF = ascii("MM\0*\0\0\0\10\0\0");
    private static final String XMP = "<x:xmpmeta xmlns:x='adobe:ns:meta/'>è</x:xmpmeta>";

    /**
     * The payloads in hex, null when missing, so that a failure shows them.
     */
    private record Payloads(String icc, String exif, String xmp) {

        static Payloads of(byte[] icc, byte[] exif, byte[] xmp) {
            return new Payloads(hex(icc), hex(exif), hex(xmp));
        }

        private static String hex(byte[] payload) {
            return Optional.ofNullable(payload).map(HexFormat.of()::formatHex).orElse(null);
        }
    }

    static Stream<Arguments> pngFiles() {
        return Stream.of(profiles(), compressedProfiles(), randomProfiles(), exifChunks(), texts()).flatMap(Function.identity());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pngFiles")
    void metadataMatchesCwebp(String name, byte[] png, @TempDir Path tmp) throws Exception {
        assertThat(port(png)).isEqualTo(cwebp(png, tmp));
    }

    private static Stream<Arguments> profiles() {
        var checked = Stream.concat(IccProfiles.dropped(), IccProfiles.warningsOnly()).map(Arguments::get)
                .map(named -> rgbPng((String) named[0], iccp(deflate((byte[]) named[1]))));
        var smallest = deflate(withInt(resized(RGB, 132), TAG_COUNT, 0));
        var nameFor92Bytes = "k".repeat(92 - 2 - smallest.length);
        var others = Stream.of(rgbPng("valid RGB profile", iccp(deflate(RGB))),
                pngFile("RGB profile on an RGBA image", BufferedImage.TYPE_INT_ARGB, iccp(deflate(RGB))),
                pngFile("RGB profile on a palette image", BufferedImage.TYPE_BYTE_INDEXED, iccp(deflate(RGB))),
                pngFile("gray profile on a gray image", BufferedImage.TYPE_BYTE_GRAY, iccp(deflate(GRAY))),
                pngFile("RGB profile on a gray image", BufferedImage.TYPE_BYTE_GRAY, iccp(deflate(RGB))),
                rgbPng("gray profile on an RGB image", iccp(deflate(GRAY))), rgbPng("CMYK profile", iccp(deflate(withSignature(RGB, 16, "CMYK")))),
                rgbPng("data past the size in the header", iccp(deflate(Arrays.copyOf(RGB, RGB.length + 100)))),
                rgbPng("79 character name", iccp("k".repeat(79), deflate(RGB))), rgbPng("92 byte chunk", iccp(nameFor92Bytes, smallest)),
                rgbPng("91 byte chunk", iccp(nameFor92Bytes.substring(1), smallest)));
        return Stream.concat(checked, others);
    }

    private static Stream<Arguments> compressedProfiles() {
        var compressed = deflate(RGB);
        var wrongChecksum = compressed.clone();
        wrongChecksum[wrongChecksum.length - 1] ^= 1;
        var streams = Stream.of(arguments("no checksum", Arrays.copyOf(compressed, compressed.length - 4)),
                arguments("wrong checksum", wrongChecksum), arguments("invalid block after the profile", followedByAnInvalidBlock(RGB)),
                arguments("stream cut in half", Arrays.copyOf(compressed, compressed.length / 2)),
                arguments("invalid block inside the profile", followedByAnInvalidBlock(Arrays.copyOf(RGB, RGB.length / 2))));
        return Stream.concat(IccProfiles.zlibHeaderErrors(), streams).map(Arguments::get)
                .map(named -> rgbPng((String) named[0], iccp((byte[]) named[1])));
    }

    /**
     * @return RGB and gray profiles on images of their colour space, with random bytes in the header and tag table, a
     *         quarter of them also resized
     */
    private static Stream<Arguments> randomProfiles() {
        var random = new SplitMix64(42);
        return IntStream.range(0, RANDOM_PROFILES).mapToObj(i -> {
            var gray = random.nextBoolean();
            var profile = corrupted(gray ? GRAY : RGB, random);
            return pngFile("random profile " + i, gray ? BufferedImage.TYPE_BYTE_GRAY : BufferedImage.TYPE_INT_RGB, iccp(deflate(profile)));
        });
    }

    private static byte[] corrupted(byte[] profile, SplitMix64 random) {
        var tagTableEnd = TAG_COUNT + 4 + 12 * ByteBuffer.wrap(profile).getInt(TAG_COUNT);
        var corrupted = random.chance(25) ? resized(profile, random.nextInt(100, profile.length + 64)) : profile.clone();
        for (int changes = random.nextInt(1, 3); changes > 0; changes--) {
            corrupted[random.nextInt(Math.min(tagTableEnd, corrupted.length))] = (byte) random.nextInt();
        }
        return corrupted;
    }

    private static Stream<Arguments> exifChunks() {
        var single = Stream.of("MM", "II", "MM\0*\0\0\0\10", "II*\0\10\0\0\0", "MMjunk", "M", "MI", "IM", "mm", "Exif\0\0MM\0*", "")
                .map(exif -> rgbPng("eXIf '" + escaped(exif) + "'", exif(ascii(exif))));
        var rejectedThenValid = exif(ascii("XX\0*"));
        rejectedThenValid.appendChild(exif(EXIF).getFirstChild());
        var twoValid = exif(EXIF);
        twoValid.appendChild(exif(ascii("II*\0\10\0\0\0")).getFirstChild());
        return Stream.concat(single, Stream.of(rgbPng("rejected eXIf, then a valid one", rejectedThenValid), rgbPng("two valid eXIf chunks", twoValid)));
    }

    private static Stream<Arguments> texts() {
        var xmp = "XML:com.adobe.xmp";
        var rawExif = "Raw profile type exif";
        var cases = Stream.of(rgbPng("iTXt XMP", text("iTXt", xmp, XMP)), rgbPng("tEXt XMP", text("tEXt", xmp, "<x/>")),
                rgbPng("zTXt XMP", text("zTXt", xmp, "<x/>")), rgbPng("raw exif profile", text("tEXt", rawExif, rawProfile("exif", EXIF))),
                rgbPng("raw xmp profile", text("zTXt", "Raw profile type xmp", rawProfile("xmp", XMP.getBytes(StandardCharsets.UTF_8)))),
                rgbPng("raw APP1 profile", text("tEXt", "Raw profile type APP1", rawProfile("APP1", EXIF))),
                rgbPng("raw app1 profile", text("iTXt", "Raw profile type app1", rawProfile("app1", EXIF))),
                rgbPng("long raw profile", text("zTXt", rawExif, rawProfile("exif", RGB))),
                rgbPng("eXIf and several texts", exif(EXIF), text("iTXt", xmp, "first"), text("tEXt", rawExif, rawProfile("exif", RGB)),
                        text("iTXt", xmp, "second")),
                rgbPng("hex pairs as strtol parses them", text("tEXt", rawExif, "\nexif\n       4\n4D\n\n 4-1+f\n")),
                rgbPng("XMP up to its NUL", text("iTXt", xmp, "<x/>\0tail")),
                rgbPng("raw profile up to its NUL", text("tEXt", rawExif, "\nexif\n 1\n4d\n\0garbage")),
                rgbPng("XMP starting with a NUL", text("tEXt", xmp, "\0<x/>")), rgbPng("empty XMP", text("iTXt", xmp, "")));
        var malformed = Stream.of("exif\n 2\n0102\n", "\nexif\n 2 \n0102\n", "\nexif\n 0\n\n", "\nexif\n -2\n0102\n", "\nexif\n 9\n0102\n",
                "\nexif\n 3\n0102\n", "\nexif\n 3\n0102", "\nexif\n 2\n01x2\n", "\nexif\n 2\n0x02\n", "\nexif\n 2\n01\r\n02\n", "\nexif\n")
                .map(profile -> rgbPng("malformed raw profile '" + escaped(profile) + "'", text("tEXt", rawExif, profile)));
        return Stream.concat(cases, malformed);
    }

    private static String escaped(String text) {
        return text.replace("\0", "\\0").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static Arguments rgbPng(String name, IIOMetadataNode... chunks) {
        return pngFile(name, BufferedImage.TYPE_INT_RGB, chunks);
    }

    private static Arguments pngFile(String name, int imageType, IIOMetadataNode... chunks) {
        try {
            return arguments(name, png(imageType, root -> Arrays.stream(chunks).forEach(root::appendChild)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @return the payloads the writer takes from the file, or empty if it refuses the metadata
     */
    private static Optional<Payloads> port(byte[] png) throws IOException {
        var type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        Optional<Payloads> payloads;
        try {
            var metadata = new WebPImageWriter(new WebPImageWriterSpi()).convertImageMetadata(read(png), type, null);
            payloads = Optional.of(Payloads.of(metadata.icc(), metadata.exif(), metadata.xmp()));
        } catch (IllegalArgumentException e) {
            payloads = Optional.empty();
        }
        return payloads;
    }

    /**
     * @return the payloads cwebp writes for the file, or empty if it fails to read the metadata
     */
    private static Optional<Payloads> cwebp(byte[] png, Path tmp) throws IOException, InterruptedException {
        var in = tmp.resolve("in.png");
        var out = tmp.resolve("out.webp");
        Files.write(in, png);
        Optional<Payloads> payloads;
        try {
            Harness.require().run(CWEBP_PNG, "-lossless", "-metadata", "all", "-quiet", in.toString(), "-o", out.toString());
            var riff = RiffChunks.parse(Files.readAllBytes(out));
            payloads = Optional.of(Payloads.of(payload(riff, "ICCP"), payload(riff, "EXIF"), payload(riff, "XMP ")));
        } catch (IOException e) {
            if (!e.getMessage().contains(METADATA_ERROR)) {
                throw e;
            }
            payloads = Optional.empty();
        }
        return payloads;
    }

    private static byte[] payload(RiffChunks riff, String fourCc) {
        return riff.chunk(fourCc).map(RiffChunks.Chunk::payload).orElse(null);
    }
}
