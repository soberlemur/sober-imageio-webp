imageio-webp
=====
[![License](https://img.shields.io/badge/license-BSD--3--Clause-blue.svg)](https://opensource.org/license/bsd-3-clause)

A pure Java `javax.imageio` `ImageWriter` for WebP, with no JNI, no native code and no runtime dependencies. It is a
faithful port of libwebp's encoder, verified byte for byte against libwebp
[`940c8692`](https://github.com/webmproject/libwebp/commit/940c869211dd8d93ab593df546db75f47dfb86b3). Requires JDK 25.

**Status: ready for a first release, not yet published.** See [docs/PROGRESS.md](docs/PROGRESS.md) and
[CHANGELOG.md](CHANGELOG.md).

```xml
<dependency>
    <groupId>com.soberlemur</groupId>
    <artifactId>sober-imageio-webp</artifactId>
    <version>1.0.0</version>
</dependency>
```

The jar is a module, `com.soberlemur.webp`, and registers its writer with ImageIO on the class path and the module path.

```java
ImageIO.write(image, "webp", new File("image.webp")); // lossy, like cwebp -q 75
```

```java
ImageWriter writer = ImageIO.getImageWritersByFormatName("webp").next();
WebPWriteParam param = (WebPWriteParam) writer.getDefaultWriteParam();
param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
param.setCompressionType(WebPWriteParam.LOSSLESS);
param.setCompressionQuality(0.75f); // like cwebp -lossless -q 75
try (ImageOutputStream out = ImageIO.createImageOutputStream(new File("image.webp"))) {
    writer.setOutput(out);
    writer.write(null, new IIOImage(image, null, null), param);
} finally {
    writer.dispose();
}
```

Every other encoder setting is in `WebPConfig`, set with `param.config(...)`. Its defaults are cwebp's, so the default
mode is lossy at quality 75.

Metadata is written only when it is passed, as cwebp writes it only with `-metadata`. The writer takes a
`WebPMetadata` or the metadata of the JDK's JPEG, PNG and TIFF readers, so converting a file keeps its ICC profile,
EXIF and XMP:

```java
ImageReader reader = ImageIO.getImageReaders(input).next(); // input: an ImageInputStream of a JPEG file
reader.setInput(input);
IIOImage jpeg = reader.readAll(0, null); // pixels and metadata
writer.write(null, jpeg, param);         // like cwebp -metadata all
```

What it writes and what it doesn't
-----
- Input: any `RenderedImage` or `Raster` with RGB or gray samples of up to 16 bits, indexed or not, with or without
  alpha, at most 16383 pixels wide and tall. Samples are not colour managed. The source region and subsampling of the
  param are applied.
- Output: one still image. There is no reader, no animation, and no multithreaded encoding like cwebp's `-mt`.
- Warnings: what the writer ignores, and what cwebp warns about, goes to the `IIOWriteWarningListener`s.
- Errors: an encoding failure is an `IIOException` whose cause is a `WebPEncodingException`; its `error()` is
  libwebp's error code.
- Threads: a writer encodes one image at a time, as ImageIO writers do. Separate writers can encode at the same time:
  the library has no shared mutable state. `WebPConfig` is immutable.

Speed and memory
-----
Single-threaded, against cwebp built from the same libwebp commit without SIMD (docs/PROGRESS.md, phases 7 and 8):

- Lossy encoding takes about 1.45 times cwebp's encode time at the default settings, and about twice at `-q 0 -m 0`.
- Lossless encoding takes 1.1 to 1.2 times cwebp's encode time.
- Memory, for a 9600×6000 JPEG: lossy needs about the same heap as cwebp's peak (512 MB), lossless about 1.4 times
  (1,568 MB against 1,148 MB), decoding included.

Compatibility
-----
- Public API: the packages `com.soberlemur.webp` and `com.soberlemur.webp.imageio`. 1.x releases keep it compatible;
  `WebPConfig` may gain settings, each with a default that keeps the current output. `com.soberlemur.webp.internal` is not
  exported and can change in any release.
- Output: for the same pixels, settings and metadata, the file is byte for byte the one cwebp writes at the pinned
  libwebp commit. A release that moves to another libwebp commit can change the bytes, and its CHANGELOG entry says
  so.

- [docs/DESIGN.md](docs/DESIGN.md): architecture, C to Java conventions, verification, phases
- [docs/ENCODER_MAP.md](docs/ENCODER_MAP.md): the libwebp files and functions being ported
- [docs/LICENSING.md](docs/LICENSING.md): third-party code, licences and notices

Building
-----
`mvn verify` runs the pure-Java tests against the committed golden files and enforces the coverage gate. Outside CI
the build uses a JDK 25 from Maven toolchains (`~/.m2/toolchains.xml`); with `CI=true` it uses the JDK Maven runs on.

`mvn verify -Plibwebp-live -Dlibwebp.dir=/path/to/libwebp -Dlibpng.dir=/path/to/libpng` builds the pinned libwebp
reference (with `tools/reference/build.sh`), and a cwebp with libpng 1.6.43 for the PNG metadata tests, and also
compares against them live. The reference build lives in `~/.cache/imageio-webp/reference`. It needs gcc, git, python3,
zlib's headers, and network access for a pinned cmake if cmake isn't installed. Without `-Dlibwebp.dir` or
`-Dlibpng.dir`, the library is cloned. Live tests take seeds from `-Dwebp.live.seed` and a case count from
`-Dwebp.live.count`.

`LIBWEBP_DIR=/path/to/libwebp tools/golden/regenerate.sh` regenerates the golden files.

`mvn verify -Pbenchmark` runs the JMH benchmarks in `src/benchmark` on Linux Mint wallpapers (`-Dwebp.corpus.dir`);
the C side needs the reference build of the live profile. `-Dbenchmark.args` takes JMH's options, for example
`-Dbenchmark.args='EncodeBenchmark.java -p photo=jbaer_wave.jpg'`.

Third-party code
-----
Parts of this library are a translation of [libwebp](https://github.com/webmproject/libwebp), Copyright (c) 2010,
Google Inc., used under its BSD-style license. libwebp's `COPYING`, `PATENTS` and `AUTHORS` files are in
[licenses/libwebp](licenses/libwebp) and inside the jar under `META-INF/licenses/libwebp`. This project is not
affiliated with or endorsed by Google. libwebp's `PATENTS` file is Google's grant for Google's implementation; this
project makes no statement about patents ([docs/LICENSING.md](docs/LICENSING.md) §5).

The checks that decide which PNG `iCCP` and `eXIf` chunks are kept are adapted from
[libpng](https://github.com/pnggroup/libpng) 1.6.43, Copyright (c) 1995-2024 The PNG Reference Library Authors, used
under the PNG Reference Library License. Its license is in [licenses/libpng](licenses/libpng) and inside the jar under
`META-INF/licenses/libpng`.
