#ifndef R47ZEN_JNI_PROGRAM_LOAD_TEST_H
#define R47ZEN_JNI_PROGRAM_LOAD_TEST_H

// What the instrumented tests' bridge, jni_program_load_test.c, defines and
// includes first: its JNI entries, which the JVM finds by name and
// check_jni_surface.sh holds to ProgramLoadTestBridge's external funs, and the
// call the app's own files make into it, each under R47_TEST_BRIDGE.

#include <jni.h>

// The calculator thread: copy out what an instrumented test watches.
void r47_test_bridge_publish_state(void);

JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_isRuntimeReadyNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_seedXNative(
    JNIEnv *env, jobject thiz, jstring decimal, jboolean longInteger);
JNIEXPORT jstring JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_getXRegisterClipboardTextNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jstring JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_getStackClipboardTextNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_seedSpiralkInputNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_forceRefreshNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_saveBackgroundStateForTestNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jlong JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_captureDisplayHashNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_backgroundSaveKeepsInjectedDisplayBufferForTestNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jlong JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_injectDeterministicDisplayBufferForTestNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_setRedrawFlagForTestNative(
    JNIEnv *env, jobject thiz, jboolean enabled);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_isRedrawFlagSetForTestNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_runExtremeGraphTouchStressNative(
    JNIEnv *env, jobject thiz, jint iterations);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_restoreSanitizesInvalidGraphBoundsNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_resetRuntimeNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_sendSimFunctionNative(
    JNIEnv *env, jobject thiz, jint funcId);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_sendSimKeyNative(
    JNIEnv *env, jobject thiz, jstring keyId, jboolean isFn,
    jboolean isRelease);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_beginSimFunctionNative(
    JNIEnv *env, jobject thiz, jint funcId);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_beginMainActivityKeySequenceNative(
    JNIEnv *env, jobject thiz, jint keyCode);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_setNextLoadProgramFdNative(
    JNIEnv *env, jobject thiz, jint fd);
JNIEXPORT void JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_clearLoadProgramFdOverrideNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jboolean JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_isSimFunctionRunningNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jintArray JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_snapshotStateNative(
    JNIEnv *env, jobject thiz);
JNIEXPORT jint JNICALL
Java_io_github_ppigazzini_r47zen_ProgramLoadTestBridge_getXRegisterTypeNative(
    JNIEnv *env, jobject thiz);

#endif // R47ZEN_JNI_PROGRAM_LOAD_TEST_H
