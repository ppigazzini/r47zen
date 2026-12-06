#ifndef R47ZEN_JNI_UPCALLS_H
#define R47ZEN_JNI_UPCALLS_H

// What jni_upcalls.c defines. jni_upcalls.c includes it first.

#include <jni.h>
#include <stdbool.h>

// Calls into CalculatorEngine, from the calculator thread. Each does nothing when
// no JVM is bound, as in a host harness.
bool r47_upcalls_bind(JNIEnv *env, jclass engineClass);
bool r47_upcall_request_file(bool isSave, const char *defaultName,
                             int fileType);
int r47_upcall_open_named_file(const char *name, int fileType);
void r47_upcall_play_tone(int milliHz, int durationMs);
void r47_upcall_tones_clear(void);
void r47_tones_at_rest(void);
void r47_upcall_file_write_failed(void);
void r47_upcall_quit(void);
void r47_upcall_clipboard_text(int what, const char *text);
void r47_upcall_display_text(bool isError, const char *text);
void r47_upcall_set_clipboard(const char *text);
void r47_upcall_paste_result(bool pasted);
void r47_upcall_warning(const char *text);
void r47_report_file_write_failure(void);

#endif // R47ZEN_JNI_UPCALLS_H
