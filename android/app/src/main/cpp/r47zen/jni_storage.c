#include "jni_storage.h"
#include "jni_bridge.h"
#include "host_services.h"
#include "r47_thread_safety.h"

#include <pthread.h>
#include <stdatomic.h>
#include <string.h>
#include <unistd.h>

// The file handoff. The calculator thread asks for a file and waits; the thread
// that answers records the outcome and wakes it. Each change is made under
// fileMutex, and hal/keys.c reads the state with no lock through
// r47_file_request_pending.
typedef enum {
  FILE_REQUEST_IDLE,
  // The calculator thread waits on fileCond for the answer.
  FILE_REQUEST_WAITING,
  // The answer: fileDescriptor holds the picked document, or the user canceled.
  FILE_REQUEST_PICKED,
  FILE_REQUEST_CANCELED,
} fileRequest_t;

static r47_mutex_t fileMutex = R47_MUTEX_INITIALIZER;
static pthread_cond_t fileCond = PTHREAD_COND_INITIALIZER;
static _Atomic fileRequest_t fileRequest = FILE_REQUEST_IDLE;
static int fileDescriptor R47_GUARDED_BY(fileMutex) = -1;

static fileRequest_t fileRequestState(void) {
  return atomic_load_explicit(&fileRequest, memory_order_relaxed);
}

R47_REQUIRES(fileMutex) static void setFileRequest(fileRequest_t state) {
  atomic_store_explicit(&fileRequest, state, memory_order_relaxed);
}

bool r47_file_request_pending(void) {
  return fileRequestState() != FILE_REQUEST_IDLE;
}

#if defined(HOST_TOOL_BUILD) || defined(R47_TEST_BRIDGE)
// The descriptor the next file request of one kind gets in place of the
// picker. A test sets it; requestAndroidFile takes it on the calculator thread.
typedef struct {
  int fd;
  int isSave;
  int fileType;
} fileOverride_t;

static r47_mutex_t fileOverrideMutex = R47_MUTEX_INITIALIZER;
static fileOverride_t fileOverride R47_GUARDED_BY(fileOverrideMutex) = {-1, -1,
                                                                        -1};

static int takeFileOverride(int isSave, int fileType) {
  r47_lock(&fileOverrideMutex);
  int fd = -1;
  if (fileOverride.fd >= 0 && fileOverride.isSave == isSave &&
      fileOverride.fileType == fileType) {
    fd = fileOverride.fd;
    fileOverride = (fileOverride_t){-1, -1, -1};
  }
  r47_unlock(&fileOverrideMutex);
  return fd;
}

// A descriptor set before and never taken is closed.
void r47_set_file_request_override(int fd, int isSave, int fileType) {
  r47_lock(&fileOverrideMutex);
  if (fileOverride.fd >= 0) {
    close(fileOverride.fd);
  }
  fileOverride = (fileOverride_t){fd, isSave, fileType};
  r47_unlock(&fileOverrideMutex);
}

void r47_clear_file_request_override(void) {
  r47_set_file_request_override(-1, -1, -1);
}
#endif // HOST_TOOL_BUILD || R47_TEST_BRIDGE

#if defined(HOST_TOOL_BUILD)
void r47_file_request_begin_waiting(void) {
  r47_lock(&fileMutex);
  fileDescriptor = -1;
  setFileRequest(FILE_REQUEST_WAITING);
  r47_unlock(&fileMutex);
}

int r47_file_request_finish(void) {
  r47_lock(&fileMutex);
  const int fd =
      fileRequestState() == FILE_REQUEST_PICKED ? fileDescriptor : -1;
  fileDescriptor = -1;
  setFileRequest(FILE_REQUEST_IDLE);
  r47_unlock(&fileMutex);
  return fd;
}
#endif // HOST_TOOL_BUILD

// The name of the document the picker gave, which hal/io.c records for a read as
// GTK records a file's name. The answer writes it under fileMutex, and only while
// the calculator thread waits, so that thread reads it unlocked once it resumes.
static char pickedFileName[256];

