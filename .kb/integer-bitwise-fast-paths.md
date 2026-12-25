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
  bignum index a `type-error` there and an `unreachable` on wasm). A negative index is its `type-error`,
  the index and `UNSIGNED-BYTE` (CLHS; SBCL signals it for a literal index alone): the funnel's own type
  (`OperandTypes.FUNNEL_TYPE`), the integer's being `INTEGER`. wasm interns that name behind every
  body's strings, where the operator table holds `logbitp`: in front of them every later address moved
  (hello-ningle's packed data +87 B, +38 behind them).
- wasm-GC's `_big_ash` and `_big_logbitp` read the count / index as an i32 (`emitCount`): an i31 as it is, any
  other integer as its sign times 2^30, past the width of every integer. A count about an i64's edge
  (`(- (expt 2 63))`) is one of those; negated as an i64 it shifted the wrong way. `_limb_get` compares its
  index unsigned, so -1 reads the sign word. `_big_ash` calls the right limb shifter under the limb-tier test
  alone: a module that makes no such value drops it (examples/console/sorting.lisp, `--optimize=size`: 105 B).

## Byte specifiers
- `LispMacroExpander.expandLdb`/`expandDpb`/`expandMaskField` fold a literal byte spec,
  `(ldb (byte 32 0) n)` -> `(logand n 4294967295)`, bounded by `LITERAL_BYTESPEC_LIMIT`
  (1024). Preserve: integer form evaluated once, `dpb` emitting new-bits FIRST in the `logior`.
- **A computed one builds nothing wider than the answer** (`computedField`, `depositedAt`, `lowBits`): the low S
  bits of x are `(- x (ash (ash x (- S)) S))`, a deposit is `(logxor n (ash <the low S bits of the
  difference> P))`. A mask `(ash (- (ash 1 S) 1) P)` cannot be built for `(byte 8 (expt 2 32))`, whose field is
  sign bits (SBCL answers); a result that cannot be built still signals `ash`'s report. `(byte S P)` written
  out is evaluated in place and makes no list. `lowBits` gives its binding to the caller: bound inside
  the arithmetic, it split the fused tree.
- The operators these expansions add to a program's operator table (`computedByteOperators`) are asked of
  the program alone: asked of the injected `#'ldb` wrappers too, hello-clack grew 65 B.
- A byte of a byte place and a `getf` of a `getf` place nest: the inner setf's value reads the outer's
  temporaries, so theirs step past the names the form holds (`freshObjVar`).
- Measured 2026-12-25 (wasmtime 51, 10 M operations, ms): `ldb` computed 84 -> 29, `dpb` 134 -> 52, `mask-field`
  73 -> 39, `(setf (ldb (byte 8 p) x) v)` 177 -> 46, `logbitp` of a variable index 194 -> 112; a computed SIZE
  over 2048 bits 606 -> 1020, two shifts and a subtraction for a mask. `_big_ash` 258 -> 188 B.
- Pins: ci-spec `byte-field-ops`, `integer-length-and-logbitp`,
  `a-runaway-ash-count-signals-a-simple-error`, `quri-enablement-language-group` (the nested `getf`).
