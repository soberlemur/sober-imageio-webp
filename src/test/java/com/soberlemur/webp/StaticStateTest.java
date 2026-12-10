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
package com.soberlemur.webp;

import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.bits.Vp8BitWriter;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.riff.LossyHeaders;
import com.soberlemur.webp.internal.riff.RiffWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Separate writer instances must be usable on different threads at the same time (task.md, docs/DESIGN.md §3.5): no
 * class may have mutable static state, and the {@code static final} lookup tables must never be modified.
 */
class StaticStateTest {

    private static final Path CLASSES = Path.of("target", "classes");

    private static List<Class<?>> productionClasses() throws IOException, ClassNotFoundException {
        var classes = new ArrayList<Class<?>>();
        try (var files = Files.walk(CLASSES)) {
            for (var file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                // the separator is a backslash on Windows
                var name = CLASSES.relativize(file).toString().replace(File.separatorChar, '.').replace(".class", "");
                if (!name.equals("module-info")) {
                    classes.add(Class.forName(name, false, StaticStateTest.class.getClassLoader()));
                }
            }
        }
        assertThat(classes).isNotEmpty();
        return classes;
    }

    private static List<Field> staticFields(List<Class<?>> classes) {
        return classes.stream().flatMap(c -> List.of(c.getDeclaredFields()).stream())
                .filter(f -> Modifier.isStatic(f.getModifiers())).toList();
    }

    @Test
    void noMutableStaticFields() throws Exception {
        var mutable = staticFields(productionClasses()).stream().filter(f -> !Modifier.isFinal(f.getModifiers()))
                .map(f -> f.getDeclaringClass().getName() + "." + f.getName()).toList();
        assertThat(mutable).isEmpty();
    }

    @Test
    @DisplayName("Encoding does not modify any static final array")
    void staticTablesAreNotModified() throws Exception {
        var before = snapshot();
        encodeSomething();
        assertThat(snapshot()).isEqualTo(before);
    }

    private static Map<String, Integer> snapshot() throws Exception {
        var hashes = new LinkedHashMap<String, Integer>();
        for (var field : staticFields(productionClasses())) {
            if (field.getType().isArray()) {
                field.setAccessible(true);
                hashes.put(field.getDeclaringClass().getName() + "." + field.getName(), deepHash(field.get(null)));
            }
        }
        return hashes;
    }

    private static int deepHash(Object array) {
        int hash = 1;
        for (int i = 0; i < Array.getLength(array); i++) {
            var element = Array.get(array, i);
            hash = 31 * hash + (element != null && element.getClass().isArray() ? deepHash(element) : Objects.hashCode(element));
        }
        return hash;
    }

    private static void encodeSomething() throws WebPEncodingException {
        var vp8l = new Vp8lBitWriter();
        vp8l.init(0);
        var vp8 = new Vp8BitWriter();
        vp8.init(0);
        for (int i = 0; i < 10_000; i++) {
            vp8l.putBits(i & 0x1fff, 13);
            vp8.putBit(i & 1, i & 0xff);
            vp8.putSignedBits(i % 7 - 3, 3);
        }
        vp8.finish();
        new RiffWriter(new MemoryWriter()).writeImage(vp8l);
        new RiffWriter(new MemoryWriter()).putWebPHeaders(new LossyHeaders(5, 5, true, vp8.buf(), vp8.size(), 0, 100, 200, 300));
    }
}
