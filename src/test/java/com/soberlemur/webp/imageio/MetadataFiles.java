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
package com.soberlemur.webp.imageio;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.plugins.tiff.TIFFImageReadParam;

/**
 * Files with metadata for the conversion tests, and their metadata as the JDK readers return it.
 */
final class MetadataFiles {

    static final int APP1 = 0xe1;
    static final int APP2 = 0xe2;
    static final String PNG_FORMAT = "javax_imageio_png_1.0";

    private MetadataFiles() {
        // static helpers only
    }

    /**
     * A marker segment of a JPEG file.
     */
    record Segment(int marker, byte[] data) {
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        Arrays.stream(parts).forEach(out::writeBytes);
        return out.toByteArray();
    }

    /**
     * @return an ICC_PROFILE APP2 segment
     */
    static Segment iccSegment(int seq, int count, byte[] data) {
        return new Segment(APP2, concat(ascii("ICC_PROFILE\0"), new byte[] { (byte) seq, (byte) count }, data));
    }

    /**
     * @return a JPEG file with {@code segments} after SOI, and the JFIF marker the JDK writes when {@code jfif}
     */
    static byte[] jpeg(boolean jfif, Segment... segments) throws IOException {
        var plain = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", plain);
        var bytes = plain.toByteArray();
        int app0End = 4 + ((bytes[4] & 0xff) << 8 | (bytes[5] & 0xff));
        var out = new ByteArrayOutputStream();
        out.write(bytes, 0, 2);
        if (jfif) {
            out.write(bytes, 2, app0End - 2);
        }
        for (var segment : segments) {
            int length = segment.data().length + 2;
            out.writeBytes(new byte[] { (byte) 0xff, (byte) segment.marker(), (byte) (length >> 8), (byte) length });
            out.writeBytes(segment.data());
        }
        out.write(bytes, app0End, bytes.length - app0End);
        return out.toByteArray();
    }

    /**
     * @return a 4x4 RGB PNG file written by the JDK, with the chunks {@code chunks} adds to the native tree
     */
    static byte[] png(Consumer<IIOMetadataNode> chunks) throws IOException {
        return png(BufferedImage.TYPE_INT_RGB, chunks);
    }

    /**
     * @return a 4x4 PNG file of the {@link BufferedImage} type {@code imageType} written by the JDK, with the chunks
     *         {@code chunks} adds to the native tree
     */
    static byte[] png(int imageType, Consumer<IIOMetadataNode> chunks) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("png").next();
        var image = new BufferedImage(4, 4, imageType);
        var metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null);
        var root = (IIOMetadataNode) metadata.getAsTree(PNG_FORMAT);
        chunks.accept(root);
        metadata.setFromTree(PNG_FORMAT, root);
        var out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(new IIOImage(image, null, metadata));
        }
        return out.toByteArray();
    }

    /**
     * @return a 1x1 gray TIFF file with the tags ICC profile (34675, UNDEFINED) and XMP packet (700, BYTE), both payloads
     *         longer than 4 bytes (shorter values would be stored in the tag entry)
     */
    static byte[] tiff(byte[] icc, byte[] xmp) {
        var buffer = ByteBuffer.allocate(256 + icc.length + xmp.length).order(ByteOrder.LITTLE_ENDIAN);
        int[][] entries = { { 256, 3, 1, 1 }, { 257, 3, 1, 1 }, { 258, 3, 1, 8 }, { 259, 3, 1, 1 }, { 262, 3, 1, 1 }, { 273, 4, 1, 200 },
                { 277, 3, 1, 1 }, { 278, 3, 1, 1 }, { 279, 4, 1, 1 }, { 700, 1, xmp.length, 202 }, { 34675, 7, icc.length, 202 + xmp.length } };
        buffer.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8).putShort((short) entries.length);
        for (var entry : entries) {
            buffer.putShort((short) entry[0]).putShort((short) entry[1]).putInt(entry[2]);
            if (entry[1] == 3) {
                buffer.putShort((short) entry[3]).putShort((short) 0);
            } else {
                buffer.putInt(entry[3]);
            }
        }
        buffer.putInt(0);
        buffer.put(200, (byte) 0x80).put(202, xmp).put(202 + xmp.length, icc);
        return buffer.array();
    }

    /**
     * @return the image metadata the JDK reader of the file's format returns, reading unknown TIFF tags when
     *         {@code readUnknownTags}
     */
    static IIOMetadata read(byte[] file, boolean readUnknownTags) throws IOException {
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
            var reader = ImageIO.getImageReaders(stream).next();
            reader.setInput(stream);
            ImageReadParam param = reader.getDefaultReadParam();
            if (param instanceof TIFFImageReadParam tiffParam) {
                tiffParam.setReadUnknownTags(readUnknownTags);
            }
            return reader.readAll(0, param).getMetadata();
        }
    }

    static IIOMetadata read(byte[] file) throws IOException {
        return read(file, false);
    }
}
