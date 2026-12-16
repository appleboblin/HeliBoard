// SPDX-License-Identifier: GPL-3.0-only
//
// llama.cpp v0.7.0 calls posix_madvise() without an API guard, but bionic
// only declares it from Android 6.0 (API 23).  HeliBoard supports API 21, so
// map it onto madvise() (available since API 1; same advice values and only
// its truthiness is used) when built for an older API level.
#pragma once

#if defined(__ANDROID__)
#include <android/api-level.h>
#if __ANDROID_API__ < 23
#include <errno.h>
#include <sys/mman.h>

#define POSIX_MADV_NORMAL MADV_NORMAL
#define POSIX_MADV_RANDOM MADV_RANDOM
#define POSIX_MADV_SEQUENTIAL MADV_SEQUENTIAL
#define POSIX_MADV_WILLNEED MADV_WILLNEED
#define POSIX_MADV_DONTNEED MADV_DONTNEED

static inline int posix_madvise(void* address, size_t length, int advice) {
    return madvise(address, length, advice) == 0 ? 0 : errno;
}
#endif
#endif
