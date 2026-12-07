// Requests the host makes of the calculator that are not keys: a paste, a graph
// gesture or reset, a copy, a description of the display, the keypad label mode,
// and a save.
//
// They live apart from the key buffer because a long operation wipes that buffer
// (exitKeyWaiting drops every key but EXIT and R/S). Any thread queues one, and
// the calculator thread runs it from sys_sleep at rest, so none of them is lost to
// a computation, and none runs inside one but a save, which also runs in a
// program's pause and, once the host has stopped, at a poll (hal/keys.c). A paste,
// a copy, and a description answer through an up-call.
#ifndef HOST_SERVICES_H
#define HOST_SERVICES_H

#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>

// Formats into out, or returns false with out empty and the cut logged when the text
// does not fit: a cut path would name another file, so no caller goes on with one.
__attribute__((format(printf, 3, 4))) static inline bool
r47_format(char *out, size_t size, const char *format, ...) {
  if (size == 0) {
    return false;
  }
  va_list args;
  va_start(args, format);
  const int written = vsnprintf(out, size, format, args);
  va_end(args);
  if (written < 0 || (size_t)written >= size) {
    out[0] = '\0';
    LOGE("r47_format: \"%s\" does not fit %zu bytes", format, size);
    return false;
  }
  return true;
}

enum {
  R47_COPY_X = 0,
  R47_COPY_STACK = 1,
  R47_COPY_ALL = 2,
};

// The app's one threading rule is that only the calculator thread runs core code. A debug
// build checks it where the core calls the HAL and where a request starts, so a path that
// breaks the rule aborts at its first call, not as a race much later. So does the release
// build the device lanes run, which has the program-load test bridge; the one users get
// compiles the check out. jni_core_reach.py holds the JNI entries to the same rule.
#if !defined(NDEBUG) || defined(R47_TEST_BRIDGE)
#define R47_THREAD_CHECK 1
void r47_assert_calculator_thread(const char *caller);
#define R47_CALCULATOR_THREAD_ONLY() r47_assert_calculator_thread(__func__)
#else
#define R47_CALCULATOR_THREAD_ONLY() ((void)0)
#endif
#if defined(HOST_TOOL_BUILD)
// A host tool that hands the core to another thread, across a thread start or a join,
// names the thread that owns it from here on.
void r47_keys_claim_calculator_thread(void);
// The calculator thread: sys_current_ms() reads nowMs from here on, so a host tool can
// run the clock across its wrap without waiting 49.7 days.
void r47_keys_set_clock_ms(uint32_t nowMs);
// Any thread: the calculator thread calls hook where the test bridge publishes, at
// every sleep and every poll of a running program, so a host tool reads core state
// the calculator thread copied, not the core's own. NULL removes it.
void r47_keys_set_poll_hook(void (*hook)(void));
#endif

// Any thread. A false return means the queue is full and the request was refused.
bool r47_service_paste(const char *tokens);
bool r47_service_graph_reset(void);
bool r47_service_graph_reset_to_start(void);
bool r47_service_copy(int what);
bool r47_service_keypad_mode(int mode);
// Any thread. A screen reader asks after each settled frame, so requests that come
// while one waits are that one: it takes no queue slot, and is never refused.
void r47_service_describe_display(void);

// Any thread. Gestures that arrive while the calculator is busy merge into one, so
// a slow graph re-solve never falls behind a drag.
void r47_service_graph_gesture(float dxNorm, float dyNorm, float scale);

// Any thread but the calculator's. Queues a save and, if the calculator is at rest,
// waits up to timeoutMs for it. A false return means it is still pending: the
// calculator is busy or parked at a picker, where no wait could end, and the save
// runs when it next reaches rest or a step-boundary pause, or, once the host has
// stopped, at its next poll.
bool r47_service_save_and_wait(int timeoutMs);

// Any thread: whether idle saves may run, the user's autosave setting.
void r47_service_set_autosave(bool enabled);

