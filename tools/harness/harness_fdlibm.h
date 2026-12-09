/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// The fdlibm reference mode (docs/DESIGN.md §3.6), enabled by WEBP_HARNESS_LOG=fdlibm.

#ifndef IMAGEIO_WEBP_HARNESS_HARNESS_FDLIBM_H_
#define IMAGEIO_WEBP_HARNESS_HARNESS_FDLIBM_H_

// fdlibm's __ieee754_log (e_log.c), the algorithm of Java's StrictMath.log.
double HarnessFdlibmLog(double x);

// Replaces VP8LFastSLog2Slow and VP8LFastLog2Slow with versions calling HarnessFdlibmLog.
void HarnessUseFdlibmLog(void);

#endif  // IMAGEIO_WEBP_HARNESS_HARNESS_FDLIBM_H_
