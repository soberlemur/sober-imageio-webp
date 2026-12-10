imageio-webp
=====
[![License](https://img.shields.io/badge/license-BSD--3--Clause-blue.svg)](https://opensource.org/license/bsd-3-clause)

A WebP writer for `javax.imageio`, in pure Java: no JNI, no native code, no dependencies. It is a port of libwebp's
encoder, and writes the same bytes as cwebp built from libwebp
[`c0eab7b9`](https://github.com/webmproject/libwebp/commit/c0eab7b9f5780f12027f2a1770b3136f862623cb). Requires Java 25.

**It only writes WebP files, it doesn't read them.** To read WebP with ImageIO, add a reader plugin such as
[TwelveMonkeys](https://github.com/haraldk/TwelveMonkeys) `com.twelvemonkeys.imageio:imageio-webp`, which works
alongside this writer.

```xml
<dependency>
    <groupId>com.soberlemur</groupId>
    <artifactId>sober-imageio-webp</artifactId>
    <version>1.0.0</version>
</dependency>
```

The jar is the module `com.soberlemur.webp`. ImageIO finds the writer on the class path and on the module path.

Usage
-----
Write an image with cwebp's defaults (lossy, quality 75):

```java
ImageIO.write(image, "webp", new File("image.webp"));
```

To choose the settings, write through a `WebPWriteParam`:

```java
ImageWriter writer = ImageIO.getImageWritersByFormatName("webp").next();
WebPWriteParam param = (WebPWriteParam) writer.getDefaultWriteParam();
param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
param.setCompressionType(WebPWriteParam.LOSSLESS);   // or WebPWriteParam.LOSSY
param.setCompressionQuality(0.9f);                   // cwebp -lossless -q 90
try (ImageOutputStream out = ImageIO.createImageOutputStream(new File("image.webp"))) {
    writer.setOutput(out);
    writer.write(null, new IIOImage(image, null, null), param);
} finally {
    writer.dispose();
}
```

Every other cwebp option is in `WebPConfig`. Leave the param in its default mode, and the config is used as it is:

```java
param.config(WebPConfig.preset(WebPPreset.PHOTO, 80f)    // cwebp -preset photo -q 80
        .toBuilder()
        .method(6)                                       // -m 6
        .useSharpYuv(true)                               // -sharp_yuv
        .build());

param.config(WebPConfig.defaults().withLosslessPreset(9)); // cwebp -lossless -z 9
```

Metadata is written only when you pass it, as cwebp writes it only with `-metadata`. The writer takes the metadata of
the JDK's JPEG, PNG and TIFF readers, so a conversion keeps the ICC profile, EXIF and XMP (here and below, `writer`
has its output set as above):

```java
try (ImageInputStream in = ImageIO.createImageInputStream(new File("photo.jpg"))) {
    ImageReader reader = ImageIO.getImageReaders(in).next();
    reader.setInput(in);
    IIOImage jpeg = reader.readAll(0, null);             // pixels and metadata
    writer.write(null, jpeg, param);                     // cwebp -metadata all
}
```

or a `WebPMetadata` with the payloads you choose:

```java
WebPMetadata metadata = new WebPMetadata();
metadata.icc(iccProfile.getData());
metadata.xmp(xmpPacket);
writer.write(null, new IIOImage(image, null, metadata), param);
```

What cwebp would warn about, and what the writer ignores, goes to the warning listeners. A failed encoding is an
`IIOException` caused by a `WebPEncodingException`:

```java
writer.addIIOWriteWarningListener((source, imageIndex, warning) -> log.warn(warning));
try {
    writer.write(null, new IIOImage(image, null, null), param);
} catch (IIOException e) {
    if (e.getCause() instanceof WebPEncodingException failure) {
        WebPEncodingError error = failure.error();       // libwebp's error code
    }
}
```

What to expect
-----
- Input: any `RenderedImage` or `Raster` with RGB or gray samples of up to 16 bits, indexed or not, with or without
  alpha, up to 16383×16383 pixels. The source region and subsampling of the param apply.
- Each file holds one image: animated WebP isn't supported.
- A writer encodes one image at a time; separate writers can work in parallel.
- Speed, single-threaded: lossy takes about 1.45 times cwebp's time, lossless 1.1 to 1.2 times
  ([docs/PROGRESS.md](docs/PROGRESS.md)).
- Compatibility: 1.x releases keep the API of `com.soberlemur.webp` and `com.soberlemur.webp.imageio`.
  `com.soberlemur.webp.internal` isn't exported.
- Following libwebp: master follows libwebp's main branch every week. Releases are pinned to the libwebp commit that
  Chrome stable ships, since libwebp itself rarely releases. A release can change the output bytes, and its CHANGELOG
  entry says so.

Building
-----
`mvn verify` runs the tests against the committed golden files. Outside CI it takes JDK 25 from Maven toolchains;
with `CI=true` it uses the JDK Maven runs on.

`mvn verify -Plibwebp-live` also builds the pinned libwebp (and a cwebp with libpng for the PNG metadata tests) and
compares the encoder with it live. It needs gcc, git, python3 and zlib's headers; `-Dlibwebp.dir` and `-Dlibpng.dir`
point to local checkouts instead of cloning. `mvn verify -Pbenchmark` runs the JMH benchmarks.
[docs/DESIGN.md](docs/DESIGN.md) §8 has the details, [docs/ENCODER_MAP.md](docs/ENCODER_MAP.md) maps the ported
libwebp functions, and [docs/LICENSING.md](docs/LICENSING.md) lists the third-party code.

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
