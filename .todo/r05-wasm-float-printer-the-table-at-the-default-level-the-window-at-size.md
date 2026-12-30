# wasm float printer: the table at the default level, the window at `size`

Difficulty: Medium

`18c6d9874f` makes the WASM float printer's Schubfach products in a 272-byte window of linear memory, a factor of ten
a pass, instead of recomposing them from a 523-byte table of powers. Every module that prints a float is smaller, and
a float with many digits prints slower. 200,000 `Double.toString` on wasmtime, `--optimize` / `--optimize=size`,
seconds (2026-12-30):

| values | table | window |
| --- | --- | --- |
| two-digit decimals | 0.45 / 0.33 | 0.37 / 0.35 |
| quotients | 0.12 / 0.18 | 0.14 / 0.19 |
| random bit patterns | 1.06 / 1.18 | 3.54 / 5.93 |

User decision (2026-12-30): the default level takes the speed, `--optimize=size` the size.

## Plan

1. The default level (and `--optimize=speed`, if the levels differ there) prints by the table again; `--optimize=size`
   keeps the window. One source of the digits: both produce the same text, held by the float cases of ci-spec on the
   four backends.
2. Measure the three rows above at both levels, and at the default level a program that prints random bit patterns
   against the window, CPU time, run alone (`.kb` timing rule).
3. Record raw / gzip -9 at both levels: size-report's float rows (Lisp and Java), hello-clack, hello-ningle, httpbin
   and spring-di, and say which level each Worker is built at. A Worker built at the default level grows by the
   table (about 1.5 KB raw); say so in the report.
4. `.kb/format.md` states which level holds which printer.
