#ifndef OFFGRID_ANDROID_COMPAT_H
#define OFFGRID_ANDROID_COMPAT_H

#if defined(__ANDROID__) && defined(__ANDROID_API__)
#include <errno.h>
#include <fcntl.h>
#include <stddef.h>
#include <sys/mman.h>
#include <sys/types.h>

/* Android API < 23 (before Marshmallow): map posix_madvise to madvise */
#if __ANDROID_API__ < 23
#ifndef POSIX_MADV_NORMAL
#define POSIX_MADV_NORMAL     MADV_NORMAL
#endif
#ifndef POSIX_MADV_RANDOM
#define POSIX_MADV_RANDOM     MADV_RANDOM
#endif
#ifndef POSIX_MADV_SEQUENTIAL
#define POSIX_MADV_SEQUENTIAL MADV_SEQUENTIAL
#endif
#ifndef POSIX_MADV_WILLNEED
#define POSIX_MADV_WILLNEED   MADV_WILLNEED
#endif
#ifndef POSIX_MADV_DONTNEED
#define POSIX_MADV_DONTNEED   MADV_DONTNEED
#endif
static inline int offgrid_posix_madvise(void * addr, size_t len, int advice) {
    return madvise(addr, len, advice);
}
#define posix_madvise offgrid_posix_madvise
#endif /* __ANDROID_API__ < 23 */

/* Android API < 21 (Android 4.x): posix_fadvise is a no-op hint */
#if __ANDROID_API__ < 21
#ifndef POSIX_FADV_NORMAL
#define POSIX_FADV_NORMAL     0
#endif
#ifndef POSIX_FADV_RANDOM
#define POSIX_FADV_RANDOM     1
#endif
#ifndef POSIX_FADV_SEQUENTIAL
#define POSIX_FADV_SEQUENTIAL 2
#endif
#ifndef POSIX_FADV_WILLNEED
#define POSIX_FADV_WILLNEED   3
#endif
#ifndef POSIX_FADV_DONTNEED
#define POSIX_FADV_DONTNEED   4
#endif
static inline int offgrid_posix_fadvise(int fd, off_t offset, off_t len, int advice) {
    (void) fd;
    (void) offset;
    (void) len;
    (void) advice;
    return 0;
}
#define posix_fadvise offgrid_posix_fadvise
#endif /* __ANDROID_API__ < 21 */

/* Android API < 17 (Android 4.0–4.1): map posix_memalign to memalign */
#if __ANDROID_API__ < 17
#include <malloc.h>
static inline int offgrid_posix_memalign(void ** memptr, size_t alignment, size_t size) {
    if (!memptr || alignment < sizeof(void *) || (alignment & (alignment - 1)) != 0) {
        return EINVAL;
    }
    void * ptr = memalign(alignment, size);
    if (!ptr) {
        return ENOMEM;
    }
    *memptr = ptr;
    return 0;
}
#define posix_memalign offgrid_posix_memalign
#endif /* __ANDROID_API__ < 17 */

#endif /* __ANDROID__ */
#endif /* OFFGRID_ANDROID_COMPAT_H */
