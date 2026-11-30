# Probes of the primes of `BigInteger` (JDK 25.0.5.1, 2026-11-29 and 30)

Every behaviour of the library's `isProbablePrime`, `nextProbablePrime`, `probablePrime` and
`new BigInteger(int, Random)` / `(int, int, Random)` comes from one of these, or from the literature named in
`BigInteger.java` (the test itself). Run each with `java X.java`.

| Probe | What it settles |
|---|---|
| `Edges` | certainty `<= 0` is `true`; a negative number answers for its magnitude; `nextProbablePrime` of a negative number is `ArithmeticException: start < 0: n`; of 0 and 1 is 2 |
| `RandomBits` | `new BigInteger(numBits, rnd)`: one `nextBytes` of `ceil(numBits / 8)` bytes, the high byte first, its bits above `numBits` cleared; `0` asks nothing (a null `Random` too); the words for a negative count and for a null `Random` |
| `CallLog` | which calls each member makes of its `Random`. The constructor of random bits: one `nextBytes`. `probablePrime` and `new BigInteger(bitLength, certainty, rnd)`: further `nextBytes` while a candidate is tested, more with a higher certainty (`8, 1` 3, `8, 50` 41): the test's bases come from `rnd`, so its value depends on how the JDK tests: the library searches by its own rule instead (the user's decision of 2026-11-30: a value other than a JDK's is acceptable) |
| `Compare` | the Baillie-PSW test written there from the literature against the JDK's answers at certainty 1, 2, 5 and 100, and the least prime above against `nextProbablePrime`: -1000..300000, Carmichael numbers of Chernick's form, strong pseudoprimes to base 2, seeded numbers of 31..2048 bits, their negations, primes, products of two and squares. 1,414,346 checks; every difference is a composite the JDK called prime at certainty 1 or 2 (once at 5), a different set each run (226 and 229 in two runs); none at 100, none of `nextProbablePrime` |
| `Wide` | the library against the JDK: compiled by rontolisp, the JVM and wasm print the JDK's `Wide.out` (JDK 7.5 s, JVM 27.8 s, wasm 69.9 s) |
| `PrimeEdges` | `probablePrime` and `new BigInteger(bitLength, certainty, rnd)`: a bit length below 2 is `ArithmeticException: bitLength < 2` before `rnd` is looked at; a `null` `rnd` is `NullPointerException` naming `nextInt()` below 95 bits, `nextBytes(byte[])` from 95; 2^30 and above, `Prime search implementation restriction on bitLength`, after `rnd` (a `null` one is the `NullPointerException`) |
| `NoCertainty` | the constructor at a certainty of 0 or below returns composite numbers (361 of 1000 seeds at 16 bits, 832 at 64), at 1 once in 1000; every number has the bit length |
