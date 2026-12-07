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
package com.soberlemur.webp.internal.bits;

import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.Wdmp;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.zip.CRC32;

/**
 * Random operation scripts for the bit writers, executed both by the Java writers and by libwebp's (tools/harness,
 * {@code vp8l-bits} and {@code vp8-bits}). The op codes and the WDMP layout must match tools/harness/harness_bits.c.
 */
final class BitScripts {

    static final int VP8L_PUT = 0;
    static final int VP8L_MARK = 1;
    static final int VP8L_RESET = 2;
    static final int VP8L_CLONE = 3;
    static final int VP8L_SWAP = 4;

    static final int VP8_PUT_BIT = 0;
    static final int VP8_PUT_BIT_UNIFORM = 1;
    static final int VP8_PUT_BITS = 2;
    static final int VP8_PUT_SIGNED_BITS = 3;
    static final int VP8_FINISH = 4;
    static final int VP8_APPEND = 5;

    private static final int DATA_POOL_SIZE = 64;
    // cumulative percentages, indexed by op code
    private static final int[] VP8L_OP_WEIGHTS = { 85, 89, 93, 97, 100 };
    private static final int[] VP8_OP_WEIGHTS = { 60, 75, 85, 93, 96, 100 };

    /**
     * @param expectedSize the size passed to the writer's init
     * @param ops          op, a, b triples
     * @param data         payloads for VP8 appends
     */
    record Script(int expectedSize, int[] ops, byte[] data) {
        int numOps() {
            return ops.length / 3;
        }
    }

    record Result(byte[] out, long[] trace) {
        long outCrc() {
            var crc = new CRC32();
            crc.update(out);
            return crc.getValue();
        }

        long traceCrc() {
            var bytes = ByteBuffer.allocate(trace.length * Long.BYTES).order(ByteOrder.LITTLE_ENDIAN);
            Arrays.stream(trace).forEach(bytes::putLong);
            var crc = new CRC32();
            crc.update(bytes.array());
            return crc.getValue();
        }
    }

    private BitScripts() {
        // static helpers only
    }

    static List<Script> generate(long seed, int count, Function<SplitMix64, Script> generator) {
        var random = new SplitMix64(seed);
        var scripts = new ArrayList<Script>(count);
        for (int i = 0; i < count; i++) {
            scripts.add(generator.apply(random));
        }
        return scripts;
    }

    private static int opCount(SplitMix64 random) {
        int percent = random.nextInt(100);
        return percent < 90 ? random.nextInt(1, 200) : percent < 99 ? random.nextInt(201, 2000) : random.nextInt(2001, 20000);
    }

    /**
     * Mirrors only the cursor of a VP8LBitWriter, so that a reset is generated only when libwebp allows it (the mark
     * offset must not be past the cursor of the writer it is applied to).
     */
    private static final class CursorModel {
        private int cur;
        private int used;

        void put(int nBits) {
            if (nBits != 0) {
                if (used >= 32) {
                    cur += 4;
                    used -= 32;
                }
                used += nBits;
            }
        }

        CursorModel copy() {
            var copy = new CursorModel();
            copy.cur = cur;
            copy.used = used;
            return copy;
        }
    }

    static Script vp8l(SplitMix64 random) {
        int numOps = opCount(random);
        int expectedSize = random.chance(20) ? 0 : random.nextInt(1, 4096);
        var ops = new int[numOps * 3];
        var main = new CursorModel();
        var side = new CursorModel();
        var mark = main.copy();
        for (int i = 0; i < numOps; i++) {
            int op = pick(random, VP8L_OP_WEIGHTS);
            if (op == VP8L_RESET && mark.cur > main.cur) {
                op = VP8L_MARK;
            }
            int a = 0;
            int b = 0;
            switch (op) {
                case VP8L_PUT -> {
                    b = random.chance(10) ? 0 : random.nextInt(1, 32);
                    a = b == 0 ? 0 : b == 32 ? random.nextInt() : random.nextInt() & ((1 << b) - 1);
                    main.put(b);
                }
                case VP8L_MARK -> mark = main.copy();
                case VP8L_RESET -> main = mark.copy();
                case VP8L_CLONE -> side = main.copy();
                default -> {
                    var tmp = main;
                    main = side;
                    side = tmp;
                }
            }
            ops[3 * i] = op;
            ops[3 * i + 1] = a;
            ops[3 * i + 2] = b;
        }
        return new Script(expectedSize, ops, new byte[0]);
    }

