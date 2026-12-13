// GMP's PGO training: the mpz calls the core's long-integer code makes, at
// sizes from one limb to MAX_LONG_INTEGER_SIZE_IN_BITS, 3328 bits. Upstream's
// testSuite runs the same calls on mostly small numbers, so GMP's paths take
// counts there but stay cold next to the core's; this run makes the sizes a
// user reaches at the cap hot: multiplication and division past the basecase,
// powm, Miller-Rabin, and nextprime. collect_host_pgo_profile.sh compiles it
// without instrumentation and links it with the instrumented GMP, so only
// GMP's counters move; it prints a sum of the results, so no call is dropped.
#include <gmp.h>
#include <stdio.h>
#include <stdlib.h>

static const unsigned long sizes[] = {64, 200, 500, 1000, 1700, 2500, 3328};
#define NSIZES (sizeof sizes / sizeof sizes[0])

// A deterministic operand of BITS bits: a power of 7, nudged by SEED, cut to
// size, its top bit set.
static void operand(mpz_t r, unsigned long bits, unsigned long seed) {
  mpz_ui_pow_ui(r, 7, bits * 100 / 281); // log2(7) is about 2.81
  mpz_add_ui(r, r, seed * 2654435761UL);
  size_t size = mpz_sizeinbase(r, 2);
  mpz_fdiv_q_2exp(r, r, size > bits ? size - bits : 0);
  mpz_setbit(r, bits - 1);
}

int main(void) {
  mpz_t a, b, m, q, r, g, t;
  mpz_init(a);
  mpz_init(b);
  mpz_init(m);
  mpz_init(q);
  mpz_init(r);
  mpz_init(g);
  mpz_init(t);
  // 3328 binary digits, a sign, and the terminator.
  char *digits = malloc(4000);
  if (digits == NULL) {
    return 1;
  }
  unsigned long sink = 0;

  for (int round = 0; round < 3; round++) {
    for (size_t i = 0; i < NSIZES; i++) {
      unsigned long bits = sizes[i];
      for (unsigned long s = 1; s <= 12; s++) {
        operand(a, bits, s + 100 * round);
        operand(b, bits - bits / 3, s * 31 + 7);
        operand(m, bits, s * 17 + 3);
        mpz_setbit(m, 0); // an odd modulus
        // Arithmetic, the bulk of the long-integer work.
        mpz_mul(r, a, b);
        mpz_mul(t, a, a);
        mpz_add(r, r, t);
        mpz_sub(r, r, b);
        mpz_mul_ui(r, r, 1000003UL);
        mpz_mul_2exp(t, a, 13);
        mpz_tdiv_qr(q, r, t, b);
        mpz_tdiv_q(q, t, m);
        mpz_tdiv_r(r, t, m);
        mpz_fdiv_q(q, t, b);
        mpz_mod(r, t, m);
        mpz_mul(t, a, b);
        mpz_divexact(q, t, b);
        sink += mpz_tdiv_qr_ui(q, r, a, 97UL) + mpz_fdiv_ui(a, 1000UL) +
                mpz_tdiv_ui(b, 65537UL) +
                (unsigned long)mpz_divisible_ui_p(a, 3UL);
        mpz_divexact_ui(q, t, 1UL);
        // GCD and LCM.
        mpz_gcd(g, a, b);
        mpz_lcm(r, a, m);
        sink += mpz_gcd_ui(NULL, a, 360360UL);
        // Display and entry: base 10 mostly, other bases too.
        mpz_get_str(digits, 10, a);
        mpz_set_str(t, digits, 10);
        mpz_get_str(digits, 16, b);
        mpz_get_str(digits, 2, m);
        sink += mpz_sizeinbase(a, 10) + (unsigned long)mpz_cmp(a, b);
        // Roots and squares.
        mpz_sqrt(r, a);
        mpz_root(r, a, 3 + s % 5);
        mpz_rootrem(q, r, b, 2 + s % 7);
        mpz_mul(t, r, r);
        sink += (unsigned long)mpz_perfect_square_p(t);
        // Powers.
        mpz_pow_ui(r, b, 2 + s % 3);
        mpz_powm_ui(r, a, 65537UL, m);
      }
      // The costly ones, a few times per size.
      operand(a, bits, 999);
      operand(m, bits, 4242);
      mpz_setbit(m, 0);
      operand(b, bits, 31337);
      mpz_powm(r, b, a, m);
      for (unsigned long s = 0; s < 6; s++) { // mostly composites
        operand(a, bits, 5000 + s);
        mpz_setbit(a, 0);
        sink += (unsigned long)mpz_probab_prime_p(a, 25);
      }
      if (bits <= 2500) {
        operand(a, bits, 77);
        mpz_nextprime(r, a);
      }
    }
    // Mersenne primes under the cap.
    static const unsigned long mersenne[] = {521, 607, 1279, 2203, 2281};
    for (size_t k = 0; k < sizeof mersenne / sizeof mersenne[0]; k++) {
      mpz_set_ui(a, 0);
      mpz_setbit(a, mersenne[k]);
      mpz_sub_ui(a, a, 1);
      sink += (unsigned long)mpz_probab_prime_p(a, 25);
    }
    // Factorials, Fibonacci numbers, and small powers.
    for (unsigned long n = 20; n <= 440; n += 35) {
      mpz_fac_ui(r, n);
      mpz_get_str(digits, 10, r);
      mpz_fib_ui(r, n * 9);
      mpz_ui_pow_ui(r, 3 + n % 11, n * 2);
    }
    // Small integers, the everyday case: one limb and a little more.
    for (unsigned long n = 1; n < 20000; n++) {
      mpz_set_ui(a, n * 7919UL);
      mpz_mul_ui(a, a, n + 1);
      mpz_add_ui(a, a, 1);
      mpz_set_si(b, -(long)n);
      mpz_add(r, a, b);
      mpz_neg(r, r);
      mpz_abs(r, r);
      mpz_tdiv_q_ui(q, r, 7UL);
      mpz_get_str(digits, 10, r);
      sink += mpz_get_ui(q) + (unsigned long)mpz_fits_ulong_p(r) +
              (unsigned long)mpz_cmp_ui(r, n);
      if (n % 97 == 0) {
        sink += (unsigned long)mpz_probab_prime_p(a, 25);
      }
    }
  }
  printf("%lu\n", sink);
  free(digits);
  mpz_clear(a);
  mpz_clear(b);
  mpz_clear(m);
  mpz_clear(q);
  mpz_clear(r);
  mpz_clear(g);
  mpz_clear(t);
  return 0;
}
