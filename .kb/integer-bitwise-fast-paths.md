# Bitwise integer built-ins: the fixnum fast path

**Invariant: `logand`/`logior`/`logxor`/`lognot`/`ash`/`integer-length`/`logbitp` use
machine-word arithmetic when every operand fits the word, else the exact BigInteger
path.** Only a LEFT shift can leave the range; and/or/xor/not need no guard.

Sites: `Environment.createGlobal` (`allFixnums`, testing for `LispInteger` — the `long` case,
`LispBigInteger` holding only a magnitude outside it); `JvmNumericRuntimeBuilder` keys
`LOGAND`/`LOGIOR`/`LOGXOR`/`LOGNOT`/`ASH`/`INTEGER_LENGTH`/`LOGBITP` + `JvmBitwiseCompiler`;
`WasmBitwiseCompiler` -> `WasmBigIntRuntimeBuilder` `_big_*` ([wasm-bignum.md](wasm-bignum.md)),
whose i31 fixnum makes `most-negative-fixnum` differ. Per-site `BigInteger.and`/`shiftLeft`
costs a Long->BigInteger->Long round trip per op (5x on SHA-256).

## Edges the fast path must keep
- `ash` count `<= -64` gives `0`, or `-1` if negative (plain `>>` masks the count to 6 bits);
  count `>= 64`, or a left shift failing `(a << s) >> s == a`, takes the BigInteger path.
  The count is compared WIDE first and only narrowed once the comparison proves the
  narrowing exact: narrowing first wraps a huge negative count positive and builds a
  monster bignum (MISC.47/.48 -- `(ash a (min 0 a))` with `a = -2878148992` must
  answer `-1`). Only a magnitude past the int range saturates: a huge right shift
  answers the sign, a huge left shift of a non-zero value signals (it cannot be
  represented -- `BigInteger.shiftLeft` takes an `int`). Saturating at 64 is valid
  for a fixnum only -- a bignum shifted right by 70 still has high bits (ASH.3).
  What the signal is, on every backend: [error-handling.md](error-handling.md), "A left
  `ash` that cannot be built signals a simple-error". (The `--no-gc` scalar backend wraps
  a huge LEFT count it cannot represent and only saturates the right side.)
- `integer-length` = `BigInteger.bitLength`; negatives `64 - numberOfLeadingZeros(~x)`.
- `logbitp` at/past the sign bit reads the SIGN, an index past the int range or a bignum too (compared
  WIDE before it is narrowed: `(logbitp 4294967296 1)` was `T` on the interpreter and the JVM, and a
  bignum index a `type-error` there and an `unreachable` on wasm). A negative index is an
  `arithmetic-error` on the interpreter and the JVM and reads some bit on wasm; CLHS asks for a
  `type-error`, which SBCL signals for a literal index alone.
- `LispMacroExpander.expandLdb`/`expandDpb`/`expandMaskField` fold a literal byte spec,
  `(ldb (byte 32 0) n)` -> `(logand n 4294967295)`, bounded by `LITERAL_BYTESPEC_LIMIT`
  (1024). Preserve: integer form evaluated once, `dpb` emitting new-bits FIRST in the `logior`.
