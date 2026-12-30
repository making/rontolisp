# A signal says at its site what the condition already holds

Difficulty: Medium

A signal hands `%signal-text` a fallback for a condition that reports nothing (`.kb/error-handling.md`, "Where it is
read"). Two of them are in the condition: the type of a held one (`(error c)`, `LispMacroExpander.heldConditionText`), and
the known string of a written `:format-control`, which the report renders anyway. Every site compiles its own.

Measured 2026-12-30 over the 467 ci-spec programs that spell a condition's operator, at `--optimize`, with both sites
handing nil and `%signal-text` naming the type -- `Condition `, the initarg list or `of type C`, ` was signalled.` in one
concatenation: 307 smaller, -19,232 B raw and -7,305 deflated (the JDK's zlib at level 9, not gzip -9),
`read-from-string-refuses-malformed-text` -2,286 the most;
136 the same; 23 larger, 3 to 57 B, 536 B together. The larger ones hold nothing more: other passes choose differently
behind the change. The 57 is `runtime-read-of-a-long-list`, then `read-suppress-consumes-one-datum` 51 and
`handlers-run-once-while-a-cleanup-signals` 45.

## Plan

1. Hand nil at both sites; an unchecked datum that is no condition still prints itself. No text changes on any backend.
2. No program may grow: find the pass behind the 57 and the 51 first, since the other 21 are likely the same few choices.
3. `--optimize=size` and `size-report/`, hello-clack, hello-ningle, httpbin and spring-di, raw and gzip -9, then the
   numbers in `.kb/error-handling.md` ("Deliberate differences" says the object arm evaluates its fallback at the site).
