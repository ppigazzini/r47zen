// Host contract for the glue's stand-in for a system header bionic lacks at the
// app's minSdk: execinfo.h, held to what glibc gives. A stand-in that differs
// from the header upstream was written for gives wrong answers or crashes, and no
// build can see it. Built by run_native_stand_ins_contract.sh with
// android_mocks.h forced into the unit, as the app build forces it.
#include <execinfo.h> // the glue's stand-in, first on the include path
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>

static int failures = 0;

#define CHECK(condition, ...)                                                  \
  do {                                                                         \
    if (!(condition)) {                                                        \
      fprintf(stderr, "FAIL: " __VA_ARGS__);                                   \
      fputc('\n', stderr);                                                     \
      failures++;                                                              \
    }                                                                          \
  } while (0)

int main(void) {
  // upstream's freeList.c prints strs[1] and frees the array, whatever the frame
  // count
  void *frames[4];
  char **names = backtrace_symbols(frames, backtrace(frames, 4));
  CHECK(names != NULL, "backtrace_symbols gave no array");
  if (names != NULL) {
    // The read is the check: AddressSanitizer stops on an array of fewer than two.
    const char *volatile second = names[1];
    (void)second;
    free(names);
  }

  if (failures != 0) {
    return 1;
  }
  printf("stand-ins: every case agrees with glibc\n");
  return 0;
}
