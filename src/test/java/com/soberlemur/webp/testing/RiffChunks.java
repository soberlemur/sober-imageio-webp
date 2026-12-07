/*
 * Created on 25/11/26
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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * A minimal parser of WebP RIFF files, written from the container specification (RFC 9649), for container tests.
 *
 * @param riffSize the size field of the RIFF header
 * @param chunks   the chunks in file order
 */
public record RiffChunks(long riffSize, List<Chunk> chunks) {

    /**
     * @param fourCc  the chunk tag
     * @param size    the size field of the chunk header
     * @param payload {@code size} bytes of chunk data (the padding byte is not included)
     */
    public record Chunk(String fourCc, long size, byte[] payload) {
    }

    public static RiffChunks parse(byte[] file) {
        var buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (!"RIFF".equals(fourCc(buffer, 0)) || !"WEBP".equals(fourCc(buffer, 8))) {
            throw new IllegalArgumentException("Not a WebP file");
        }
        long riffSize = Integer.toUnsignedLong(buffer.getInt(4));
        var chunks = new ArrayList<Chunk>();
        int pos = 12;
        while (pos < file.length) {
            var tag = fourCc(buffer, pos);
            long size = Integer.toUnsignedLong(buffer.getInt(pos + 4));
            var payload = Arrays.copyOfRange(file, pos + 8, Math.toIntExact(pos + 8 + size));
            chunks.add(new Chunk(tag, size, payload));
            pos += 8 + Math.toIntExact(size + (size & 1));
        }
        return new RiffChunks(riffSize, List.copyOf(chunks));
    }

    private static String fourCc(ByteBuffer buffer, int offset) {
        var bytes = new byte[4];
        buffer.get(offset, bytes);
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    public Optional<Chunk> chunk(String fourCc) {
        return chunks.stream().filter(c -> c.fourCc().equals(fourCc)).findFirst();
    }
}
