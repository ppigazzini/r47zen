#ifndef R47ZEN_HAL_R47_IO_H
#define R47ZEN_HAL_R47_IO_H

// What hal/io.c defines for the rest of the glue, beyond the HAL functions
// upstream's headers declare. hal/io.c includes it first, so a definition that
// drifts from its declaration fails to compile.

#include <stdbool.h>

void set_android_base_path(const char *path);
void r47_restore_guard_begin(void);
void r47_restore_guard_end(void);
// The calculator thread: the core has a file open through the HAL, which holds one.
bool r47_io_file_open(void);
// The calculator thread: whether a write failed since the last call, which clears it.
bool r47_io_take_write_failure(void);
void r47_arm_snap(void);
void r47_offer_snap(void);
// The link wraps upstream's remove() with this one (-Wl,--wrap=remove).
int __wrap_remove(const char *path);

#endif // R47ZEN_HAL_R47_IO_H
