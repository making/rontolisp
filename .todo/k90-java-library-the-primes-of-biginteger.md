# k90. Java library: `BigInteger.probablePrime` and the constructor of a certainty and a `Random`

Difficulty: Medium

**Read `.kb/java-frontend-provenance.md` before writing anything.** Split from `.todo/k72`.

`isProbablePrime`, `nextProbablePrime` and `new BigInteger(numBits, Random)` are done
(`.kb/java-frontend.md`, "java.math"). Still refused by name: `BigInteger.probablePrime(bitLength,
rnd)` and `new BigInteger(bitLength, certainty, rnd)`.

- **Blocked by provenance, not by work.** A program prints the value they return, and a JDK
  draws from `rnd` both the candidates and, while testing each, the bases of its test: the
  number of `nextBytes` between candidates changes with the certainty
  (`.todo/artefacts/k90-java-library-the-primes-of-biginteger/CallLog.out`). Matching the value
  means matching the JDK's rounds and how it makes a base from bytes -- its internal
  algorithm, which rule 8 forbids recalling and a probe may not be turned into.
- Do it only if a public specification comes to state that drawing, or the user decides that a
  value different from a JDK's (a prime of `bitLength` bits from `rnd` by our own rule, the
  difference stated in `doc/*/java/deviations.md`) is acceptable.
