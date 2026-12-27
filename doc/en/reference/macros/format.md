# format

`(format destination control-string args...)`

A subset of Common Lisp's `format`, implemented as a macro shared by the
interpreter and both compilers. A literal `control-string` is expanded at compile
time; a computed one is rendered at run time (see [Runtime control
strings](#runtime-control-strings)), with the same directives either way. With
destination `t` the form expands into `princ`/`prin1`/`terpri` calls, writes to
standard output, and returns nil; with destination `nil` it builds and returns
the formatted string (expanding into `princ-to-string`/`prin1-to-string` calls
folded with the internal string concatenation); with any other destination
expression it builds the string the same way and then DISPATCHES on the value at
run time -- a stream is written with one `write-string` call and nil is returned
(a `with-output-to-string` string stream or a file stream), a string with a fill
pointer has the text appended at its fill pointer (with `vector-push-extend`, so
it grows past its capacity) and nil is returned, a `t` value writes to
`*standard-output*`, and a nil value returns the string. That test has to happen
at run time because nil does not name a stream: it is the "return the string"
destination, so a function that forwards its own `&optional stream` argument
(`(defun render (x &optional stream) (format stream ...))`, the Common Lisp
convention) answers a string when called without one. All arguments are evaluated left to right before any output.

```lisp
(format t "Hello ~a, you are ~d!~%" 'world 42)
```

```
Hello WORLD, you are 42!
```

With destination `nil` the result is returned as a string instead of printed:

```lisp
(format nil "~a+~a=~a" 1 2 3) ; => "1+2=3"
```

## Directives

| Directive | Meaning |
|-----------|---------|
| `~a`, `~A` | Aesthetic: prints the argument like `princ` (strings without quotes). With `:`, nil prints as `()` |
| `~s`, `~S` | Standard: prints the argument like `prin1` (readable; a string is quoted and its embedded `"` / `\` escaped). With `:`, nil prints as `()` |
| `~w`, `~W` | Write: prints the argument like `write` -- `prin1` while `*print-escape*` or `*print-readably*` is true, `princ` otherwise. It takes no prefix parameters, and `~:W` and `~@W` print what `~W` prints |
| `~d`, `~D` | Decimal integer, whatever `*print-base*` and `*print-radix*` are; anything else prints as by `~a` in decimal, with no padding, sign or grouping. With `:`, digits are grouped with commas; with `@`, a `+` sign precedes non-negative values |
| `~x`, `~o`, `~b` | Hexadecimal / octal / binary integer (uppercase digits), with the same parameters and modifiers as `~d`. A ratio prints its numerator and denominator in that radix (`(format nil "~b" 3/5)` is `"11/101"`), without padding, grouping or a `+` sign |
| `~R` | Radix: `~NR` prints the integer in radix `N` (2-36); a ratio prints its numerator and denominator in that radix as above. Without the radix parameter the integer is spelled: `~R` an English cardinal (`twelve`), `~:R` an ordinal (`twelfth`), `~@R` Roman numerals (`XIV`), `~:@R` old Roman numerals (`XIIII`); the other parameters are ignored |
| `~c`, `~C` | Character: prints the glyph like `write-char`. With `@`, the `#\` reader syntax (like `prin1`); with `:`, non-graphic characters print their name (`Newline`, `Space`, ...) |
| `~f`, `~F` | Fixed-format floating point. `~,Df` prints `D` digits after the decimal point (rounded); with `@`, a leading `+`. A value too large for its digits to be exact at that position prints its shortest round-trip digits followed by zeros (`(format nil "~,2f" 1e30)` is `"1000000000000000000000000000000.00"`). Without `D`, the shortest digits that read back as the value, in fixed notation however large or small (`(format nil "~f" 1e7)` is `"10000000.0"`); with a width `w` as well, as many fraction digits as `w` holds, rounded on the exact value with a tie away from zero, and the zero before the point only where it fits (`(format nil "~5f" 1/3)` is `".3333"`); the same zero rule applies with a digit count, where the width does not hold it (`(format nil "~3,2f" 1/2)` is `".50"`, `(format nil "~4,2@f" 1/2)` is `"+.50"`). A rational is converted to a float first. Full parameters: `~w,d,k,overflowchar,padchar F` |
| `~e`, `~E` | Exponential (scientific) floating point: `[-]d.ddde[+/-]xx`. `~,De` prints `D` digits after the decimal point (rounded); past 17 significant digits it prints the shortest digits padded with zeros (`(format nil "~,18e" 1.5)` is `"1.500000000000000000e+0"`). Without `D`, the shortest digits that read back as the value: all of them (`(format nil "~e" pi)` is `"3.141592653589793e+0"`) or, with a width `w`, as many as `w` holds, rounded on the exact value with a tie away from zero (`(format nil "~8e" 1/3)` is `"3.333e-1"`); with `@`, a leading `+`. Full parameters: `~w,d,e,k,overflowchar,padchar,exponentchar E`; the scale factor `k` (default 1) puts `k` digits before the point when positive and `-k` zeros after it otherwise (`(format nil "~,,,0e" 2.5)` is `"0.25e+1"`) |
| `~g`, `~G` | General floating point, chosen as Common Lisp specifies: with `n` the exponent (`10^(n-1) <= abs(x) < 10^n`, 1 for zero), `d` when absent `max(q, min(n, 7))` for `q` the number of shortest digits, `dd = d - n` and `ee = e + 2` (4 without `e`), a value with `0 <= dd <= d` prints as `~ww,dd,,overflowchar,padcharF` (`ww = w - ee`) followed by `ee` spaces (`(format nil "~g" 0.5)` is `"0.5    "`, `(format nil "~8g" 1.5)` is `" 1.5    "`), any other as `~w,d,e,k,overflowchar,padchar,exponentcharE` (`(format nil "~g" 1.2345e-4)` is `"1.23450e-4"`, `(format nil "~8,2g" 123.456)` is `" 1.23e+2"`). Full parameters: `~w,d,e,k,overflowchar,padchar,exponentchar G` |
| `~$` | Monetary: `~D$` prints `D` digits after the decimal point (default 2); with `@`, a leading `+` |
| `~%` | Newline (one, or the count given by a prefix parameter) |
| `~&` | Fresh line: a newline only if not already at the start of a line |
| `~~` | A literal `~` |
| `~(str~)` | Case conversion of the processed `str`: downcase; `~:(` capitalizes every word, `~@(` capitalizes only the first word, `~:@(` upcases |
| `~[str0~;str1~:;default~]` | Conditional: the argument (an integer) selects a clause; `~:;` introduces the default. `~N[` / `~#[` select by a literal / by the number of remaining arguments; `~:[false~;true~]` tests nil; `~@[str~]` processes `str` (re-using the tested argument) only when it is non-nil |
| `~{str~}` | Iteration: applies `str` repeatedly to the elements of the list argument. `~N{` caps the passes at `N`; `~:{` iterates over a list of sublists; `~@{` iterates over the remaining arguments; `~:@{` treats each remaining argument as a sublist. A body that reads no argument never inspects the list argument, so `(format t "~v{ ~}" n 0)` prints `n` spaces. An empty `str` takes the control, a string or a function, from the arguments ahead of the list |
| `~^` | Escape: ends the enclosing `~{`, `~<` or the whole control when no argument is left, or `~N^` when `N` is zero, `~N,M^` when the two are equal, `~N,M,K^` when `N <= M <= K`. In a `~:{` or `~:@{` it ends the current sublist, and `~:^` the iteration (without a parameter, on the last sublist) |
| `~?` | Recursive format: consumes a control string and a list of its arguments, rendered through the runtime renderer. `~@?` takes the inner control's arguments from the remaining arguments instead of a list |
| `~*` | Argument jump: `~N*` skips `N` arguments (default 1), `~N:*` moves back `N`, `~N@*` jumps to argument `N` (default 0) |

Directives accept prefix parameters (written after the `~`, comma-separated) and
the `:`/`@` modifiers. A parameter is a decimal number, a character (`'c`), `v`
(consume an argument and use its value), or `#` (the number of remaining
arguments); a number may have a sign, and a `v` whose argument is nil is a
parameter not given. Field directives (`~a`/`~s`/`~d`/`~x`/`~o`/`~b`/`~f`/`~e`/`~$`) take
a leading minimum-width parameter; text shorter than the width is padded (with
the pad-character parameter -- a `'c` literal or a runtime `v` -- space by
default). `~a`/`~s` pad on the right (left with `@`); numbers pad on the left. An argument of
`~f`/`~e`/`~g` that is no real number prints as by `~a`, padded on the right with the
pad character; a complex, and any such argument of `~$`, is padded on the left with
spaces.

```lisp
(format t "Hello ~a, you are ~d years old.~%" 'world 42)
(format t "~:d and ~@d~%" 1000000 42)
(format t "~,2f and ~$~%" 3.14159 3.14159)
(format t "~e and ~,4e~%" 1234.5 pi)
(format t "~10a|~5,'0d|~%" "foo" 42)
(format t "~w and ~a~%" "str" "str")
(princ (format nil "Hello ~a!" 'world))
(terpri)
(format t "~x ~o ~b ~8r~%" 255 64 5 4096)
(format t "~c ~@c ~:c~%" #\a #\b #\Newline)
(format t "~(~a~) ~:(~a~)~%" "FOO BAR" "foo bar")
(format t "~[zero~;one~:;many~] ~:[no~;yes~] ~@[x=~a~]~%" 1 t 42)
(format t "~{<~a>~} ~:{(~a,~a)~}~@{ ~a~}~%" '(1 2) '((x 1) (y 2)) 'a 'b)
(format t "~{~a~^, ~}~%" '(1 2 3))
(format t "~a ~:* ~a~%" 1)
```

```
Hello WORLD, you are 42 years old.
1,000,000 and +42
3.14 and 3.14
1.2345e+3 and 3.1416e+0
foo       |00042|
"str" and str
Hello WORLD!
FF 100 101 10000
a #\b Newline
foo bar Foo Bar
one yes x=42
<1><2> (X,1)(Y,2) A B
1, 2, 3
1  1
```

## Limitations

Any other value is refused with `FORMAT: The value X is not of type STREAM`, a
string without a fill pointer included. On the compile paths a string with a fill
pointer is taken in a program that spells `:fill-pointer`: one that builds that
keyword at run time is refused too. Further notes:

- A `~wf` whose rounding carries into a new integer digit prints what `w` holds
  (`(format nil "~3f" 0.999)` is `"1.0"`, where SBCL prints `".999"`). Under a
  literal control string, a non-real argument of `~$`, of `~f` with a digit count
  and of `~e` with a digit count signals a `type-error` (a runtime control
  prints it as above). `~,0f` keeps the decimal point with no digits after it
  (`(format nil "~,0f" 2.7)` is `"3."`).
- A `~e` without a digit count whose rounding carries moves to the next power of ten
  (`(format nil "~5e" 9.99)` is `"1.e+1"`, where SBCL prints `"10.e+0"`). `~g` without
  a digit count prints a value of more than 7 integer digits, more than its shortest
  digits, in exponential notation (`(format nil "~g" 1d10)` is `"1.0000000e+10"`, SBCL
  `"10000000000.    "`), and its exponential branch prints `d` fraction digits where
  SBCL prints `dd`.
- `~e` with a digit count builds its mantissa from integer arithmetic (so the output is identical on
  every backend) and the digit count must be a literal, not a runtime `v`. Past 17 significant digits (`~,17e` and up) the shortest digits are padded with zeros, since a double carries no more (`(format nil "~,18e" 1.5)` is `"1.500000000000000000e+0"`). The overflow character of `~f`/`~e` requires a literal width.
- The repeat count of `~%`/`~&`/`~~` must be a literal or `#` (a runtime `v` count
  there is not supported). `~&` decides whether to emit a newline from the actual
  output column for destination `t` and, where it opens the control string, for
  any other stream and a string with a fill pointer too. Elsewhere it decides from
  the surrounding literal text (a static approximation), and so inside composite
  (`~(`/`~[`/`~{`) bodies.
- Composite directives nest freely: a `~[` conditional may hold another `~[` (or
  a `~{ ... ~}` iteration) in any of its clauses. When a runtime-selected `~[`
  has clauses that consume DIFFERENT numbers of arguments, the rest of the
  control string is expanded once per clause so each branch continues from its
  own argument position, exactly as Common Lisp's argument pointer would. A
  branch that would need more arguments than were supplied signals only if it is
  actually selected.
- Because `format` expands statically, a `~@[` clause must consume exactly the
  tested argument, `#` and `~@{` are not available inside a `~{ ... ~}` body, and
  an argument-divergent `~[` nested inside another composite directive
  (`~(`/`~{`) is not supported.
- `~:d` grouping and the radix directives `~x`/`~o`/`~b`/`~r` are exact for integers of any magnitude on every backend.
- `~:w` and `~@w` bind neither `*print-pretty*` nor `*print-level*` / `*print-length*`: they print what `~w` prints.

## Runtime control strings

A control that is a FUNCTION (one [`formatter`](formatter.md) made) is called with a
stream and the arguments, and what it writes is the output.

A control string that is a runtime value -- a computed control expression, a
call through the function value `#'format` (`funcall`/`apply`), the inner
control of `~?`, or a condition's `format-control` slot -- is rendered by a
runtime renderer instead of being expanded statically. It understands the same
directives as the table above, so the same control string and arguments produce
the same text whichever way `format` reaches them (on every backend). Two
differences follow from the control being data rather than source:

- A malformed control (`"abc~"`), an unknown directive (`~Q`) and an
  unterminated `~{` render as text (the directive verbatim) rather than raising
  an error; a literal control reports them at expansion time. A directive that
  reads past the arguments signals an `error`, as Common Lisp requires: an
  argument directive, a `v` parameter, `~[`, `~{`, `~?` or `~<...~:>` with no
  argument left, `~:p` with none before it, and `~*`, `~:*` or `~n@*` moving
  outside the argument list. `~@{`, `~^` and `#` over an exhausted list still
  render.
- The column-control directive `~t` (`~n,mT`, `~n@T`), the plural directive
  `~p`, the logical-block / justification directive `~<...~>`, the pretty
  printer's `~_` and `~i` and the call-a-function directive `~/name/` are
  available here but not in the literal expansion -- a literal control using one
  falls back to this renderer, so all of them work either way. Outside a logical
  block, `~t` measures the column from the text its directive has rendered so far:
  inside `~(`, `~[`, `~{` or `~?` that text starts where the composite starts.

`~<...~>` is justification and `~<...~:>` a logical block; the closing directive
decides which.

A justification `~mincol,colinc,minpad,padchar<...~>` processes its `~;` segments
in turn, each consuming arguments, and spaces the texts out to a field at least
`mincol` wide (else `mincol` plus the fewest `colinc`s that hold them with at least
`minpad` pad characters between each): the space goes between the segments, before
the first too with `:`, after the last too with `@`, and a lone segment without
either is right-justified; space that does not divide evenly goes to the last gaps.
A `~^` ends the processing, and only the segments processed to their end take part.
When the first segment ends with `~n,w:;`, its text is written in front of the rest
only when the rest does not fit on the line with `n` columns to spare, the line being
`w` columns wide (72 when omitted).

```lisp
(list (format nil "~10<a~;b~;c~>") (format nil "~10:@<abc~>")) ; => ("a   b    c" "   abc    ")
```

A logical block `~<prefix~;body~;suffix~:>` is [`pprint-logical-block`](pprint-logical-block.md)
over its argument: the first of two or three sections is the prefix (`~@;` after it
makes it a per-line prefix) and the last of three the suffix, constant strings both;
a `~:<` block's prefix and suffix default to `(` and `)`; a block without `@` takes
one argument, a list, as its body's whole argument list, and prints any other value
as `write` does; `~^` in the body ends the list. In the body `~_` (linear), `~:_`
(fill), `~@_` (miser) and `~:@_` (mandatory) are `pprint-newline`, `~nI` and
`~n:I` `pprint-indent` (`:block` and `:current`), and `~T`, `~@T`, `~:T` and `~:@T`
`pprint-tab` (`:line`, `:line-relative`, `:section`, `:section-relative`); a
`~:@>` close puts a fill newline after each group of blanks in the body's text.
The block's lines break where its layout decides, as `pprint-logical-block`
describes. Outside a logical block, unless the destination is the stream of one in
progress, `~_`, `~I` and `~:T` do nothing. A justification holding a logical block
or one of `~W`, `~_`, `~I`, `~:T`, and a logical block whose prefix or suffix holds
a directive, signal an `error`.

```lisp
(let ((*print-right-margin* 20))
  (princ (format nil "~:<~@{~a~^ ~_~}~:>" '(alpha beta gamma delta))))
```

```
(ALPHA
 BETA
 GAMMA
 DELTA)
```

`~/name/` calls the named function as `(name stream object colon-p at-p params...)`
and splices what it writes: the directive's prefix parameters follow as further
arguments, omitted slots as nil (`~3@/helper/` calls it with five arguments, `3`
last, as SBCL 2.2.9 does). The name is looked up as if by `find-symbol`, where a
single and a double colon are equivalent, so `~/mypkg:helper/` reaches an
internal symbol too.

**Compiled output carries `~/name/` only when the compiler can see the
directive.** Resolving a function out of a control string at run time means any
function in the program can be reached by name, which is exactly what stops the
compiler from removing unused code -- so it includes that part of
the renderer only when some string literal in the program spells a `~/name/`
directive (anywhere: the control at the call site, a control bound to a variable,
a control inside a spliced library). That covers every ordinary use. A control
string *assembled at run time* out of pieces that never spell the directive
signals instead of rendering it, naming the reason; compile with `--dynamic` to
keep the directive available unconditionally. The interpreter always supports it.

```lisp
(defun brackets (stream x &optional colonp atp)
  (princ (if colonp "[" "<") stream) (princ x stream) (princ (if atp "]" ">") stream))
(list (format nil "~@<a and ~a~:>" 1)
      (format nil "~<~@;~a-~a~:>" (list "x" "y"))
      (format nil "~:<~@{~a~^ ~}~:>" (list 1 2))
      (format nil "~/brackets/ ~:@/brackets/" 1 2)) ; => ("a and 1" "x-y" "(1 2)" "<1> [2]")
```

`~r` without a radix parameter handles integers up to magnitude 10^66 - 1 in English (`negative` precedes a negative one), 1..3999 as Roman numerals and 1..4999 as old Roman numerals; beyond that it signals a `simple-error` such as `Number too large to print in Roman numerals: 4,000`. A non-integer argument prints as if by `~a`.

Like the other macros, `format` is not recognized by the embedded `eval` runtime
in compiled output (see [Compiled `eval` limitations](../../guides/eval-limitations.md)).
