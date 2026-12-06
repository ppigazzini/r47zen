#ifndef R47ZEN_ANDROID_RUNTIME_H
#define R47ZEN_ANDROID_RUNTIME_H

// What android_runtime.c defines that no upstream header declares: the exit
// the link wraps. android_runtime.c includes it first.

// The link wraps exit() with this one (-Wl,--wrap=exit).
_Noreturn void __wrap_exit(int status);

#endif // R47ZEN_ANDROID_RUNTIME_H