    static Script vp8(SplitMix64 random) {
        int numOps = opCount(random);
        int expectedSize = random.chance(20) ? 0 : random.nextInt(1, 2000);
        int mode = random.nextInt(4);
        var data = new byte[DATA_POOL_SIZE];
        random.nextBytes(data);
        var ops = new int[numOps * 3];
        for (int i = 0; i < numOps; i++) {
            boolean last = i == numOps - 1;
            int op = last && random.chance(70) ? VP8_FINISH : vp8Op(random);
            int a = 0;
            int b = 0;
            switch (op) {
                case VP8_PUT_BIT -> {
                    b = probability(random, mode);
                    a = bit(random, mode);
                }
                case VP8_PUT_BIT_UNIFORM -> a = random.nextInt(2);
                case VP8_PUT_BITS -> {
                    b = random.nextInt(1, 31);
                    a = random.nextInt();
                }
                case VP8_PUT_SIGNED_BITS -> {
                    b = random.nextInt(1, 30);
                    a = signedValue(random, b);
                }
                case VP8_APPEND -> {
                    a = random.nextInt(DATA_POOL_SIZE);
                    b = random.nextInt(1, DATA_POOL_SIZE - a);
                }
                default -> {
                    // VP8_FINISH has no arguments
                }
            }
            ops[3 * i] = op;
            ops[3 * i + 1] = a;
            ops[3 * i + 2] = b;
        }
        return new Script(expectedSize, ops, data);
    }

    private static int vp8Op(SplitMix64 random) {
        return pick(random, VP8_OP_WEIGHTS);
    }

    /**
     * @return the index of the weight bucket a random percentage falls in
     */
    private static int pick(SplitMix64 random, int[] cumulativePercent) {
        int percent = random.nextInt(100);
        int index = 0;
        while (percent >= cumulativePercent[index]) {
            index++;
        }
        return index;
    }

    // modes: 0 random, 1 improbable ones, 2 probable zeros, 3 extreme probabilities (long runs, carries)
    private static int probability(SplitMix64 random, int mode) {
        return switch (mode) {
            case 1 -> random.nextInt(1, 16);
            case 2 -> random.nextInt(240, 255);
            case 3 -> random.nextBoolean() ? 1 : 255;
            default -> random.nextInt(0, 255);
        };
    }

    private static int bit(SplitMix64 random, int mode) {
        return switch (mode) {
            case 1 -> random.chance(80) ? 1 : 0;
            case 2 -> random.chance(5) ? 1 : 0;
            default -> random.nextInt(2);
        };
    }

    private static int signedValue(SplitMix64 random, int nbBits) {
        long limit = (1L << nbBits) - 1;
        if (random.chance(20)) {
            limit = (1L << 30) - 1;
        }
        return (int) (Long.remainderUnsigned(random.nextLong(), 2 * limit + 1) - limit);
    }

