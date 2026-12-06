#ifndef R47ZEN_JNI_STORAGE_H
#define R47ZEN_JNI_STORAGE_H

// What jni_storage.c defines: the calculator thread's file request to Android,
// the name the user picked, and the test override of both. jni_storage.c
// includes it first.

// The calculator thread: ask Android for a file and wait; a file descriptor, or
// a negative value when the user canceled.
int requestAndroidFile(int isSave, const char *defaultName, int fileType);
// The calculator thread: the display name of the file the user last picked.
const char *r47_picked_file_name(void);
void r47_set_file_request_override(int fd, int isSave, int fileType);
void r47_clear_file_request_override(void);

#endif // R47ZEN_JNI_STORAGE_H
