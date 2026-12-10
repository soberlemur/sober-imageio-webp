# Licensing

This page lists the third-party code in the project, its licences and the notices we ship for each. It is not legal
advice.

## 1. Our licence

The project is licensed under BSD-3-Clause, copyright Sober Lemur S.r.l. (`LICENSE` at the root of the repository, and
`META-INF/LICENSE` in the jar).

## 2. libwebp

The encoder is a port of libwebp's encoder: lossy VP8, lossless VP8L, the ALPH alpha chunk, the RIFF/VP8X container
and libsharpyuv. The reference is libwebp from <https://github.com/webmproject/libwebp>, commit
`c0eab7b9f5780f12027f2a1770b3136f862623cb` (encoder version 1.6.0).

libwebp is licensed under the BSD-3-Clause licence in its `COPYING` file. Its `PATENTS` file holds Google's patent
grant, and its `AUTHORS` file lists its authors. The three files are copied unchanged from the pinned commit into:

- `licenses/libwebp/` in the source tree;
- `META-INF/licenses/libwebp/` in the jar.

Every file that ports libwebp code, or contains code adapted from it, starts with a combined header:

```java
/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
```

- Google's copyright line has the year of each libwebp source file, and Google's sentences are kept word for word.
- The last paragraph names the libwebp files the code comes from, says where libwebp's files are in this repository,
  and states the licence of Sober Lemur's part.
- Each ported method names its libwebp function in a `@libwebp <file> <function>` tag.

The project is described as a "port of libwebp". It is not made, endorsed or supported by Google.

## 3. libpng

`com.soberlemur.webp.imageio.LibpngChunks` adapts libpng 1.6.43's checks of the PNG `iCCP` and `eXIf` chunks (`png.c` and
`pngrutil.c`), so that the ImageIO writer keeps a PNG's ICC profile and EXIF exactly when cwebp, which reads PNG files
through libpng, keeps them.

- libpng's `LICENSE` file holds the PNG Reference Library License version 2 (SPDX `libpng-2.0`), which covers libpng
  1.6.36 and later, and version 1 (SPDX `Libpng`), which covers earlier releases. The file is copied unchanged from tag
  `v1.6.43` into `licenses/libpng/` and `META-INF/licenses/libpng/`.
- The adapted file starts with libpng's copyright lines and per-file sentences word for word, then says that it
  contains code adapted from libpng 1.6.43, which marks it as altered source. Each adapted method has a
  `@libpng <file> <function>` tag.

## 4. Test and build material

None of this ships in the jar.

- `tools/` builds the libwebp reference and the C harness that the live tests compare against. The harness is our own
  code, except `harness_encode.c` (option handling adapted from libwebp's `examples/cwebp.c`) and `harness_fdlibm.c`
  (two expressions from libwebp's `src/dsp/lossless_enc.c`, and fdlibm's `e_log.c` with Sun Microsystems' notice),
  which carry the matching headers. The patch in `tools/reference/patches/` holds context lines from libwebp.
- The tests `CwebpArgs.java` and `DistanceCodingTest.java` contain code adapted from libwebp and carry the combined
  header.
- The golden `.webp` files are libwebp's output for inputs the tests generate.
- TwelveMonkeys `imageio-webp` (BSD-3-Clause) is a test dependency, used to decode our output.

## 5. Patents

libwebp's `PATENTS` file is Google's patent grant for Google's implementation of the WebM codecs. It ships with the
project, unchanged, because libwebp's file headers refer to it. The project makes no statement about whether that
grant, or any other patent licence, covers this port or its users. If you need certainty about patents, ask your own
lawyer.
