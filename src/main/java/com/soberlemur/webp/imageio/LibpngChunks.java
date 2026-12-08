/*
 * Created on 08/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright (c) 2018-2024 Cosmin Truta
 * Copyright (c) 1998-2002,2004,2006-2018 Glenn Randers-Pehrson
 * Copyright (c) 1996-1997 Andreas Dilger
 * Copyright (c) 1995-1996 Guy Eric Schalnat, Group 42, Inc.
 *
 * This code is released under the libpng license.
 * For conditions of distribution and use, see the disclaimer
 * and license in png.h
 *
 * Contains code adapted from libpng 1.6.43 png.c and pngrutil.c. In this repository libpng's license, the text png.h
 * refers to, is in licenses/libpng/LICENSE; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.imageio;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.IntStream;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * What libpng 1.6.43 keeps of the {@code iCCP} and {@code eXIf} chunks of a PNG file, which is what cwebp's PNG reader
 * gets from it. libpng drops a chunk that fails one of these checks, with a warning, and cwebp then writes no chunk for
 * it. The checks of the ICC profile itself are the same in every libpng 1.6 release; the size limit of the chunk and
 * the {@code eXIf} check are those of 1.6.43.
 */
final class LibpngChunks {

    // png_handle_iCCP: the keyword, its separator and the compression method are read together, at most 81 bytes
    private static final int KEYWORD_READ_LENGTH = 81;
    private static final int MAX_KEYWORD_LENGTH = 79;
    private static final int MIN_ICCP_LENGTH = 14;
    // the minimum 'zlib' stream: the 2 byte header, 5 bytes minimum 'deflate' stream and the 4 byte checksum
    private static final int MIN_ZLIB_LENGTH = 11;
    private static final int ZLIB_HEADER_SIZE = 2;
    private static final int Z_DEFLATED = 8;
    private static final int MAX_WINDOW_BITS_CODE = 7;
    private static final int PRESET_DICTIONARY = 0x20;
    private static final int ICC_HEADER_SIZE = 132;
    private static final int ICC_TAG_SIZE = 12;
    private static final int ICC_TAG_COUNT_OFFSET = 128;
    // PNG_USER_CHUNK_MALLOC_MAX, libpng's default limit (cwebp raises it to the file size for larger files)
    private static final long CHUNK_MALLOC_MAX = 8_000_000;
    // (2^32-4-132)/12: maximum possible tag count
    private static final long MAX_TAG_COUNT = 357_913_930;
    // the ICC limit of the rendering intent
    private static final long MAX_INTENT = 0xffff;
    private static final long SIGNATURE_ACSP = 0x61637370;
    private static final long COLOR_SPACE_RGB = 0x52474220;
    private static final long COLOR_SPACE_GRAY = 0x47524159;
    private static final long CLASS_ABSTRACT = 0x61627374;
    private static final long CLASS_DEVICE_LINK = 0x6c696e6b;
    private static final long PCS_XYZ = 0x58595a20;
    private static final long PCS_LAB = 0x4c616220;

    private LibpngChunks() {
        // static helpers only
    }

    /**
     * Decompresses the profile of an {@code iCCP} chunk as libpng does: first the 132 byte header, then the tag table,
     * then the rest of the profile, with checks after the first two steps. The profile is as long as its header says:
     * compressed data past it is ignored.
     *
     * @param keyword    the profile name
     * @param compressed the zlib stream of the chunk
     * @param color      whether the PNG colour type has the colour bit (types 2, 3 and 6)
     * @return the profile, or null if libpng drops it
     * @libpng pngrutil.c png_handle_iCCP (part of)
     */
    static byte[] iccProfile(String keyword, byte[] compressed, boolean color) {
        final int keywordLength = keyword.getBytes(StandardCharsets.ISO_8859_1).length;
        final long length = keywordLength + 2L + compressed.length;
        final long readLength = Math.min(KEYWORD_READ_LENGTH, length);
        // "too short", "too short" again after the keyword, then "bad keyword"
        final boolean valid = length >= MIN_ICCP_LENGTH && length - readLength >= MIN_ZLIB_LENGTH && keywordLength >= 1
                && keywordLength <= MAX_KEYWORD_LENGTH && isValidZlibHeader(compressed);
        return valid ? inflateProfile(compressed, color) : null;
    }

    /**
     * @return whether libpng keeps an {@code eXIf} chunk with this data: at least 2 bytes, starting with the byte order
     * mark "II" or "MM"
     * @libpng pngrutil.c png_handle_eXIf (part of)
     */
    static boolean exifAccepted(byte[] exif) {
        return exif != null && exif.length >= 2 && (exif[1] == 'M' || exif[1] == 'I') && exif[0] == exif[1];
    }

    /**
     * The checks zlib makes on the zlib header when the stream starts, and libpng's own check of the window size.
     */
    private static boolean isValidZlibHeader(byte[] compressed) {
        final int cmf = compressed[0] & 0xff;
        final int flg = compressed[1] & 0xff;
        return (cmf * 256 + flg) % 31 == 0 && (cmf & 0x0f) == Z_DEFLATED && cmf >> 4 <= MAX_WINDOW_BITS_CODE && (flg & PRESET_DICTIONARY) == 0;
    }

