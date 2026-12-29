# A qualified token that looks like a number and a structure type cut short, in the compiled readers

Difficulty: Low

2026-12-29, the interpreter and SBCL 2.2.9 against the compiled outputs:

- `(symbolp (read-from-string "cl-user::12"))`, `"cl:12"`, `"cl-user::1/2"` and `"cl-user::1.5"` too: true against
  false. The readers drop a standard qualifier ahead of the number attempts. The JVM does so everywhere; WASM in a
  program with no `%read-home` alone, where `cl-user::ff` under `*read-base*` 16 is 255 as well.
- `(read-from-string "#S(p")`: `end-of-file` against `reader-error` on the JVM and WASM. The type is looked up before
  the text is seen to end; `"#S("` and `"#S(pt"`, `pt` a structure, are `end-of-file` everywhere.
- `#S(ff :x 1)` under `*read-base*` 16, `ff` a structure: `reader-error` against the structure on WASM in a program
  with no `%read-home`, whose `_rd_struct` takes the token as text.

## Plan

1. WASM, `_read_expr`: the attempts run where `ESCAPED | COLONS` is 0, as they do with `%read-home` (+3 B in every
   module that reads). JVM: the same test.
2. The unknown type: `end-of-file` where the text ends behind the name.
3. `_rd_struct` reading the name by `_read_expr` in every program costs 23 B raw more than the token (P1).
4. Extend the ci-spec cases `read-base-reads-rationals-in-its-radix` and `read-eof-value-and-signal`.