// The calculator thread, at rest. Returns whether any request ran. A request runs only
// behind the keys pushed before it: the main loop may have looked at an empty buffer just
// before they arrived, so each request is checked against the keys once it is seen.
bool r47_services_run(void);
bool r47_services_pending(void);
bool r47_services_save_waiting(void);
bool r47_services_autosave_enabled(void);

// The calculator thread: run a save that is waiting, unless r47_services_run is
// looking for keys at rest, whose own last step saves. hal/keys.c calls
// it in a program's pause, a step boundary, and, for a stopped host only, at a poll
// inside a computation or a running program, where the saved image holds the run.
// The state the run ends in is then owed a save at the next rest.
void r47_services_save_pending(void);

// The calculator thread: how long until an idle checkpoint is due, or -1 for none.
int r47_services_checkpoint_due_ms(bool hostStopped);
// The calculator thread: a key arrived, so there is work to keep.
void r47_services_note_input(void);
// The calculator thread: the sys_current_ms of the last key, 0 before any; the
// checkpoint waits for quiet after it, and the keypad publishes for a while after it.
uint32_t r47_services_last_input_ms(void);
// The calculator thread: a save ran, and whether the state file took it.
void r47_services_note_saved(bool saved);
// The calculator thread at rest: save if a checkpoint is due.
bool r47_services_checkpoint(bool hostStopped);

// The calculator thread: write the state file, at rest, after OFF, in a program's
// pause, before a picker, and, once the host has stopped, at a poll. saveCalc is
// upstream's shutdown routine, so r47_save_settled undoes what it changes in the
// running calculator. False when the disk refused the file, which a toast reports
// and the next checkpoint retries.
bool r47_save_settled(void);
// The calculator thread, before a picker: save unless the user turned autosave off.
void r47_save_before_picker(void);

// The calculator thread, as the keypad labels may have changed.
void r47_keypad_publish_at_rest(void);
void r47_keypad_publish_if_due(void);
void r47_keypad_mark_dirty(void);
void r47_keypad_set_mode(int mode);

#if defined(HOST_TOOL_BUILD) || defined(R47_TEST_BRIDGE)
// A harness reads and sets core state the only way the app may: on the calculator
// thread, at rest. The first form waits for it, the second does not.
void r47_run_at_rest(void (*fn)(void *), void *arg);
void r47_run_at_rest_async(void (*fn)(void *), void *arg);
void r47_services_set_checkpoint_timing(uint32_t intervalMs, uint32_t quietMs);
#endif // HOST_TOOL_BUILD || R47_TEST_BRIDGE

// hal/keys.c: any thread, but r47_keys_init, which the calculator thread runs before
// anything else, and r47_keys_pending, which reads the buffers on that thread.
void r47_keys_init(void);
void r47_keys_from_host(bool fromHost);
void r47_keys_wake(void);
void r47_keys_on_host_stopped(bool stopped);
void r47_key_push(int code);
// The key code of the string upstream's btnPressed and btnFnPressed take: "00"
// to "36" names a main key, codes 1 to 37, and "1" to "6" a softkey, 38 to 43.
int r47_key_code_of(const char *keyId);
void r47_key_cancel(void);
void r47_key_push_pc(uint32_t keyval, uint32_t state, bool press);
void r47_key_cancel_pc(uint32_t keyval);
void r47_key_release_if_down(void);
void r47_key_push_quit(void);
bool r47_keys_calculator_idle(void);
int64_t r47_keys_unanswered_ms(void);
bool r47_keys_pending(void);

// hal/keys.c, the calculator thread: upstream's keyPushKey and keyPushClick, the keys
// pc_keyboard.c gives. A button of 2 or 3 clicks with the f or g shift.
void r47_key_push_key(const char *data, bool press, int button);
void r47_key_push_click(const char *data, int button);

// pc_keyboard.c, the calculator thread: upstream's pcKeyHandle, and whether a key
// that arrives while the calculator is busy waits for it.
void r47_pc_key_handle(uint32_t keyval, uint32_t state, bool press, bool busy);
void r47_pc_key_cancel(uint32_t keyval, bool busy);
bool r47_pc_key_in_text_entry(void);

#endif // HOST_SERVICES_H
