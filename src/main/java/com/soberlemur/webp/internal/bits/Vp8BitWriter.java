/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/bit_writer_utils.c, src/utils/bit_writer_utils.h. In this repository libwebp's
 * COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.bits;

import static com.soberlemur.webp.internal.bits.BufferLimits.EMPTY;
import static com.soberlemur.webp.internal.bits.BufferLimits.MAX_BUFFER_SIZE;

/**
 * Bit-writing: the boolean entropy coder of the VP8 bitstream. A new instance is in the state of a zeroed C struct; call
 * {@link #init(long)} before writing.
 * <p>
 * The C {@code error} flag is kept: it is set when the buffer cannot grow, and later writes are dropped as in C.
 *
 * @libwebp src/utils/bit_writer_utils.h VP8BitWriter
 */
public final class Vp8BitWriter {

    // renorm_sizes[i] = 8 - log2(i)
    private static final int[] K_NORM = { //
            7, 6, 6, 5, 5, 5, 5, 4, 4, 4, 4, 4, 4, 4, 4, 3, 3, 3, 3, 3, 3, 3, //
            3, 3, 3, 3, 3, 3, 3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, //
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, //
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, //
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, //
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0 };

    // range = ((range + 1) << kVP8Log2Range[range]) - 1
    private static final int[] K_NEW_RANGE = { //
            127, 127, 191, 127, 159, 191, 223, 127, 143, 159, 175, 191, 207, 223, 239, 127, //
            135, 143, 151, 159, 167, 175, 183, 191, 199, 207, 215, 223, 231, 239, 247, 127, //
            131, 135, 139, 143, 147, 151, 155, 159, 163, 167, 171, 175, 179, 183, 187, 191, //
            195, 199, 203, 207, 211, 215, 219, 223, 227, 231, 235, 239, 243, 247, 251, 127, //
            129, 131, 133, 135, 137, 139, 141, 143, 145, 147, 149, 151, 153, 155, 157, 159, //
            161, 163, 165, 167, 169, 171, 173, 175, 177, 179, 181, 183, 185, 187, 189, 191, //
            193, 195, 197, 199, 201, 203, 205, 207, 209, 211, 213, 215, 217, 219, 221, 223, //
            225, 227, 229, 231, 233, 235, 237, 239, 241, 243, 245, 247, 249, 251, 253, 127 };

    private static final int MIN_BUFFER_SIZE = 1024;

    private final int maxBufferSize;
    private int range;  // range-1
    private int value;
    private int run;  // number of outstanding bits
    private int nbBits;  // number of pending bits
    // internal buffer. Re-allocated regularly. Its length is C's max_pos.
    private byte[] buf = EMPTY;
    private int pos;
    private boolean error;  // true in case of error

    public Vp8BitWriter() {
        this(MAX_BUFFER_SIZE);
    }

    /**
     * @param maxBufferSize the size the buffer can't exceed: past it the writer sets its error flag, as C's does when an
     *                      allocation fails
     */
    public Vp8BitWriter(int maxBufferSize) {
        this.maxBufferSize = maxBufferSize;
    }

    /**
     * @return the size the buffer can't exceed
     */
    public int maxBufferSize() {
        return maxBufferSize;
    }

    /**
     * Initialize the object. Allocates some initial memory based on expected_size.
     *
     * @return false in case of memory allocation error
     * @libwebp src/utils/bit_writer_utils.c VP8BitWriterInit
     */
    public boolean init(long expectedSize) {
        range = 255 - 1;
        value = 0;
        run = 0;
        nbBits = -8;
        pos = 0;
        error = false;
        buf = EMPTY;
        return expectedSize <= 0 || resize(expectedSize);
    }

    /**
     * @libwebp src/utils/bit_writer_utils.c BitWriterResize
     */
    private boolean resize(long extraSize) {
        final long neededSize = (long) pos + extraSize;
        final boolean fits = neededSize <= maxBufferSize;
        if (fits) {
            if (neededSize > buf.length) {
                long newSize = 2L * buf.length;
                if (newSize < neededSize) {
                    newSize = neededSize;
                }
                if (newSize < MIN_BUFFER_SIZE) {
                    newSize = MIN_BUFFER_SIZE;
                }
                final byte[] newBuf = new byte[(int) Math.min(newSize, maxBufferSize)];
                System.arraycopy(buf, 0, newBuf, 0, pos);
                buf = newBuf;
            }
        } else {
            error = true;
        }
        return fits;
    }