    private static byte[] inflateProfile(byte[] compressed, boolean color) {
        // the header was checked already, and libpng doesn't look at the checksum once it has the whole profile
        final var inflater = new Inflater(true);
        byte[] profile = null;
        try {
            inflater.setInput(compressed, ZLIB_HEADER_SIZE, compressed.length - ZLIB_HEADER_SIZE);
            final var header = new byte[ICC_HEADER_SIZE];
            if (inflateRead(inflater, header, 0, ICC_HEADER_SIZE) && checkLength(uint32(header, 0)) && checkHeader(header, color)) {
                profile = inflateTagsAndData(inflater, header);
            }
        } finally {
            inflater.end();
        }
        return profile;
    }

    private static byte[] inflateTagsAndData(Inflater inflater, byte[] header) {
        final int profileLength = (int) uint32(header, 0);
        final int dataStart = ICC_HEADER_SIZE + ICC_TAG_SIZE * (int) uint32(header, ICC_TAG_COUNT_OFFSET);
        final var profile = Arrays.copyOf(header, profileLength);
        final boolean complete = inflateRead(inflater, profile, ICC_HEADER_SIZE, dataStart - ICC_HEADER_SIZE) && checkTagTable(profile)
                && inflateRead(inflater, profile, dataStart, profileLength - dataStart);
        return complete ? profile : null;
    }

    /**
     * Inflates {@code size} bytes into {@code out} at {@code offset}. As in libpng, the end of the input or of the
     * stream stops it, and so does a zlib error, but the bytes produced before the error count.
     *
     * @return whether all {@code size} bytes were produced
     * @libpng pngrutil.c png_inflate_read (part of)
     */
    private static boolean inflateRead(Inflater inflater, byte[] out, int offset, int size) {
        final long start = inflater.getBytesWritten();
        long produced = 0;
        try {
            int inflated = 1;
            while (produced < size && inflated > 0) {
                inflated = inflater.inflate(out, offset + (int) produced, size - (int) produced);
                produced += inflated;
            }
        } catch (DataFormatException e) {
            // the Inflater still counts the bytes it wrote before the error
            produced = inflater.getBytesWritten() - start;
        }
        return produced == size;
    }

    /**
     * @return false if the profile is shorter than its header ("too short") or longer than libpng's chunk limit
     * ("exceeds application limits")
     * @libpng png.c png_icc_check_length
     */
    private static boolean checkLength(long profileLength) {
        return profileLength >= ICC_HEADER_SIZE && profileLength <= CHUNK_MALLOC_MAX;
    }

    /**
     * The header checks. The length check of the C function always passes when reading, where the length comes from
     * the header itself. Out of range intents, a PCS illuminant other than D50 and unknown or NamedColor profile classes
     * are only warnings.
     *
     * @param header the first 132 bytes of the profile
     * @libpng png.c png_icc_check_header
     */
    private static boolean checkHeader(byte[] header, boolean color) {
        final long profileLength = uint32(header, 0);
        final long tagCount = uint32(header, ICC_TAG_COUNT_OFFSET);
        // "invalid length": version 4 profiles must be a multiple of 4 bytes long
        final boolean validLength = (header[8] & 0xff) <= 3 || (profileLength & 3) == 0;
        // "tag count too large" (truncated tag table)
        final boolean validTagCount = tagCount <= MAX_TAG_COUNT && profileLength >= ICC_HEADER_SIZE + ICC_TAG_SIZE * tagCount;
        // "invalid rendering intent", then "invalid signature"
        return validLength && validTagCount && uint32(header, 64) < MAX_INTENT && uint32(header, 36) == SIGNATURE_ACSP
                && colorSpaceMatches(uint32(header, 16), color) && isEmbeddable(uint32(header, 12)) && isPcsEncoding(uint32(header, 20));
    }

    /**
     * The PNG specification requires an RGB colour space for colour images and a greyscale one for greyscale images.
     */
    private static boolean colorSpaceMatches(long colorSpace, boolean color) {
        return color ? colorSpace == COLOR_SPACE_RGB : colorSpace == COLOR_SPACE_GRAY;
    }

    /**
     * Abstract and DeviceLink profiles may not be embedded in an image.
     */
    private static boolean isEmbeddable(long profileClass) {
        return profileClass != CLASS_ABSTRACT && profileClass != CLASS_DEVICE_LINK;
    }

    /**
     * The PCS must be encoded either in XYZ or Lab ("unexpected ICC PCS encoding").
     */
    private static boolean isPcsEncoding(long pcs) {
        return pcs == PCS_XYZ || pcs == PCS_LAB;
    }

    /**
     * @param profile the header and the whole tag table
     * @return false if a tag lies outside the profile; a tag start that isn't a multiple of 4 is only a warning
     * @libpng png.c png_icc_check_tag_table
     */
    private static boolean checkTagTable(byte[] profile) {
        final long profileLength = uint32(profile, 0);
        final int tagCount = (int) uint32(profile, ICC_TAG_COUNT_OFFSET);
        return IntStream.range(0, tagCount).map(tag -> ICC_HEADER_SIZE + ICC_TAG_SIZE * tag).allMatch(tag -> {
            final long tagStart = uint32(profile, tag + 4);
            final long tagLength = uint32(profile, tag + 8);
            return tagStart <= profileLength && tagLength <= profileLength - tagStart;
        });
    }

    private static long uint32(byte[] data, int offset) {
        return Integer.toUnsignedLong(ByteBuffer.wrap(data).getInt(offset));
    }
}
