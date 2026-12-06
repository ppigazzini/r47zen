#ifndef R47ZEN_THREAD_SAFETY_H
#define R47ZEN_THREAD_SAFETY_H

// Clang's thread-safety analysis checks, at compile time, that a variable
// marked R47_GUARDED_BY(m) is read and written only while m is held, and that a
// function marked R47_REQUIRES(m) is called only while it is. The glue compiles
// with -Werror=thread-safety, so a missed lock fails the app build. The macros
// expand to nothing on another compiler, so the gcc host builds are unchanged.
// The analysis sees only what is annotated: not the core, a function pointer,
// or code an #if compiles out.

#include <pthread.h>
#include <stdbool.h>

#if defined(__clang__)
#define R47_THREAD_ATTRIBUTE(x) __attribute__((x))
#else
#define R47_THREAD_ATTRIBUTE(x)
#endif

#define R47_CAPABILITY(x) R47_THREAD_ATTRIBUTE(capability(x))
#define R47_GUARDED_BY(x) R47_THREAD_ATTRIBUTE(guarded_by(x))
#define R47_PT_GUARDED_BY(x) R47_THREAD_ATTRIBUTE(pt_guarded_by(x))
#define R47_ACQUIRE(...) R47_THREAD_ATTRIBUTE(acquire_capability(__VA_ARGS__))
#define R47_RELEASE(...) R47_THREAD_ATTRIBUTE(release_capability(__VA_ARGS__))
#define R47_TRY_ACQUIRE(...)                                                   \
  R47_THREAD_ATTRIBUTE(try_acquire_capability(__VA_ARGS__))
#define R47_REQUIRES(...) R47_THREAD_ATTRIBUTE(requires_capability(__VA_ARGS__))
#define R47_EXCLUDES(...) R47_THREAD_ATTRIBUTE(locks_excluded(__VA_ARGS__))
#define R47_NO_THREAD_SAFETY_ANALYSIS                                          \
  R47_THREAD_ATTRIBUTE(no_thread_safety_analysis)

// A pthread mutex the analysis can name. Wait on a condition with its .m.
typedef struct R47_CAPABILITY("mutex") {
  pthread_mutex_t m;
} r47_mutex_t;

#define R47_MUTEX_INITIALIZER {PTHREAD_MUTEX_INITIALIZER}

static inline void r47_lock(r47_mutex_t *mutex)
    R47_ACQUIRE(*mutex) R47_NO_THREAD_SAFETY_ANALYSIS;
static inline void r47_lock(r47_mutex_t *mutex) {
  (void)pthread_mutex_lock(&mutex->m);
}

static inline void r47_unlock(r47_mutex_t *mutex)
    R47_RELEASE(*mutex) R47_NO_THREAD_SAFETY_ANALYSIS;
static inline void r47_unlock(r47_mutex_t *mutex) {
  (void)pthread_mutex_unlock(&mutex->m);
}

// True when it took the mutex.
static inline bool r47_trylock(r47_mutex_t *mutex)
    R47_TRY_ACQUIRE(true, *mutex) R47_NO_THREAD_SAFETY_ANALYSIS;
static inline bool r47_trylock(r47_mutex_t *mutex) {
  return pthread_mutex_trylock(&mutex->m) == 0;
}

#endif // R47ZEN_THREAD_SAFETY_H
