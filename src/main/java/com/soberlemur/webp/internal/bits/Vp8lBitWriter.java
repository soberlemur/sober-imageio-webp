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
 * VP8LBitWriter, as compiled on 64-bit targets (64-bit accumulator, 32-bit writes). Bits are written into bytes in
 * increasing addresses (little endian), and within a byte least-significant-bit first. A new instance is in the state of
 * a zeroed C struct; call {@link #init(long)} before writing.
 * <p>
 * The C {@code error} flag is kept: it is set when the buffer cannot grow. After writing all bits the caller must observe
 * {@link #error()}.
 *
 * @libwebp src/utils/bit_writer_utils.h VP8LBitWriter
 */
public final class Vp8lBitWriter {

    // This is the minimum amount of size the memory buffer is guaranteed to grow when extra space is needed.
    private static final long MIN_EXTRA_SIZE = 32768;
    private static final int WRITER_BYTES = 4;  // VP8L_WRITER_BYTES, sizeof(vp8l_wtype_t)
    private static final int WRITER_BITS = 32;  // VP8L_WRITER_BITS, 8 * sizeof(vp8l_wtype_t)

    private final int maxBufferSize;
    private long bits;  // bit accumulator
    private int used;  // number of bits used in accumulator
    private byte[] buf = EMPTY;  // start of buffer; its length is C's 'end - buf'
    private int cur;  // current write position
    private boolean error;

    /**
     * The state that {@code VP8LBitWriterReset} restores, captured by the C idiom {@code VP8LBitWriter bw_init = *bw}.
     */
    public record Mark(long bits, int used, int cur, boolean error) {
    }

    public Vp8lBitWriter() {
        this(MAX_BUFFER_SIZE);
    }

    /**
     * @param maxBufferSize the size the buffer can't exceed: past it the writer sets its error flag, as C's does when an
     *                      allocation fails
     */
    public Vp8lBitWriter(int maxBufferSize) {
        this.maxBufferSize = maxBufferSize;
    }

    /**
     * @return the size the buffer can't exceed
     */
    public int maxBufferSize() {
        return maxBufferSize;
    }

    /**
     * @return false in case of memory allocation error
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterInit
     */
    public boolean init(long expectedSize) {
        bits = 0;
        used = 0;
        buf = EMPTY;
        cur = 0;
        error = false;
        return resize(expectedSize);
    }

    /**
     * @return true on success
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterResize
     */
    private boolean resize(long extraSize) {
        final int maxBytes = buf.length;
        final int currentSize = cur;
        final long sizeRequired = (long) currentSize + extraSize;
        final boolean fits = sizeRequired <= maxBufferSize;
        if (fits) {
            if (maxBytes == 0 || sizeRequired > maxBytes) {
                long allocatedSize = (3L * maxBytes) >> 1;
                if (allocatedSize < sizeRequired) {
                    allocatedSize = sizeRequired;
                }
                // make allocated size multiple of 1k
                allocatedSize = ((allocatedSize >> 10) + 1) << 10;
                final byte[] allocatedBuf = new byte[(int) Math.min(allocatedSize, maxBufferSize)];
                System.arraycopy(buf, 0, allocatedBuf, 0, currentSize);
                buf = allocatedBuf;
            }
        } else {
            error = true;
        }
        return fits;
    }

    /**
     * Copies the written bytes and the bit state of this writer into {@code dst}.
     *
     * @return false in case of memory allocation error
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterClone
     */
    public boolean cloneInto(Vp8lBitWriter dst) {
        final int currentSize = cur;
        dst.cur = 0;
        final boolean ok = dst.resize(currentSize);
        if (ok) {
            System.arraycopy(buf, 0, dst.buf, 0, currentSize);
            dst.bits = bits;
            dst.used = used;
            dst.error = error;
            dst.cur = currentSize;
        }
        return ok;
    }

    /**
     * Release any pending memory and zeroes the object.
     *
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterWipeOut
     */
    public void wipeOut() {
        bits = 0;
        used = 0;
        buf = EMPTY;
        cur = 0;
        error = false;
    }

    /**
     * @return the state to pass to {@link #reset(Mark)}
     */
    public Mark mark() {
        return new Mark(bits, used, cur, error);
    }

    /**
     * Resets the cursor of this writer to when it was like in {@code init}. The buffer content is not restored.
     *
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterReset
     */
    public void reset(Mark init) {
        bits = init.bits();
        used = init.used();
        cur = init.cur();
        error = init.error();
    }

    /**
     * Swaps the memory held by two BitWriters.
     *
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterSwap
     */
    public void swap(Vp8lBitWriter other) {
        final long tmpBits = bits;
        final int tmpUsed = used;
        final byte[] tmpBuf = buf;
        final int tmpCur = cur;
        final boolean tmpError = error;
        bits = other.bits;
        used = other.used;
        buf = other.buf;
        cur = other.cur;
        error = other.error;
        other.bits = tmpBits;
        other.used = tmpUsed;
        other.buf = tmpBuf;
        other.cur = tmpCur;
        other.error = tmpError;
    }

    /**
     * Flushes {@value #WRITER_BITS} bits from the written state.
     *
     * @libwebp src/utils/bit_writer_utils.c VP8LPutBitsFlushBits
     */
    private void flushBits() {
        // If needed, make some room by flushing some bits out.
        if (buf.length - cur < WRITER_BYTES && !resize(buf.length + MIN_EXTRA_SIZE)) {
            cur = 0;
            error = true;
        } else {
            final int word = (int) bits;
            buf[cur] = (byte) word;
            buf[cur + 1] = (byte) (word >>> 8);
            buf[cur + 2] = (byte) (word >>> 16);
            buf[cur + 3] = (byte) (word >>> 24);
            cur += WRITER_BYTES;
            bits >>>= WRITER_BITS;
            used -= WRITER_BITS;
        }
    }

    /**
     * Writes the {@code nBits} (at most 32) least significant bits of {@code bits}. Higher bits of {@code bits} must be
     * zero.
     *
     * @libwebp src/utils/bit_writer_utils.h VP8LPutBits
     */
    public void putBits(int bits, int nBits) {
        if (nBits != 0) {
            if (used >= WRITER_BITS) {
                flushBits();
            }
            this.bits |= Integer.toUnsignedLong(bits) << used;
            used += nBits;
        }
    }

    /**
     * Finalize the bitstream coding.
     *
     * @return the internal buffer, whose valid length is {@link #numBytes()}
     * @libwebp src/utils/bit_writer_utils.c VP8LBitWriterFinish
     */
    public byte[] finish() {
        // flush leftover bits
        if (resize((used + 7) >> 3)) {
            while (used > 0) {
                buf[cur++] = (byte) bits;
                bits >>>= 8;
                used -= 8;
            }
            used = 0;
        }
        return buf;
    }

    /**
     * @libwebp src/utils/bit_writer_utils.h VP8LBitWriterNumBytes
     */
    public int numBytes() {
        return cur + ((used + 7) >> 3);
    }

    /**
     * @return the internal buffer
     */
    public byte[] buf() {
        return buf;
    }

    /**
     * @return true if a memory allocation failed while writing
     */
    public boolean error() {
        return error;
    }
}
