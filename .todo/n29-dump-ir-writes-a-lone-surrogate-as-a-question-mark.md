# --dump-ir writes a lone surrogate as `?`

Difficulty: Medium

A character is a code point (`.kb/characters-code-points.md`), so a string can hold a lone
surrogate: the Java subset's `"x\uD800y"` does. `--dump-ir` prints such a string raw and the
UTF-8 standard output writes the surrogate as `?`, so the dump reads back as another program
(measured 2026-11-29): `String s = "x\uD800y"; System.out.println((int) s.charAt(1));` prints
55296, its dump compiled back 63; java-spec `the-buffers-are-arrays-read-in-an-order`
(`CharBuffer.wrap("aé😀\udc00b")`) is the one case whose output differs when
java-spec's cases as one program are dumped and compiled back (`.kb/ir-dump.md`). A character
alone fails too: `(prin1 (code-char #xD800))` writes `#\?`, and the reader refuses `#\U+D800`,
the name `char-name` answers.

- Decide the spelling the dump writes for a code point the output encoding cannot carry, one
  the reader takes back as the same literal: a string has no escape in Common Lisp, so a
  read-time form, a syntax of the reader's own or an encoding of the dump's text. Whether the
  reader should read the name `char-name` gives (`U+D800`) is the same decision for a
  character.
- Pin it in `RontoLispCliTest.dumpIrShowsTheExpandedCoreFormsAndRoundTrips`;
  `doc/{en,ja}/compiling/ir-dump.md` if the dump's text changes. `.todo/a98` states where the
  round trip holds otherwise.
