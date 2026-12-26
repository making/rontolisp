# UUID.randomUUID is predictable: it draws from a 48-bit Random

Difficulty: Medium

`UUID.randomUUID()`'s specification says the UUID comes from a cryptographically strong
generator. `src/main/resources/am/ik/rontolisp/java/library/java/util/UUID.java` draws it from
one unseeded `java.util.Random`, whose whole state is 48 bits: one UUID seen gives every later
one. Measured 2026-12-26: from the first UUID a program prints, trying the 18 bits it hides of
one draw gives exactly the second, on the interpreter and on wasm. A program using it for a
session or a token is open to that on every backend, and `doc/*/java/deviations.md` does not say
so.

## Plan

1. Measure what drawing the 122 bits as `SecureRandom` does costs: wasm raw and gzip -9 of a
   program that only makes a UUID, of the Spring WebMvc Workers and of `examples/java/spring-di`
   (both may hold `SecureRandom` already), and the start-up image, which an unseeded `Random`
   ends today (`StartupBuiltins.UNSEEDED`).
2. Change it, unless the cost says otherwise; a program naming no UUID stays byte-identical.
3. If it is not changed, say so in `doc/en/java/deviations.md` and `doc/ja/java/deviations.md`.
