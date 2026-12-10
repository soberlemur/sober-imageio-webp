# Changelog

## 1.0.0 (unreleased)

First release: a pure Java `javax.imageio` writer for WebP, ported from libwebp at commit
`c0eab7b9f5780f12027f2a1770b3136f862623cb` (encoder version 1.6.0) and verified byte for byte against it. Later
releases are pinned to the libwebp commit in Chrome stable.

- Lossy and lossless encoding with every cwebp encoding option, alpha included.
- ICC profile, EXIF and XMP from a `WebPMetadata` or from the JDK's JPEG, PNG and TIFF readers, written as cwebp writes
  them with `-metadata all`.
- Warnings to the `IIOWriteWarningListener`s, with cwebp's wording where it has one.
