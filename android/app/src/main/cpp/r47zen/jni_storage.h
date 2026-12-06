#ifndef R47ZEN_JNI_STORAGE_H
#define R47ZEN_JNI_STORAGE_H

// What jni_storage.c defines: the calculator thread's file request to Android,
// the name the user picked, and the seams a test drives them through.
// jni_storage.c includes it first.

#include <stdbool.h>

// The calculator thread: ask Android for a file and wait; a file descriptor, or
// a negative value when the user canceled.
int requestAndroidFile(int isSave, const char *defaultName, int fileType);
// The calculator thread: the display name of the file the user last picked.
const char *r47_picked_file_name(void);
// Any thread: a file request is open, from the ask until the calculator
// thread resumes with its answer.
bool r47_file_request_pending(void);

#if defined(HOST_TOOL_BUILD) || defined(R47_TEST_BRIDGE)
// Any thread: the next request of this kind gets fd in place of the picker, and
// the clear drops it; a descriptor set and never taken is closed.
void r47_set_file_request_override(int fd, int isSave, int fileType);
void r47_clear_file_request_override(void);
#endif // HOST_TOOL_BUILD || R47_TEST_BRIDGE

#if defined(HOST_TOOL_BUILD)
// A host tool stands in for the calculator thread's wait: open a request with
// no picker behind it, then finish it, which returns the descriptor its answer
// left, or -1 when no answer came.
void r47_file_request_begin_waiting(void);
int r47_file_request_finish(void);
#endif // HOST_TOOL_BUILD

#endif // R47ZEN_JNI_STORAGE_H