    /**
     * @libwebp src/utils/bit_writer_utils.c Flush
     */
    private void flush() {
        final int s = 8 + nbBits;
        final int bits = value >> s;
        value -= bits << s;
        nbBits -= 8;
        if ((bits & 0xff) != 0xff) {
            int p = pos;
            if (resize(run + 1L)) {
                if ((bits & 0x100) != 0 && p > 0) {  // overflow -> propagate carry over pending 0xff's
                    buf[p - 1]++;
                }
                final byte pending = (byte) ((bits & 0x100) != 0 ? 0x00 : 0xff);
                for (; run > 0; --run) {
                    buf[p++] = pending;
                }
                buf[p++] = (byte) (bits & 0xff);
                pos = p;
            }
        } else {
            run++;  // delay writing of bytes 0xff, pending eventual carry.
        }
    }

    /**
     * @return {@code bit}
     * @libwebp src/utils/bit_writer_utils.c VP8PutBit
     */
    public int putBit(int bit, int prob) {
        final int split = (range * prob) >> 8;
        if (bit != 0) {
            value += split + 1;
            range -= split + 1;
        } else {
            range = split;
        }
        if (range < 127) {  // emit 'shift' bits out and renormalize
            final int shift = K_NORM[range];
            range = K_NEW_RANGE[range];
            value <<= shift;
            nbBits += shift;
            if (nbBits > 0) {
                flush();
            }
        }
        return bit;
    }

    /**
     * @return {@code bit}
     * @libwebp src/utils/bit_writer_utils.c VP8PutBitUniform
     */
    public int putBitUniform(int bit) {
        final int split = range >> 1;
        if (bit != 0) {
            value += split + 1;
            range -= split + 1;
        } else {
            range = split;
        }
        if (range < 127) {
            range = K_NEW_RANGE[range];
            value <<= 1;
            nbBits += 1;
            if (nbBits > 0) {
                flush();
            }
        }
        return bit;
    }

    /**
     * Writes the {@code nbBits} least significant bits of {@code value}, most significant first. {@code nbBits} must be
     * in [1, 31].
     *
     * @libwebp src/utils/bit_writer_utils.c VP8PutBits
     */
    public void putBits(int value, int nbBits) {
        for (int mask = 1 << (nbBits - 1); mask != 0; mask >>>= 1) {
            putBitUniform(value & mask);
        }
    }

    /**
     * @libwebp src/utils/bit_writer_utils.c VP8PutSignedBits
     */
    public void putSignedBits(int value, int nbBits) {
        if (putBitUniform(value != 0 ? 1 : 0) != 0) {
            if (value < 0) {
                putBits(((-value) << 1) | 1, nbBits + 1);
            } else {
                putBits(value << 1, nbBits + 1);
            }
        }
    }

    /**
     * Finalize the bitstream coding.
     *
     * @return the internal buffer, whose valid length is {@link #size()}
     * @libwebp src/utils/bit_writer_utils.c VP8BitWriterFinish
     */
    public byte[] finish() {
        putBits(0, 9 - nbBits);
        nbBits = 0;  // pad with zeroes
        flush();
        return buf;
    }

    /**
     * Appends some bytes to the internal buffer. Data is copied. Only allowed right after {@link #init(long)} or
     * {@link #finish()}.
     *
     * @return false if the writer has pending bits or the buffer cannot grow
     * @libwebp src/utils/bit_writer_utils.c VP8BitWriterAppend
     */
    public boolean append(byte[] data, int offset, int size) {
        final boolean ok = nbBits == -8 && resize(size);  // Flush() must have been called
        if (ok) {
            System.arraycopy(data, offset, buf, pos, size);
            pos += size;
        }
        return ok;
    }

    /**
     * Release any pending memory and zeroes the object.
     *
     * @libwebp src/utils/bit_writer_utils.c VP8BitWriterWipeOut
     */
    public void wipeOut() {
        buf = EMPTY;
        range = 0;
        value = 0;
        run = 0;
        nbBits = 0;
        pos = 0;
        error = false;
    }

    /**
     * @return approximate write position (in bits)
     * @libwebp src/utils/bit_writer_utils.h VP8BitWriterPos
     */
    public long bitPosition() {
        final long pendingBits = 8 + nbBits;  // nbBits is <= 0, note
        return ((long) pos + run) * 8 + pendingBits;
    }

    /**
     * @return the internal buffer
     * @libwebp src/utils/bit_writer_utils.h VP8BitWriterBuf
     */
    public byte[] buf() {
        return buf;
    }

    /**
     * @return the size of the internal buffer
     * @libwebp src/utils/bit_writer_utils.h VP8BitWriterSize
     */
    public int size() {
        return pos;
    }

    /**
     * @return true in case of error
     */
    public boolean error() {
        return error;
    }
}