    static Result runVp8l(Script script) {
        var main = new Vp8lBitWriter();
        var side = new Vp8lBitWriter();
        main.init(script.expectedSize());
        side.init(0);
        var mark = main.mark();
        var trace = new long[script.numOps() + 1];
        int[] ops = script.ops();
        for (int i = 0; i < script.numOps(); i++) {
            switch (ops[3 * i]) {
                case VP8L_PUT -> main.putBits(ops[3 * i + 1], ops[3 * i + 2]);
                case VP8L_MARK -> mark = main.mark();
                case VP8L_RESET -> main.reset(mark);
                case VP8L_CLONE -> main.cloneInto(side);
                case VP8L_SWAP -> main.swap(side);
                default -> throw new IllegalArgumentException("Bad op " + ops[3 * i]);
            }
            trace[i] = main.numBytes();
        }
        var mainBytes = main.finish();
        var sideBytes = side.finish();
        trace[script.numOps()] = side.numBytes();
        var out = Arrays.copyOf(mainBytes, main.numBytes() + side.numBytes());
        System.arraycopy(sideBytes, 0, out, main.numBytes(), side.numBytes());
        return new Result(out, trace);
    }

    static Result runVp8(Script script) {
        var bw = new Vp8BitWriter();
        bw.init(script.expectedSize());
        var trace = new long[2 * script.numOps()];
        int[] ops = script.ops();
        for (int i = 0; i < script.numOps(); i++) {
            int a = ops[3 * i + 1];
            int b = ops[3 * i + 2];
            long ret = switch (ops[3 * i]) {
                case VP8_PUT_BIT -> bw.putBit(a, b);
                case VP8_PUT_BIT_UNIFORM -> bw.putBitUniform(a);
                case VP8_PUT_BITS -> {
                    bw.putBits(a, b);
                    yield 0;
                }
                case VP8_PUT_SIGNED_BITS -> {
                    bw.putSignedBits(a, b);
                    yield 0;
                }
                case VP8_FINISH -> {
                    bw.finish();
                    yield 0;
                }
                case VP8_APPEND -> bw.append(script.data(), a, b) ? 1 : 0;
                default -> throw new IllegalArgumentException("Bad op " + ops[3 * i]);
            };
            trace[2 * i] = ret;
            trace[2 * i + 1] = bw.bitPosition();
        }
        return new Result(Arrays.copyOf(bw.buf(), bw.size()), trace);
    }

    /**
     * @return the harness input for {@code scripts}
     */
    static Wdmp toWdmp(List<Script> scripts) {
        int totalOps = scripts.stream().mapToInt(s -> s.ops().length).sum();
        int totalData = scripts.stream().mapToInt(s -> s.data().length).sum();
        var expected = new int[scripts.size()];
        var caseOps = new int[scripts.size() + 1];
        var caseData = new int[scripts.size() + 1];
        var ops = new int[totalOps];
        var data = new byte[totalData];
        for (int i = 0; i < scripts.size(); i++) {
            var script = scripts.get(i);
            expected[i] = script.expectedSize();
            System.arraycopy(script.ops(), 0, ops, caseOps[i] * 3, script.ops().length);
            System.arraycopy(script.data(), 0, data, caseData[i], script.data().length);
            caseOps[i + 1] = caseOps[i] + script.numOps();
            caseData[i + 1] = caseData[i] + script.data().length;
        }
        return new Wdmp().putInts("expected_size", Wdmp.Type.I32, expected).putInts("case_ops", Wdmp.Type.U32, caseOps)
                .putInts("ops", Wdmp.Type.I32, ops).putInts("case_data", Wdmp.Type.U32, caseData).putBytes("data", data);
    }

    /**
     * @return the per-case results written by the harness
     */
    static List<Result> fromWdmp(Wdmp dump) {
        var out = dump.bytes("out");
        var caseOut = dump.ints("case_out");
        var trace = dump.longs("trace");
        var caseTrace = dump.ints("case_trace");
        var results = new ArrayList<Result>(caseOut.length - 1);
        for (int i = 0; i + 1 < caseOut.length; i++) {
            results.add(new Result(Arrays.copyOfRange(out, caseOut[i], caseOut[i + 1]),
                    Arrays.copyOfRange(trace, caseTrace[i], caseTrace[i + 1])));
        }
        return results;
    }
}
