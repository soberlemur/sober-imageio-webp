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
 * Ported from libwebp src/enc/picture_enc.c, src/webp/encode.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.bits;

import static com.soberlemur.webp.internal.bits.BufferLimits.EMPTY;
import static com.soberlemur.webp.internal.bits.BufferLimits.MAX_BUFFER_SIZE;

/**
 * The in-memory output of an encode: libwebp's {@code WebPMemoryWriter} together with its writer function
 * {@code WebPMemoryWrite}.
 *
 * @libwebp src/webp/encode.h WebPMemoryWriter
 */
public final class MemoryWriter {

    private static final int MIN_BUFFER_SIZE = 8192;

    private final int maxBufferSize;
    private byte[] mem = EMPTY;  // final buffer (of size 'max_size', larger than 'size').
    private int size;  // final size

    /**
     * @libwebp src/enc/picture_enc.c WebPMemoryWriterInit
     */
    public MemoryWriter() {
        this(MAX_BUFFER_SIZE);
    }

    MemoryWriter(int maxBufferSize) {
        this.maxBufferSize = maxBufferSize;
    }

    /**
     * @return the size the buffer can't exceed, which is also the limit of the bit writers of the encodes writing here
     */
    public int maxBufferSize() {
        return maxBufferSize;
    }

    /**
     * Appends {@code dataSize} bytes of {@code data} starting at {@code offset}.
     *
     * @return false if the buffer cannot grow
     * @libwebp src/enc/picture_enc.c WebPMemoryWrite
     */
    public boolean write(byte[] data, int offset, int dataSize) {
        final long nextSize = (long) size + dataSize;
        final boolean fits = nextSize <= maxBufferSize;
        if (fits) {
            if (nextSize > mem.length) {
                long nextMaxSize = 2L * mem.length;
                if (nextMaxSize < nextSize) {
                    nextMaxSize = nextSize;
                }
                if (nextMaxSize < MIN_BUFFER_SIZE) {
                    nextMaxSize = MIN_BUFFER_SIZE;
                }
                final byte[] newMem = new byte[(int) Math.min(nextMaxSize, maxBufferSize)];
                System.arraycopy(mem, 0, newMem, 0, size);
                mem = newMem;
            }
            System.arraycopy(data, offset, mem, size, dataSize);
            size += dataSize;
        }
        return fits;
    }

    /**
     * @return the buffer holding the written bytes, larger than {@link #size()}
     */
    public byte[] mem() {
        return mem;
    }

    /**
     * @return the number of bytes written
     */
    public int size() {
        return size;
    }
}
