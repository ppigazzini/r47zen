// Host contract test for the integer root in
// android/compat/mini-gmp-fallback/mini-gmp.c, the GMP the Android build ships.
//
// The core's xthRoot of two long integers calls mpz_root with the exponent as
// the degree, any value up to 2147483640. When the degree is at least the bit
// length of the radicand, the root is 1 with the radicand's sign. GMP answers
// that at once; stock mini-gmp starts its loop at 2 and first computes 2 to the
// degree minus one, a number as long as the degree, which runs for days. This
// test refuses any GMP block over MAX_BLOCK_BYTES, so that computation fails
// at its first large block instead of hanging, and checks each root and
// remainder against values built without a root: the largest degrees, a
// negative radicand, the degrees either side of the bit length, square roots,
// and an output that shares the radicand.
//
// Run via scripts/android/run_mini_gmp_root_contract.sh (no SDK, no staged
// native tree required).

#include "gmp.h"

#include <limits.h>
#include <stdio.h>
#include <stdlib.h>

// No root in this test needs a block near this size; 2^(z-1) for the largest
// degree needs 256 MiB.
#define MAX_BLOCK_BYTES 65536

// The largest degree the core passes, xthRoot's bound on its exponent.
#define CORE_MAX_DEGREE 2147483640UL

static int failures = 0;

static void refuse_large(size_t size) {
  if (size > MAX_BLOCK_BYTES) {
    fprintf(stderr,
            "FAIL: a root asked for a %zu-byte block; the degree ran into the "
            "loop that computes 2^(degree-1)\n",
            size);
    exit(EXIT_FAILURE);
  }
}

static void *bounded_alloc(size_t size) {
  refuse_large(size);
  void *base = malloc(size);
  if (base == NULL) {
    exit(EXIT_FAILURE);
  }
  return base;
}

static void *bounded_realloc(void *base, size_t old_size, size_t new_size) {
  (void)old_size;
  refuse_large(new_size);
  void *moved = realloc(base, new_size);
  if (moved == NULL) {
    exit(EXIT_FAILURE);
  }
  return moved;
}

static void plain_free(void *base, size_t size) {
  (void)size;
  free(base);
}

// Print v into text, or a placeholder when it does not fit. mpz_get_str gets a
// buffer: one it allocates carries the size header r47zen's mini-gmp puts in
// front of every block, so no free hook can take it back.
static const char *decimal(const mpz_t v, char *text, size_t size) {
  if (mpz_sizeinbase(v, 10) + 2 > size) {
    return "(too long to print)";
  }
  return mpz_get_str(text, 10, v);
}

static void expect_equal(const char *what, const mpz_t got, const mpz_t want) {
  if (mpz_cmp(got, want) != 0) {
    char got_text[80];
    char want_text[80];
    fprintf(stderr, "FAIL: %s: got %s, want %s\n", what,
            decimal(got, got_text, sizeof(got_text)),
            decimal(want, want_text, sizeof(want_text)));
    failures++;
  }
}

// Check mpz_rootrem(y, n) against want_root and want_rem, and mpz_root's
// exactness against the remainder.
static void expect_root(const char *what, const mpz_t y, unsigned long n,
                        long want_root_si, const mpz_t want_rem) {
  mpz_t root, rem, want_root;
  mpz_init(root);
  mpz_init(rem);
  mpz_init_set_si(want_root, want_root_si);
  mpz_rootrem(root, rem, y, n);
  expect_equal(what, root, want_root);
  expect_equal(what, rem, want_rem);
  const int exact = mpz_root(root, y, n);
  if (exact != (mpz_sgn(want_rem) == 0)) {
    fprintf(stderr, "FAIL: %s: mpz_root says exact=%d\n", what, exact);
    failures++;
  }
  expect_equal(what, root, want_root);
  mpz_clear(root);
  mpz_clear(rem);
  mpz_clear(want_root);
}

int main(void) {
  mp_set_memory_functions(bounded_alloc, bounded_realloc, plain_free);

  mpz_t y, rem;
  mpz_init(y);
  mpz_init(rem);

  // The core's largest degree, and the largest degree there is, which is odd.
  mpz_set_ui(y, 3);
  mpz_set_ui(rem, 2);
  expect_root("3, core's largest degree", y, CORE_MAX_DEGREE, 1, rem);
  mpz_set_si(y, -3);
  mpz_set_si(rem, -2);
  expect_root("-3, degree ULONG_MAX", y, ULONG_MAX, -1, rem);

  // 2^100 has 101 bits: degree 100 still takes the loop, exactly 2; degree 101
  // is the first that answers 1, with remainder 2^100 - 1.
  mpz_set_ui(y, 0);
  mpz_setbit(y, 100);
  mpz_set_ui(rem, 0);
  expect_root("2^100, degree 100", y, 100, 2, rem);
  mpz_sub_ui(rem, y, 1);
  expect_root("2^100, degree 101", y, 101, 1, rem);

  // 2^100 - 1 has 100 bits: degree 100 answers 1; degree 99 takes the loop,
  // 2 with remainder 2^100 - 1 - 2^99 = 2^99 - 1.
  mpz_sub_ui(y, y, 1);
  mpz_sub_ui(rem, y, 1);
  expect_root("2^100 - 1, degree 100", y, 100, 1, rem);
  mpz_set_ui(rem, 0);
  mpz_setbit(rem, 99);
  mpz_sub_ui(rem, rem, 1);
  expect_root("2^100 - 1, degree 99", y, 99, 2, rem);

  // Square roots of 2 and 3 answer 1 in the new branch, of 4 in the loop.
  mpz_t s, r, want;
  mpz_init(s);
  mpz_init(r);
  mpz_init(want);
  for (unsigned long v = 2; v <= 4; v++) {
    mpz_set_ui(y, v);
    mpz_sqrtrem(s, r, y);
    mpz_set_ui(want, v == 4 ? 2 : 1);
    expect_equal("square root", s, want);
    mpz_set_ui(want, v == 4 ? 0 : v - 1);
    expect_equal("square root remainder", r, want);
    if (mpz_perfect_square_p(y) != (v == 4)) {
      fprintf(stderr, "FAIL: mpz_perfect_square_p(%lu)\n", v);
      failures++;
    }
  }

  // The root may share the radicand, and so may the remainder.
  mpz_set_ui(y, 1000);
  mpz_rootrem(y, r, y, CORE_MAX_DEGREE);
  mpz_set_ui(want, 1);
  expect_equal("root that shares the radicand", y, want);
  mpz_set_ui(want, 999);
  expect_equal("remainder beside a shared root", r, want);
  mpz_set_ui(y, 1000);
  mpz_rootrem(s, y, y, CORE_MAX_DEGREE);
  expect_equal("remainder that shares the radicand", y, want);
  mpz_set_ui(want, 1);
  expect_equal("root beside a shared remainder", s, want);

  mpz_clear(y);
  mpz_clear(rem);
  mpz_clear(s);
  mpz_clear(r);
  mpz_clear(want);

  if (failures != 0) {
    fprintf(stderr, "FAIL: %d mini-gmp root check(s) failed\n", failures);
    return EXIT_FAILURE;
  }

  printf("OK: mini-gmp roots a radicand by a degree at least its bit length "
         "without a large block, and every root and remainder checks.\n");
  return EXIT_SUCCESS;
}
