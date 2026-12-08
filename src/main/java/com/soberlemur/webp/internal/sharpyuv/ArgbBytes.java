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
package com.soberlemur.webp.internal.sharpyuv;

/**
 * The {@code uint8_t} view that C code takes of a {@code uint32_t} ARGB buffer, as in
 * {@code (const uint8_t*)picture->argb}. libwebp's reference is little-endian, so byte {@code k} is byte {@code k & 3}
 * of pixel {@code k >> 2}, least significant first: channel {@code c} (0 alpha, 1 red, 2 green, 3 blue) of pixel
 * {@code i} is at {@code 4 * i + 3 - c} ({@code CHANNEL_OFFSET} in src/dsp/yuv.h). Byte offsets are {@code int}, so a
 * buffer read this way holds at most {@code Integer.MAX_VALUE / 4} pixels.
 */
public final class ArgbBytes {

    private ArgbBytes() {
        // static access only
    }

    /**
     * @param argb   the packed pixels
     * @param offset the byte offset, the value C adds to the {@code uint8_t*} base pointer
     * @return the byte, in [0, 255]
     */
    public static int byteAt(int[] argb, int offset) {
        return (argb[offset >> 2] >>> ((offset & 3) << 3)) & 0xff;
    }
}
