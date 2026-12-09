/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// Subcommands of the verification harness (docs/DESIGN.md §8.2). Each returns a process exit code.

#ifndef IMAGEIO_WEBP_HARNESS_HARNESS_H_
#define IMAGEIO_WEBP_HARNESS_HARNESS_H_

int HarnessEncode(int argc, const char* argv[]);
int HarnessVp8lBits(int argc, const char* argv[]);
int HarnessVp8Bits(int argc, const char* argv[]);
int HarnessLogBlocks(int argc, const char* argv[]);
int HarnessLogValues(int argc, const char* argv[]);
int HarnessTables(int argc, const char* argv[]);
int HarnessEncDsp(int argc, const char* argv[]);
int HarnessYuv(int argc, const char* argv[]);

#endif  // IMAGEIO_WEBP_HARNESS_HARNESS_H_