const char *r47_picked_file_name(void) {
  R47_CALCULATOR_THREAD_ONLY();
  return pickedFileName;
}

// Ask the host for a file and park the calculator thread until it answers. The
// process can die behind a picker, and no save can run while this thread waits, so
// the state goes to disk first.
int requestAndroidFile(int isSave, const char *defaultName, int fileType) {
  R47_CALCULATOR_THREAD_ONLY();
  LOGI("requestAndroidFile(isSave=%d, fileType=%d)", isSave, fileType);

  pickedFileName[0] = '\0';
#if defined(HOST_TOOL_BUILD) || defined(R47_TEST_BRIDGE)
  const int overrideFd = takeFileOverride(isSave, fileType);
  if (overrideFd >= 0) {
    LOGI("requestAndroidFile: using test override fd=%d", overrideFd);
    return overrideFd;
  }
#endif // HOST_TOOL_BUILD || R47_TEST_BRIDGE

  r47_save_before_picker();

  r47_lock(&fileMutex);
  fileDescriptor = -1;
  setFileRequest(FILE_REQUEST_WAITING);
  r47_unlock(&fileMutex);

  if (!r47_upcall_request_file(isSave != 0, defaultName, fileType)) {
    r47_lock(&fileMutex);
    setFileRequest(FILE_REQUEST_IDLE);
    r47_unlock(&fileMutex);
    return -1;
  }

  r47_lock(&fileMutex);
  LOGI("requestAndroidFile: Waiting for file result...");
  while (fileRequestState() == FILE_REQUEST_WAITING) {
    pthread_cond_wait(&fileCond, &fileMutex.m);
  }
  const int fd = fileDescriptor;
  LOGI("requestAndroidFile: Resumed, fd=%d, canceled=%d", fd,
       fileRequestState() == FILE_REQUEST_CANCELED);
  setFileRequest(FILE_REQUEST_IDLE);
  r47_unlock(&fileMutex);

  return fd;
}

// hal/io.c records at most a name's last 19 bytes, so a longer name keeps its end.
static void keepNameEnd(const char *name) {
  const size_t length = strlen(name);
  const size_t kept =
      length < sizeof(pickedFileName) ? length : sizeof(pickedFileName) - 1;
  memcpy(pickedFileName, name + length - kept, kept);
  pickedFileName[kept] = '\0';
}

// Report whether the calculator thread took the descriptor. A process killed behind the
// picker comes back with the answer and no request, and the next request would drop
// a descriptor left here without closing it. A save's worker reads until that
// descriptor closes, so it would wait for the life of the process.
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_CalculatorEngine_onFileSelectedNative(
    JNIEnv *env, jclass clazz, jint fd, jstring name) {
  (void)clazz;
  LOGI("onFileSelectedNative(fd=%d)", fd);
  const char *chars =
      name != NULL ? (*env)->GetStringUTFChars(env, name, NULL) : NULL;
  r47_lock(&fileMutex);
  const bool waiting = fileRequestState() == FILE_REQUEST_WAITING;
  if (waiting) {
    fileDescriptor = fd;
    keepNameEnd(chars != NULL ? chars : "");
    setFileRequest(FILE_REQUEST_PICKED);
    pthread_cond_signal(&fileCond);
  }
  r47_unlock(&fileMutex);
  if (chars != NULL) {
    (*env)->ReleaseStringUTFChars(env, name, chars);
  }
  return waiting ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_CalculatorEngine_onFileCanceledNative(
    JNIEnv *env, jclass clazz) {
  (void)env;
  (void)clazz;
  LOGI("onFileCanceledNative()");
  r47_lock(&fileMutex);
  if (fileRequestState() == FILE_REQUEST_WAITING) {
    setFileRequest(FILE_REQUEST_CANCELED);
    pthread_cond_signal(&fileCond);
  }
  r47_unlock(&fileMutex);
}
