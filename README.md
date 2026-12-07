imageio-webp
=====
[![License](https://img.shields.io/badge/license-BSD--3--Clause-blue.svg)](https://opensource.org/license/bsd-3-clause)

A pure Java `javax.imageio` `ImageWriter` for WebP, with no JNI, no native code and no runtime dependencies. It is a
faithful port of libwebp's encoder, verified byte for byte against libwebp
[`940c8692`](https://github.com/webmproject/libwebp/commit/940c869211dd8d93ab593df546db75f47dfb86b3). Requires JDK 25.

**Status: phase 3 of 5 done.** Lossless encoding works through ImageIO; lossy encoding (phase 4) and metadata
(phase 5) don't yet. See [docs/PROGRESS.md](docs/PROGRESS.md).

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
mode is lossy and `ImageIO.write(image, "webp", file)` doesn't work until phase 4.

- [docs/DESIGN.md](docs/DESIGN.md): architecture, C to Java conventions, verification, phases
- [docs/ENCODER_MAP.md](docs/ENCODER_MAP.md): the libwebp files and functions being ported

Building
-----
`mvn verify` runs the pure-Java tests against the committed golden files and enforces the coverage gate.

`mvn verify -Plibwebp-live -Dlibwebp.dir=/path/to/libwebp` builds the pinned libwebp reference (with
`tools/reference/build.sh`) and also compares against it live. The reference build lives in
`~/.cache/imageio-webp/reference`. It needs gcc, git, python3 and network access for a pinned cmake if cmake isn't
installed. Without `-Dlibwebp.dir`, libwebp is cloned. Live tests take seeds from `-Dwebp.live.seed` and a case count
from `-Dwebp.live.count`.

`LIBWEBP_DIR=/path/to/libwebp tools/golden/regenerate.sh` regenerates the golden files.

Third-party code
-----
Parts of this library are a translation of [libwebp](https://github.com/webmproject/libwebp), Copyright (c) 2010,
Google Inc., used under its BSD-style license. libwebp's `COPYING`, `PATENTS` and `AUTHORS` files are in
[licenses/libwebp](licenses/libwebp) and inside the jar under `META-INF/licenses/libwebp`. This project is not
affiliated with or endorsed by Google.
