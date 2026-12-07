#include <stddef.h>

/*
 * Minimal no-op stub for libflite_cmu_us_kal16.so paired with libflite.so.
 */
static int dummy_voice = 1;

__attribute__((visibility("default")))
void *register_cmu_us_kal16(const char *voxdir) {
    (void)voxdir;
    return &dummy_voice;
}
