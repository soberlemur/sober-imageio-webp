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

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static java.util.Objects.requireNonNull;

/**
 * The little-endian dump format shared with the C harness (docs/DESIGN.md §8.3, tools/harness/wdmp.h). Files whose name
 * ends in {@code .gz} are gzip-compressed.
 */
public final class Wdmp {

    private static final byte[] MAGIC = "WDMP".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;

    public enum Type {
        U8(1, 1), I16(2, 2), U16(3, 2), I32(4, 4), U32(5, 4), I64(6, 8), U64(7, 8), F64(8, 8);

        private final int code;
        private final int size;

        Type(int code, int size) {
            this.code = code;
            this.size = size;
        }

        static Type of(int code) {
            return Arrays.stream(values()).filter(t -> t.code == code).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown WDMP type " + code));
        }
    }

    private record Entry(Type type, ByteBuffer payload) {
        int count() {
            return payload.capacity() / type.size;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public static Wdmp read(Path path) throws IOException {
        try (var in = Files.newInputStream(path)) {
            return read(path.getFileName().toString().endsWith(".gz") ? new GZIPInputStream(in) : in);
        }
    }

    public static Wdmp read(InputStream stream) throws IOException {
        var in = new DataInputStream(stream);
        var header = new byte[8];
        in.readFully(header);
        var headerBuffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        if (!Arrays.equals(header, 0, 4, MAGIC, 0, 4) || headerBuffer.getInt(4) != VERSION) {
            throw new IOException("Not a WDMP v" + VERSION + " stream");
        }
        var dump = new Wdmp();
        var nameLength = new byte[2];
        while (readOrEnd(in, nameLength)) {
            var name = new byte[Short.toUnsignedInt(ByteBuffer.wrap(nameLength).order(ByteOrder.LITTLE_ENDIAN).getShort())];
            in.readFully(name);
            var type = Type.of(in.readUnsignedByte());
            var countBytes = new byte[4];
            in.readFully(countBytes);
            int count = ByteBuffer.wrap(countBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
            var payload = new byte[Math.multiplyExact(count, type.size)];
            in.readFully(payload);
            dump.entries.put(new String(name, StandardCharsets.UTF_8), new Entry(type, wrap(payload)));
        }
        return dump;
    }

    private static boolean readOrEnd(DataInputStream in, byte[] buffer) throws IOException {
        int first = in.read();
        boolean more = first >= 0;
        if (more) {
            buffer[0] = (byte) first;
            try {
                in.readFully(buffer, 1, buffer.length - 1);
            } catch (EOFException e) {
                throw new IOException("Truncated WDMP stream", e);
            }
        }
        return more;
    }

    private static ByteBuffer wrap(byte[] payload) {
        return ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
    }

    public void write(Path path) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        try (var out = Files.newOutputStream(path)) {
            if (path.getFileName().toString().endsWith(".gz")) {
                // GZIPOutputStream writes a fixed header (no timestamp), so the output is reproducible
                try (var gzip = new GZIPOutputStream(out)) {
                    write(gzip);
                }
            } else {
                write(out);
            }
        }
    }

    public void write(OutputStream out) throws IOException {
        var bytes = new ByteArrayOutputStream();
        bytes.write(MAGIC);
        bytes.write(wrap(new byte[4]).putInt(VERSION).array());
        for (var entry : entries.entrySet()) {
            var name = entry.getKey().getBytes(StandardCharsets.UTF_8);
            var header = wrap(new byte[2 + name.length + 1 + 4]);
            header.putShort((short) name.length).put(name).put((byte) entry.getValue().type().code).putInt(entry.getValue().count());
            bytes.write(header.array());
            bytes.write(entry.getValue().payload().array());
        }
        bytes.writeTo(out);
    }

    public Wdmp putBytes(String name, byte[] values) {
        entries.put(name, new Entry(Type.U8, wrap(values.clone())));
        return this;
    }

    public Wdmp putInts(String name, Type type, int[] values) {
        var payload = wrap(new byte[values.length * type.size]);
        for (int value : values) {
            switch (type.size) {
                case 1 -> payload.put((byte) value);
                case 2 -> payload.putShort((short) value);
                case 4 -> payload.putInt(value);
                default -> throw new IllegalArgumentException("Not an int type: " + type);
            }
        }
        entries.put(name, new Entry(type, payload.rewind()));
        return this;
    }

    public Wdmp putLongs(String name, Type type, long[] values) {
        var payload = wrap(new byte[values.length * Type.I64.size]);
        for (long value : values) {
            payload.putLong(value);
        }
        if (type.size != Type.I64.size) {
            throw new IllegalArgumentException("Not a 64-bit type: " + type);
        }
        entries.put(name, new Entry(type, payload.rewind()));
        return this;
    }

    public boolean contains(String name) {
        return entries.containsKey(name);
    }

    public Type type(String name) {
        return entry(name).type();
    }

    private Entry entry(String name) {
        return requireNonNull(entries.get(name), () -> "Missing WDMP record " + name);
    }

    /**
     * @return the raw bytes of a U8 record
     */
    public byte[] bytes(String name) {
        var entry = entry(name);
        if (entry.type() != Type.U8) {
            throw new IllegalArgumentException(name + " is " + entry.type());
        }
        return entry.payload().array().clone();
    }

    /**
     * @return the values of a record with elements of up to 32 bits; unsigned types are zero-extended, U32 keeps the
     * bit pattern
     */
    public int[] ints(String name) {
        var entry = entry(name);
        var payload = entry.payload().duplicate().order(ByteOrder.LITTLE_ENDIAN);
        var values = new int[entry.count()];
        for (int i = 0; i < values.length; i++) {
            values[i] = switch (entry.type()) {
                case U8 -> Byte.toUnsignedInt(payload.get());
                case I16 -> payload.getShort();
                case U16 -> Short.toUnsignedInt(payload.getShort());
                case I32, U32 -> payload.getInt();
                default -> throw new IllegalArgumentException(name + " is " + entry.type());
            };
        }
        return values;
    }

    /**
     * @return the values of any integer record; unsigned types are zero-extended, U64 keeps the bit pattern
     */
    public long[] longs(String name) {
        var entry = entry(name);
        var payload = entry.payload().duplicate().order(ByteOrder.LITTLE_ENDIAN);
        var values = new long[entry.count()];
        for (int i = 0; i < values.length; i++) {
            values[i] = switch (entry.type()) {
                case U8 -> Byte.toUnsignedLong(payload.get());
                case I16 -> payload.getShort();
                case U16 -> Short.toUnsignedLong(payload.getShort());
                case I32 -> payload.getInt();
                case U32 -> Integer.toUnsignedLong(payload.getInt());
                case I64, U64 -> payload.getLong();
                case F64 -> throw new IllegalArgumentException(name + " is " + entry.type());
            };
        }
        return values;
    }
}
