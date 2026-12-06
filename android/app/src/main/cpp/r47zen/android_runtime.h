#ifndef R47ZEN_ANDROID_RUNTIME_H
#define R47ZEN_ANDROID_RUNTIME_H

// What android_runtime.c defines: the file handoff between the calculator
// thread, which waits, and the thread that answers, and the exit the link
// wraps. android_runtime.c includes it first.

#include <pthread.h>
#include <stdbool.h>

extern pthread_mutex_t fileMutex;
extern pthread_cond_t fileCond;
extern int fileDescriptor;
extern bool fileReady;
extern bool fileCanceled;
extern _Atomic bool isCoreBlockingForIo;

// The link wraps exit() with this one (-Wl,--wrap=exit).
_Noreturn void __wrap_exit(int status);

#endif // R47ZEN_ANDROID_RUNTIME_H
