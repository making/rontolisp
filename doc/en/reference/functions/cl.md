# cl Package Functions

The standard Common Lisp functions, in the `cl` package (used by `cl-user`, so
they are available unqualified in ordinary programs). Each name links to its own
page.

| Function | Example | Result |
|----------|---------|--------|
| `+` | `(+ 1 2 3)`, `(+ 1.5 2.5)` | `6`, `4.0` |
| `-` | `(- 10 3)`, `(- 3.5 1.5)` | `7`, `2.0` |
| `*` | `(* 3 4)`, `(* 2.0 3.0)` | `12`, `6.0` |
| `/` | `(/ 1 2)`, `(/ 10 2)`, `(/ 7.0 2.0)` | `1/2` (exact ratio), `5`, `3.5` |
| `mod` | `(mod 10 3)`, `(mod -13 4)` | `1`, `3` (result takes the sign of the divisor) |
| `rem` | `(rem 13 4)`, `(rem -13 4)` | `1`, `-1` (result takes the sign of the dividend) |
| `=` | `(= 1 1)`, `(= 3 3 3)` | `t` (variadic) |
| `eq` | `(eq 'foo 'foo)`, `(eq 1.5 1.5)` | `t`, `t` (object identity for symbols and cons cells; numbers and characters compare by type and value, exactly as `eql`) |
| `eql` | `(eql 1.5 1.5)`, `(eql 3 3.0)` | `t`, `nil` (numbers of the same type and value are equal — e.g. floats and ratios; the same predicate as `eq`) |
| `equal` | `(equal '(1 2 (3)) '(1 2 (3)))`, `(equal "abc" "abc")` | `t`, `t` (structural equality: cons cells compared recursively by car and cdr, otherwise like `eql`) |
| `equalp` | `(equalp "ABC" "abc")` | `t` (like `equal` but strings/characters compare case-insensitively and numbers by value; arrays/hash-tables fall back to `eql`) |
| `<` | `(< 1 2)`, `(< 1 2 3)` | `t` (variadic; true when strictly increasing) |
| `>` | `(> 2 1)`, `(> 3 2 1)` | `t` (variadic) |
| `<=` | `(<= 1 1)` | `t` (variadic) |
| `>=` | `(>= 2 1)` | `t` (variadic) |
| `print` | `(print 42)` | Prints `42` with a newline |
| `prin1` | `(prin1 42)` | Like `print` but without newline |
| `princ` | `(princ "hello")` | Prints without quotes and without newline |
| `terpri` | `(terpri)` | Prints a newline only |
| `fresh-line` | `(fresh-line)` | Prints a newline only if the stream, standard output by default, is not already at the start of a line. Returns `t` when it printed one, nil otherwise |
| `princ-to-string` | `(princ-to-string '(1 "x"))` | `"(1 x)"` -- the string `princ` would print |
| `prin1-to-string` | `(prin1-to-string "abc")` | `"\"abc\""` -- the string `prin1` would print (readable form) |
| `write` | `(write "hi" :escape nil)` | Prints `hi`; each keyword binds the matching printer control variable around the one print |
| `pprint` `pprint-newline` `pprint-indent` `pprint-tab` | `(pprint-newline :fill s)` | A conditional newline, an indentation or a tab in the logical block in progress on `s`, which its layout decides at the right margin |
| `pprint-fill` `pprint-linear` `pprint-tabular` | `(pprint-fill s '(1 2 3))` | A list as a logical block, breaking after its elements as filled, linear or tabular lines |
| `copy-pprint-dispatch` `set-pprint-dispatch` `pprint-dispatch` | `(pprint-dispatch 21 table)` | The pretty-print dispatch table (real entries + lookup; the ordinary printing operators do not consult it) |
| `concatenate` | `(concatenate 'string "foo" "bar")` | `"foobar"` (`'string` / `'list` / `'vector` result families) |
| `string-upcase` | `(string-upcase "abc")` | `"ABC"` (full-Unicode, and length-preserving: `char-upcase` per character) |
| `string-downcase` | `(string-downcase "ABC")` | `"abc"` |
| `string-capitalize` | `(string-capitalize "hello world")` | `"Hello World"` (first letter of each word) |
| `nstring-upcase` `nstring-downcase` `nstring-capitalize` | `(nstring-upcase (copy-seq "abc"))` | `"ABC"` — the destructive spellings: the fold is written back into the argument (a mutable character vector is written in place on every backend; an immutable string is rebuilt on the compile paths) |
| `subseq` | `(subseq "hello" 1 3)` | `"el"` (works on strings and lists, e.g. `(subseq '(1 2 3 4) 1 3)` => `(2 3)`; the `end` argument is optional) |
| `make-string` | `(make-string 3 :initial-element #\x)` | `"xxx"` -- a fresh string of `n` copies of `:initial-element` (default space); `:element-type` is accepted and ignored |
| `make-sequence` | `(make-sequence 'list 3)` | `(nil nil nil)` -- a sequence of the result type (string types via `make-string`, `list` via `make-list`, vector types via `make-array`) |
| `replace` | `(replace (make-string 5 :initial-element #\a) "XY" :start1 1)` | `"aXYaa"` -- copy `sequence-2` into `sequence-1` (`:start1`/`:end1`/`:start2`/`:end2`); string-aware, mutates an allocated buffer in place |
| `fill` | `(fill (list 1 2 3) 7)` | `(7 7 7)` -- store one item into every element between `:start`/`:end`; destructive over a vector or list, string-aware like `replace` |
| `string=` | `(string= "abc" "abc")`, `(string= "together" "frog" :start1 1 :end1 3 :start2 2)` | `t` (case-sensitive string equality; `:start1`/`:end1`/`:start2`/`:end2` bound the compared substrings) |
| `string<` `string>` `string<=` `string>=` `string/=` | `(string< "abc" "abd")` | `2` -- case-sensitive lexicographic comparison: the mismatch index in `string1` (`end1` when equal), or nil. Same `:start1`/`:end1`/`:start2`/`:end2` keywords |
| `string-equal` | `(string-equal "ABC" "abc")` | `t` (case-insensitive) |
| `string-lessp` `string-greaterp` `string-not-greaterp` `string-not-lessp` `string-not-equal` | `(string-not-greaterp "Abcde" "abcdE")` | `5` -- the case-insensitive counterparts of `string<` `string>` `string<=` `string>=` `string/=` |
| `string-trim` | `(string-trim " " "  hi  ")` | `"hi"` (removes the bag's characters from both ends) |
| `string-left-trim` | `(string-left-trim "x" "xxhi")` | `"hi"` |
| `string-right-trim` | `(string-right-trim "x" "hixx")` | `"hi"` |
| `read-line` | `(read-line)`, `(read-line stream)` | Read one line from stdin (or from an input stream), return as string. `nil` on EOF |
| `y-or-n-p` | `(y-or-n-p "Delete ~A?" f)` | Print the optional `format` control plus `"(y or n) "` on `*query-io*`, read a LINE there, and answer `t` for `y`/`Y`, `nil` for `n`/`N`, re-asking otherwise. Lite: CL reads single characters without echo, and end of input answers `nil` |
| [`yes-or-no-p`](yes-or-no-p.md) | `(yes-or-no-p "Delete ~A?" f)` | Like `y-or-n-p`, prompting `"(yes or no) "`, for an answer that is the whole word |
| `peek-char` | `(peek-char nil s)`, `(peek-char t s)`, `(peek-char #\; s)` | The next character of a stream WITHOUT consuming it. `peek-type` `nil` skips nothing, `t` skips whitespace, a character skips up to that character; the character returned is left in the stream. At EOF, signal `end-of-file`, or return `eof-value` when `eof-error-p` is `nil` |
| `read-char-no-hang` | `(read-char-no-hang s)` | One character if one is available without waiting. On a stream handle it is `read-char`; on a [Gray stream](../../guides/gray-streams.md) instance it dispatches to `rontolisp:stream-read-char-no-hang` |
| `unread-char` | `(unread-char c s)` | Push the character just read back, so the next read returns it again; answers `nil`. One character for one stream, on a [Gray stream](../../guides/gray-streams.md) instance and on a stream handle alike |
| `open` | `(open "f.txt")`, `(open "f.txt" :output)`, `(open "f.bin" :input '(unsigned-byte 8))` | Open a file and return a stream. The direction must be the literal `:input` (default, read) or `:output` (create/truncate, write); the optional element type must be the literal `'character` (default, text) or `'(unsigned-byte 8)` (binary) |
| `close` | `(close stream)`, `(close stream :abort t)` | Close a stream opened by `open`. Returns `t`. `:abort` changes nothing |
| `probe-file` | `(probe-file "f.txt")` | The pathname with its symbolic links resolved, a directory in directory form, when the file exists; `nil` otherwise. The only file operation that does not fail on a missing path (`open` signals) |
| `truename` | `(truename "f.txt")` | The pathname with its symbolic links resolved when the file exists, an error otherwise — the signalling twin of `probe-file`, which is what makes `(ignore-errors (truename p))` a portable existence probe |
| `directory` | `(directory "src/*.lisp")` | The truenames of the files matching the pathspec, each once, sorted, each subdirectory with a trailing `/` (`:resolve-symlinks nil` keeps the matched names). A wild NAME component matches (`*` any sequence, `?` one character, `*` alone meaning "no type" as in CL); a non-wild one designates itself, so listing a directory is `"src/*.*"`, not `"src/"`. A wild DIRECTORY component walks: `*` one level, `**` the whole subtree |
| `pathname-directory` | `(pathname-directory "a/b/c.txt")` | `(:RELATIVE "a" "b")` — the directory component of a namestring as CL's list (`:absolute`/`:relative` plus one string per level), `nil` when there is none. Pure string work; nothing is read |
| `pathname-name` | `(pathname-name "d/a.b.c")` | `"a.b"` — the file-name component without its type: everything after the last `/` and before the LAST dot (a dot at position 0 belongs to the name). `nil` when the namestring names no file |
| `pathname-type` | `(pathname-type "d/a.b.c")` | `"c"` — the type (extension) without its dot, `nil` when there is none. The other half of the same split |
| `pathname-host` | `(pathname-host "d/a.txt")` | always `nil` — a flat namestring carries no host component. The designator is still validated |
| `pathname-device` | `(pathname-device #P"d/a.txt")` | always `nil`, for the same reason (and what SBCL answers on Unix) |
| `pathname-version` | `(pathname-version #P"d/a.txt")` | always `nil` — there are no file versions here |
| `wild-pathname-p` | `(wild-pathname-p "d/*.txt" :name)` | whether the pathname (or just the `:directory`/`:name`/`:type` component named) holds a `*` or `?`. `:host`/`:device`/`:version` are always `nil` |
| `enough-namestring` | `(enough-namestring "/a/b/c.lisp" "/a/")` | `"b/c.lisp"` — the shortest namestring that still names the file when merged against the defaults (`*default-pathname-defaults*` by default): the inverse of `merge-pathnames` |
| `file-namestring` `directory-namestring` `host-namestring` | `(file-namestring #P"/a/b/c.txt")` | `"c.txt"` — the string-valued components: the name-and-type half, the directory half (they concatenate back to `namestring`), and `""` for the host a rontolisp namestring does not carry |
| `translate-pathname` | `(translate-pathname "src/f.lisp" "src/*.lisp" "build/*.fasl")` | `#P"build/f.fasl"` — matches the source against the from-wildcard and substitutes what each `*`/`?` captured into the to-wildcard. A source that does not match signals |
| `translate-logical-pathname` | `(translate-logical-pathname "APP:SRC;A.LISP")` | the physical pathname the host's first matching translation names; a pathname whose prefix before `:` is no defined host is physical and answers itself |
| `logical-pathname` | `(logical-pathname "APP:SRC;")` | the pathname of a namestring under a defined logical host; anything else signals a `type-error` (no host, `SYS` included, is predefined) |
| `logical-pathname-translations` | `(setf (logical-pathname-translations "APP") '(("**;*.*.*" "/opt/app/**/*.*")))` | the host's translation list; `setf` defines the host, reading an undefined one signals a `type-error` |
| `load-logical-pathname-translations` | `(load-logical-pathname-translations "APP")` | `nil` for a defined host; an undefined one signals a `file-error` (there is no translations file to load) |
| `pathname-match-p` | `(pathname-match-p "x/y/a.lisp" "x/*/*.lisp")` | `T` — component-wise wildcard match, the rule `translate-pathname` matches by |
| `pathname` | `(pathname "d/x")` | `#P"d/x"` — the canonical constructor: a pathname unchanged, a string wrapped into the pathname it designates, anything else signals |
| `parse-namestring` | `(parse-namestring "d/a.txt")` | `#P"d/a.txt"` (and the stop position as a second value) — lite: no host parsing, the whole string is the namestring |
| `make-pathname` | `(make-pathname :name "b" :defaults "d/a.sql")` | `#P"d/b.sql"` — composes a pathname from `:directory`/`:name`/`:type`, taking every UNSUPPLIED component from `:defaults`. Component-wise, NOT a merge: a supplied component replaces the defaults' one and an explicit `nil` means "no component". A real function on all four backends; literal calls are additionally folded at compile time |
| `namestring` | `(namestring #P"/tmp/x")` | `"/tmp/x"` — the namestring a pathname carries; a string (a designator) passes through, anything else signals. `uiop:namestring` and `uiop:native-namestring` are the same function |
| `merge-pathnames` | `(merge-pathnames "zoneinfo/" "/opt/lt/")` | Fills the gaps in the first pathname from the second (both spellings accepted): an absolute directory wins, a relative one is appended, an absent one is taken from the defaults, and so are a missing name and a missing type, each on its own. `uiop:merge-pathnames*` is the same merge |
| `open-stream-p` | `(open-stream-p stream)` | `t` while the stream is open, `nil` after `close` |
| `force-output` | `(force-output stream)` | Flush an output stream (no argument = standard output). Returns nil |
| `finish-output` | `(finish-output stream)` | The same operation as `force-output` -- every write here is synchronous once flushed |
| `clear-output` | `(clear-output stream)` | Discard an output stream's unwritten buffer. Nothing is buffered that way here, so it validates the designator and returns nil; a Gray stream's `stream-clear-input` method runs |
| `clear-input` | `(clear-input stream)` | Discard an input stream's undelivered buffer. Nothing is buffered that way here, so it validates the designator and returns nil |
| `listen` | `(listen stream)` | `t` when input is immediately available without blocking; Preview 1 WASM has no such probe |
| `write-line` | `(write-line "hi" stream)`, `(write-line "hi")` | Write the string plus a newline to an output stream (or to standard output). Returns the string |
| `write-char` | `(write-char #\a stream)`, `(write-char #\a)` | Write one character to an output stream (or to standard output) and return it; on a Gray stream instance it calls `rontolisp:stream-write-char` |
| `read-byte` | `(read-byte stream)`, `(read-byte *standard-input* nil nil)` | Read one byte (0-255) from a binary input stream, or from standard input for the `t`/`nil` designator. At EOF, signal an `end-of-file` condition, or return `eof-value` when `eof-error-p` is `nil` |
| `write-byte` | `(write-byte 255 stream)`, `(write-byte 255 *standard-output*)` | Write one raw byte (0-255) to a binary output stream, or to standard output for the `t`/`nil` designator. Returns the byte |
| `read-sequence` | `(read-sequence buf stream)`, `(read-sequence buf stream :start 2 :end 4)` | Fill a vector from an input stream -- characters when the buffer is a character vector, raw little-endian elements in bulk when it is a packed float array (any rank) or packed integer vector, else bytes. Returns the fill position. `:start`/`:end` must be literal keywords |
| `write-sequence` | `(write-sequence "abcd" s :start 1 :end 3)`, `(write-sequence buf stream)` | Write a sequence to a stream and return it. A string is written as characters (like `write-string`); a packed float array / integer vector as raw little-endian elements in bulk; a vector of bytes (0-255) to a binary output stream. `:start`/`:end` must be literal keywords |
| `read` | `(read)`, `(read stream)`, `(read stream eof-error-p eof-value)` | Read one S-expression from stdin (or from an input stream), consuming exactly that datum's characters (all three backends). `eof-value` (default `nil`) on EOF |
| `read-from-string` | `(read-from-string "(+ 1 2)")`, `(read-from-string s nil :eof :start 3)` | Parse one datum from a string (all four backends), answering the stop index as the second value. Takes `eof-error-p`/`eof-value` and `:start`/`:end`/`:preserve-whitespace` |
| `parse-integer` | `(parse-integer "42")`, `(parse-integer "ff" :radix 16)`, `(parse-integer "12x" :junk-allowed t)` | Parse an integer from a string. Supports `:start`/`:end`/`:radix`/`:junk-allowed` on all backends; the stop position is the second value, observable through `multiple-value-bind`. Without `:junk-allowed`, trailing non-whitespace is an error |
| `read-delimited-list` | `(read-delimited-list #\) stream)` | Read datums up to a character, consuming it |
| `read-preserving-whitespace` | `(read-preserving-whitespace stream)` | `read`, leaving the whitespace after the datum in the stream |
| `copy-readtable` | `(copy-readtable nil)` | A copy of a readtable (`nil`: the standard one). Source reads honor `*readtable*` on every backend, run-time reads on the interpreter only ([readtables](../../guides/readtables.md)) |
| `readtablep` | `(readtablep *readtable*)` | True for a readtable |
| `readtable-case` | `(readtable-case *readtable*)` | `:upcase`, `:downcase`, `:preserve` or `:invert`; `setf`-able |
| `get-macro-character` `set-macro-character` | `(set-macro-character #\! fn)` | A character's reader macro function, and whether it is non-terminating |
| `make-dispatch-macro-character` `get-dispatch-macro-character` `set-dispatch-macro-character` | `(set-dispatch-macro-character #\# #\? fn)` | Dispatch macro characters and their sub-character functions |
| `set-syntax-from-char` | `(set-syntax-from-char #\} #\))` | Copy a character's syntax to another character |
| `char` `schar` | `(char "hello" 1)` | `#\e` -- the character at a 0-based string index (a non-string or a non-integer index signals a `type-error`) |
| `char-code` | `(char-code #\A)` | `65` -- the code point of a character |
| `char-int` | `(char-int #\A)` | `65` -- a non-negative integer encoding the character; with no implementation-defined attributes, the same value `char-code` answers |
| `code-char` | `(code-char 66)` | `#\B` -- the character with a given code point |
| `character` | `(character "a")` | `#\a` -- the character a character designator (a character, a one-character string or symbol) names |
| `char=` `char<` `char<=` `char>` `char>=` `char/=` `char-equal` | `(char< #\a #\b #\c)` | `t` (variadic comparison by code point; `char/=` = pairwise distinct, `char-equal` = case-insensitive `char=`) |
| `char-lessp` `char-greaterp` `char-not-lessp` `char-not-greaterp` `char-not-equal` | `(char-lessp #\a #\B)` | `t` (the case-INSENSITIVE ordering family) |
| `char-upcase` `char-downcase` | `(char-upcase #\a)` | `#\A` (full-Unicode case folding on every backend) |
| `characterp` | `(characterp #\a)` | `t` |
| `alpha-char-p` | `(alpha-char-p #\x)`, `(alpha-char-p #\5)` | `t`, `nil` (Unicode letters) |
| `alphanumericp` | `(alphanumericp #\x)`, `(alphanumericp #\-)` | `t`, `nil` (letter or decimal digit) |
| `graphic-char-p` `standard-char-p` | `(graphic-char-p #\Space)`, `(standard-char-p #\Newline)` | `t`, `t` (printing character / the 96 standard characters) |
| `make-load-form` | `(make-load-form obj)` | Generic function the compiler consults for a literal OBJECT in code; a method's form reconstructs it (no system method, like `print-object`) |
| `make-load-form-saving-slots` | `(make-load-form-saving-slots obj)` | The ready-made answer: the form that rebuilds the object with its current slot values, and nil for the initialization form |
| `sxhash` | `(sxhash "ab")` | Structural hash (integers/characters/strings/symbols/conses); stable within a run, not across backends |
| `sbit` | `(sbit #*0110 1)` | Bit-vector element read; `(setf (sbit v i) b)` writes |
| `bit` | `(bit #*0110 1)` | Bit-array element read; `(setf (bit v i) b)` writes |
| `bit-and` | `(bit-and #*0110 #*1100)` | `#(0 1 0 0)` -- element-wise `and` of two bit arrays of the same dimensions; an optional third argument is the result array (`nil` fresh, `t` reuses the first) |
| `bit-andc1` | `(bit-andc1 #*0110 #*1100)` | `#(1 0 0 0)` -- `(not-a and b)` |
| `bit-andc2` | `(bit-andc2 #*0110 #*1100)` | `#(0 0 1 0)` -- `(a and not-b)` |
| `bit-eqv` | `(bit-eqv #*0110 #*1100)` | `#(0 1 0 1)` -- element-wise equivalence |
| `bit-ior` | `(bit-ior #*0110 #*1100)` | `#(1 1 1 0)` -- element-wise inclusive-or |
| `bit-nand` | `(bit-nand #*0110 #*1100)` | `#(1 0 1 1)` -- element-wise `not-and` |
| `bit-nor` | `(bit-nor #*0110 #*1100)` | `#(0 0 0 1)` -- element-wise `not-or` |
| `bit-not` | `(bit-not #*0110)` | `#(1 0 0 1)` -- element-wise negation of one bit array |
| `bit-orc1` | `(bit-orc1 #*0110 #*1100)` | `#(1 1 0 1)` -- `(not-a or b)` |
| `bit-orc2` | `(bit-orc2 #*0110 #*1100)` | `#(0 1 1 1)` -- `(a or not-b)` |
| `bit-xor` | `(bit-xor #*0110 #*1100)` | `#(1 0 1 0)` -- element-wise exclusive-or |
| `both-case-p` | `(both-case-p #\a)` | True for a cased letter (`lower-case-p` or `upper-case-p`) |
| `special-operator-p` | `(special-operator-p 'if)` | `t` for the 25 ANSI special operators, `nil` for everything else |
| `macro-function` | `(macro-function 'when)` | The macro expander (real on the interpreter, a signalling stub in compiled output), `nil` for a function or special operator |
| `compiler-macro-function` | `(compiler-macro-function 'square)` | The `define-compiler-macro` expander (real on the interpreter, a signalling stub in compiled output), `nil` when the name has none; `setf` installs one |
| `compiled-function-p` | `(compiled-function-p #'car)` | True for every function |
| `function-lambda-expression` | `(function-lambda-expression #'car)` | Lite stub: `(values nil t nil)` (no source recorded) |
| `list-all-packages` | `(list-all-packages)` | Every registered package, as the keywords `find-package` answers (the compilers answer from a table baked in at compile time) |
| `find-class` | `(find-class 'c)` | The memoized (`eq`-stable) class metaobject; signals unless `errorp` is `nil` |
| `allocate-instance` | `(allocate-instance (find-class 'c))` | A fresh instance with every slot unbound; no initforms, no `initialize-instance` |
| `slot-unbound` | `(defmethod slot-unbound (class (o c) slot) ...)` | Generic function an unbound slot read calls; the method's value is the read's, the system method signals `unbound-slot` |
| `slot-missing` | `(defmethod slot-missing (class (o c) name op &optional v) ...)` | Generic function an access of an undeclared slot calls; the system method signals an error |
| `class-name` | `(class-name (class-of 42))` | The name symbol of a class metaobject |
| `copy-structure` | `(copy-structure s)` | A fresh instance of `s`'s type sharing its slot VALUES (shallow copy); the generic counterpart of the `copy-<name>` copier `defstruct` generates for one known type |
| `get` | `(get 'sym 'prop)`, `(setf (get 'sym 'prop) v)` | Symbol property lists over one program-global name-keyed store |
| `symbol-plist` | `(symbol-plist 'sym)` | The whole property list `get` indexes into, out of the same store; `setf` replaces it |
| `remprop` | `(remprop 'sym 'prop)` | Drop one property from the same store; `t` when it was there, `nil` when not |
| `lower-case-p` `upper-case-p` | `(lower-case-p #\a)`, `(upper-case-p #\A)` | `t`, `t` -- true when up/down-casing changes the character (follows the Unicode case tables) |
| `digit-char-p` | `(digit-char-p #\7)`, `(digit-char-p #\f 16)` | `7`, `15` -- the digit weight in the given radix (default 10), or nil |
| `digit-char` | `(digit-char 11 16)` | `#\B` -- the character for a weight in the radix (default 10), or nil |
| `eval` | `(eval '(+ 1 2))` | Evaluate an expression (all three backends). Returns the result |
| `compile` | `(compile nil '(lambda (x) (* x x)))` | Coerce a lambda expression to a function (null lexical environment); `(compile 'name)` answers the name and keeps its definition. Compiled programs evaluate the definition through the `eval` runtime or their precompiled definitions |
| `load` | `(load "bar.lisp")` | Read and evaluate every top-level form in a file in the global environment (all three backends). Returns `t` |
| `require` | `(require :util)`, `(require :util "lib/util.lisp")` | Load a module's file (`<name>.lisp` next to the requiring file, or the explicit path) unless already `provide`d. Returns the module name. On the compile path it must be a literal, top-level form |
| `provide` | `(provide :util)` | Mark a module as loaded so a later `require` of it is a no-op. Returns the module name. On the compile path it must be a literal, top-level form |
| `gensym` | `(gensym)`, `(gensym "tmp")` | `#:G1`, `#:tmp2` -- a fresh symbol for macro temporaries (the counter is program-wide) |
| `make-symbol` | `(make-symbol "temp")` | `#:temp` -- a fresh uninterned symbol (the gensym `#:` convention, no counter) |
| `gentemp` | `(gentemp "Q")` | `Q1` -- a fresh INTERNED symbol named prefix + a counter (CLHS-deprecated; iterate uses it) |
| `copy-symbol` | `(copy-symbol 'foo)` | `#:FOO` -- an uninterned symbol of the same name; the property-list argument is ignored, and the copy inherits `make-symbol`'s identity deviation |
| `intern` | `(intern "foo")` | The symbol `foo`, interned into the current package (`in-package` state) or the designated one and recorded in its member table; `(intern name :keyword)` builds a keyword. The second value is the status the name had before the intern (`nil` for a fresh one) |
| `find-symbol` | `(find-symbol "car")` | `car` when the package makes the name accessible (a present member, an inherited export, a standard name, a keyword), else `nil`; a package that does not exist signals a `package-error` (compilers: a computed name a pre-seeded package lacks may build a symbol there) |
| `find-package` | `(find-package :cl)` | `:cl` -- lite: the package name as a keyword (no package objects), `nil` when unknown (the compilers answer a computed designator from a table baked in at compile time) |
| `symbol-name` | `(symbol-name 'foo)` | `"FOO"` -- symbols read upcased like CL, so `(symbol-name 'car)` is `"CAR"` too |
| `symbol-package` | `(symbol-package :foo)` | `:keyword` -- the same keyword shape `find-package` returns (`:cl` for standard symbols, `t` and `nil` included, `:cl-user` otherwise, `nil` for `#:` symbols and for a symbol `unintern` removed from its home) |
| `package-name` | `(package-name (find-package :cl-user))` | `"COMMON-LISP-USER"` -- the name string of a package designator, resolved through `find-package`; an unknown designator signals |
| `package-use-list` | `(package-use-list :cl-user)` | `(:CL)` -- the packages a package uses, as `find-package` keywords; an unknown designator signals |
| `package-used-by-list` | `(package-used-by-list :cl)` | The inverse: every package whose use list names this one |
| `package-shadowing-symbols` | `(package-shadowing-symbols :cl-user)` | `nil` -- the package's shadowing symbols (the `defpackage` `:shadow` / `:shadowing-import-from` names plus what `shadow` / `shadowing-import` added), in name order; the designator is validated |
| `shadow` | `(shadow "X" :pkg)` | `t` -- make the names the package's own shadowing symbols (interning a fresh one when nothing of that name is present) |
| `shadowing-import` | `(shadowing-import 'other:x :pkg)` | `t` -- import the symbols, displacing a present symbol of the same name, and list them as shadowing |
| `unintern` | `(unintern sym :pkg)` | `t` when the symbol was present and has been removed from the package's member table (an own symbol loses its home), `nil` when it was not |
| `make-package` | `(make-package :mypkg :use '(:cl))` | Create a package at run time, answering its keyword; collisions and unknown `:use` entries signal a catchable `package-error` |
| `delete-package` | `(delete-package :mypkg)` | `t` -- drop a package; a built-in package or unknown designator signals a `package-error` |
| `rename-package` | `(rename-package :mypkg :new :nick)` | Rename a `make-package` product, replacing its nicknames; the same failures signal |
| `packagep` | `(packagep :cl)` | `t` for a designator naming a registered package, `nil` otherwise -- never signals |
| `package-nicknames` | `(package-nicknames :cl)` | `("CL")` -- the nickname strings, sorted; an unknown designator signals a `package-error` |
| `find-all-symbols` | `(find-all-symbols 'car)` | `(CAR)` -- every distinct symbol of that name accessible anywhere, spelled the way code spells it |
| `apropos-list` | `(apropos-list "CAR" :cl)` | `(CAR MAPCAR)` -- substring search (case-insensitive) over the same universe |
| `apropos` | `(apropos "CAR" :cl)` | Print each match and return no values |
| `package-error-package` | `(package-error-package c)` | The offending designator out of a `package-error` condition |
| `symbol-value` | `(symbol-value '*level*)` | The global variable's value; unbound names signal an error (lexical bindings are invisible) |
| `set` | `(set '*level* 8)`, `(setf (symbol-value '*level*) 8)` | Set the variable a computed name names, as `setq` would: its active dynamic binding, else the global (created when unbound) |
| `boundp` | `(boundp '*level*)` | `t` when the symbol names a bound global variable (t/nil/keywords are self-bound) |
| `fboundp` | `(fboundp 'car)` | `t` for functions, macros and special forms |
| `fmakunbound` | `(fmakunbound 'greet)` | `greet` -- makes the name call-time-undefined again |
| `makunbound` | `(makunbound '*level*)` | `*level*` -- its current binding loses its value: `boundp` answers `nil`, a read signals `unbound-variable` |
| `macroexpand-1` | `(macroexpand-1 '(unless c x))` | `(if c nil x)` -- expand the top-level form once (user and built-in macros) |
| `macroexpand` | `(macroexpand '(outer 41))` | The full expansion: `macroexpand-1` repeated to a fixpoint |
| `null` | `(null nil)` | `t` |
| `not` | `(not nil)` | `t` (identical to `null`) |
| `atom` | `(atom 1)` | `t` |
| `numberp` | `(numberp 42)` | `t` |
| `integerp` | `(integerp 42)` | `t` |
| `floatp` | `(floatp 3.14)` | `t` |
| `rationalp` | `(rationalp 1/2)` | `t` (integers and ratios) |
| `numerator` | `(numerator 3/4)` | `3` (an integer is its own numerator) |
| `denominator` | `(denominator 3/4)` | `4` (`1` for integers) |
| `rational` | `(rational 1.5)` | `3/2` -- the exact binary value of a float; integers and ratios unchanged |
| `rationalize` | `(rationalize 0.1)` | `1/10` -- the simplest rational within half a ulp; integers and ratios unchanged |
| `symbolp` | `(symbolp 'foo)` | `t` |
| `stringp` | `(stringp "hello")` | `t` |
| `arrayp` | `(arrayp "abc")` | `T` -- a string is an array in CL, like `vectorp` |
| `simple-string-p` | `(simple-string-p "hello")` | `t` -- no fill pointer, not adjustable, not displaced |
| `simple-vector-p` | `(simple-vector-p (vector 1 2))` | `t` -- rank 1, element type `t`, no fill pointer, not adjustable, not displaced |
| `bit-vector-p` | `(bit-vector-p #*0110)` | `t` -- a rank-1 array stamped with the remembered element type `bit` (`:element-type 'bit`) |
| `simple-bit-vector-p` | `(simple-bit-vector-p #*0110)` | `t` -- like `bit-vector-p`, plus no fill pointer, not adjustable, not displaced |
| `listp` | `(listp '(1 2))` | `t` |
| `consp` | `(consp '(1 2))` | `t` |
| `keywordp` | `(keywordp :foo)` | `t` |
| `constantp` | `(constantp 5)`, `(constantp 'x)` | `t`, `nil` -- true for self-evaluating objects (numbers, strings, characters, keywords, `t`/`nil`), `(quote x)` forms and constant-variable names (lite); an optional environment argument is accepted and ignored |
| `streamp` | `(streamp s)` | `t` if `s` is a stream, else `nil` (a stream is a self-describing value, so an integer is not one; also backs the `stream`, `file-stream` and `string-stream` type specifiers) |
| `cons` | `(cons 1 2)` | `(1 . 2)` |
| `car` | `(car (cons 1 2))` | `1` (`(car nil)` is `nil`) |
| `cdr` | `(cdr (cons 1 2))` | `2` (`(cdr nil)` is `nil`) |
| `caar`..`cddddr` | `(cadr '(1 2 3))` | `2` (compositions of `car`/`cdr`, 2-4 levels) |
| `first` | `(first '(1 2 3))` | `1` (same as `car`) |
| `rest` | `(rest '(1 2 3))` | `(2 3)` (same as `cdr`) |
| `nth` | `(nth 1 '(1 2 3))` | `2` (0-based indexing) |
| `second` `third` `fourth` `fifth` `sixth` `seventh` `eighth` `ninth` `tenth` | `(second '(1 2 3))` | `2` |
| `list` | `(list 1 2 3)` | `(1 2 3)` |
| `nthcdr` | `(nthcdr 2 '(1 2 3))` | `(3)` (skip first n elements) |
| `ldiff` | `(ldiff '(1 2 3) '(3))` | `(1 2)` (fresh copy of the elements before the given tail; the whole list if it is not a tail) |
| `length` | `(length '(1 2 3))`, `(length "abc")`, `(length #(1 2 3))` | `3`, `3`, `3` (lists, strings and vectors; `0` for nil; any other value signals a `type-error`) |
| `reverse` | `(reverse '(1 2 3))` | `(3 2 1)` |
| `member` | `(member 2 '(1 2 3))` | `(2 3)` (tail whose car is `eql` to the item, or nil; optional `:test`/`:key` keywords, e.g. `(member '(a d) '((a b) (a d)) :test 'equal)` -> `((a d))`) |
| `find` | `(find 2 '(1 2 3))` | `2` (first element `eql` to the item, or nil; optional `:test`/`:key` keywords) |
| `find-if` | `(find-if #'evenp '(1 3 6 7))` | `6` (first element satisfying the predicate, or nil) |
| `find-if-not` | `(find-if-not #'evenp '(2 4 5 6))` | `5` (first element failing the predicate, or nil) |
| `member-if` | `(member-if #'oddp '(2 4 5 6))` | `(5 6)` (tail starting at the first element satisfying the predicate, or nil; optional `:key`) |
| `member-if-not` | `(member-if-not #'numberp '(1 2 a b))` | `(a b)` (tail starting at the first element FAILING the predicate, or nil; optional `:key`) |
| `position` | `(position 3 '(1 2 3))` | `2` (0-based index of the first element `eql` to the item, or nil; optional `:test`/`:key` keywords) |
| `position-if` | `(position-if #'evenp '(1 3 6 7))` | `2` (0-based index of the first element satisfying the predicate, or nil) |
| `count` | `(count 2 '(1 2 3 2 2))` | `3` (number of elements `eql` to the item; optional `:test`/`:key` keywords) |
| `count-if` | `(count-if #'evenp '(1 2 3 4))` | `2` (number of elements satisfying the predicate) |
| `count-if-not` | `(count-if-not #'evenp '(1 2 3 4 5))` | `3` (number of elements FAILING the predicate; `:key`/`:start`/`:end`/`:from-end`) |
| `assoc` | `(assoc 'b '((a . 1) (b . 2)))` | `(b . 2)` (first pair whose car matches the key, or nil; `eql` compare by default, optional `:test`/`:key` keywords, e.g. `(assoc "b" '(("a" . 1) ("b" . 2)) :test #'equal)`) |
| `assoc-if` | `(assoc-if #'oddp '((2 a) (3 b)))` | `(3 b)` (first pair whose car satisfies the predicate, or nil; optional `:key`) |
| `assoc-if-not` | `(assoc-if-not #'numberp '((1 . a) (b . c)))` | `(b . c)` (first pair whose car FAILS the predicate, or nil; optional `:key`) |
| `getf` | `(getf '(:a 1 :b 2) :b)` | `2` (value following the indicator in a property list, or nil; the partner of `remf`. Two arguments only: no `&optional default`) |
| `get-properties` | `(get-properties '(a 1 b 2) '(b))` | `b`, `2`, `(b 2)` -- three values: the first indicator of the list that is present, its value, and the tail of the plist starting there (all nil on a miss) |
| `last` | `(last '(1 2 3))`, `(last '(1 2 3) 2)` | `(3)`, `(2 3)` (last cons cell, or the last `n` conses; nil for an empty list) |
| `butlast` | `(butlast '(1 2 3))`, `(butlast '(1 2 3 4) 2)` | `(1 2)`, `(1 2)` (copy without the last `n` conses, one by default; nil when the count reaches the length) |
| `nbutlast` | `(nbutlast (list 1 2 3 4) 2)` | `(1 2)` (destructive `butlast`: cuts the argument's own spine with an `rplacd` and returns it) |
| `list-length` | `(list-length '(a b c))` | `3` (length of a proper list, nil for a CIRCULAR one, `type-error` for a dotted or non-list argument) |
| `tailp` | `(tailp 'e '(a b . e))` | `t` (whether the object is one of the list's tails -- `eq` against each cons, `eql` against the terminating atom) |
| `remove` | `(remove 2 '(1 2 3 2))` | `(1 3)` (new list without items `eql` to the given one; optional `:test`/`:key` keywords) |
| `remove-if` | `(remove-if #'evenp '(1 2 3 4))` | `(1 3)` (new list without items satisfying the predicate) |
| `remove-if-not` | `(remove-if-not #'evenp '(1 2 3 4))` | `(2 4)` (new list keeping only items satisfying the predicate) |
| `remove-duplicates` | `(remove-duplicates '(1 2 1 3))` | `(2 1 3)` (copy with duplicate elements removed, keeping the last occurrence; `eql` compare by default, optional `:test`/`:test-not`/`:key` keywords, `:start`/`:end` bound the elements considered, `:from-end t` keeps the first occurrence) |
| `delete-duplicates` | `(delete-duplicates '(1 2 1 3) :from-end t)` | `(1 2 3)` (`remove-duplicates`' would-be-destructive twin, same rendering and keywords — the standard requires using the result) |
| `delete` | `(delete 2 '(1 2 3 2))` | `(1 3)` (destructive `remove`: splices out matching cells in place; optional `:test`/`:key` keywords; use the return value since the head may change) |
| `delete-if` | `(delete-if #'evenp '(1 2 3 4))` | `(1 3)` (destructive `remove-if`) |
| `delete-if-not` | `(delete-if-not #'evenp '(1 2 3 4))` | `(2 4)` (destructive `remove-if-not`) |
| `subst` | `(subst 'x 'a '(a (b a) c))` | `(x (b x) c)` (non-destructive tree substitution; optional `:test`/`:test-not`/`:key` keywords) |
| `subst-if` | `(subst-if 0 #'numberp '(1 (2 x) 3))` | `(0 (0 x) 0)` (`subst` matching by PREDICATE instead of by item; optional `:key`) |
| `subst-if-not` | `(subst-if-not 0 #'listp '(1 (2)))` | `(0 (0))` (the complement of `subst-if`) |
| `nsubst` / `nsubst-if` / `nsubst-if-not` | `(nsubst 'x 'a (list 'a 'b))` | `(x b)` (the destructive spellings; CLHS lets them answer the non-destructive result, and these do -- unchanged subtrees are shared either way) |
| `search` | `(search "bc" "abcd")` | `1` (position of one sequence inside another, or nil; `:start1`/`:end1`/`:start2`/`:end2`/`:test`/`:key`/`:from-end`) |
| `mismatch` | `(mismatch "apple" "apricot")` | `2` -- the index into the first sequence where the two differ, or nil; same keywords as `search` |
| `tree-equal` | `(tree-equal '(1 (2 3)) '(1 (2 3)))` | `t` (same tree shape with leaves matching under `:test` (default `eql`) or `:test-not`) |
| `substitute` | `(substitute 0 2 '(1 2 3 2))` | `(1 0 3 0)` (copy with every element `eql` to the old item replaced by the new one; optional `:test`/`:key` keywords) |
| `nsubstitute` | `(nsubstitute 0 2 '(1 2 3 2))` | `(1 0 3 0)` (destructive `substitute`: rewrites matching cars in place; optional `:test`/`:key` keywords) |
| `substitute-if` | `(substitute-if 0 #'oddp '(1 2 3))` | `(0 2 0)` (copy with every element satisfying the predicate replaced; optional `:key`, no `:test`) |
| `substitute-if-not` | `(substitute-if-not 0 #'oddp '(1 2 3))` | `(1 0 3)` (the complement of `substitute-if`) |
| `nsubstitute-if` | `(nsubstitute-if 0 #'oddp (list 1 2 3))` | `(0 2 0)` (destructive `substitute-if`; lists only) |
| `nsubstitute-if-not` | `(nsubstitute-if-not 0 #'oddp (list 1 2 3))` | `(1 0 3)` (destructive `substitute-if-not`; lists only) |
| `get-setf-expansion` | `(get-setf-expansion 'x)` | the five setf-expansion values, consumed with `multiple-value-bind` (lite: fewer kinds of place at run time) |
| `nconc` | `(nconc (list 1 2) (list 3 4) (list 5))` | `(1 2 3 4 5)` (destructively concatenate any number of lists; returns the first non-`nil` argument) |
| `copy-list` | `(copy-list '(1 2 3))` | `(1 2 3)` (shallow copy of a list) |
| `copy-tree` | `(copy-tree '(1 (2 3)))` | `(1 (2 3))` (deep copy of a cons tree) |
| `sublis` | `(sublis '((a . 1)) '(a b))` | `(1 B)` (fresh tree with every subtree matching an alist key replaced; `:key`/`:test`/`:test-not`) |
| `nsublis` | `(nsublis '((a . 1)) '(a b))` | `(1 B)` (the destructive spelling of `sublis`; see `nsubst`) |
| `nreverse` | `(nreverse '(1 2 3))` | `(3 2 1)` (destructively reverse a list by rewiring each `cdr`; use the return value) |
| `make-list` | `(make-list 3 :initial-element 0)` | `(0 0 0)` (list of n cells sharing the one element value; `nil` by default) |
| `union` | `(union '(1 2 3) '(2 3 4))` | `(4 1 2 3)` (set union, `eql` compare by default, optional `:test`/`:key` keywords; result order unspecified) |
| `intersection` | `(intersection '(1 2 3) '(2 3 4))` | `(3 2)` (set intersection, `eql` compare by default, optional `:test`/`:key` keywords; result order unspecified) |
| `set-difference` | `(set-difference '(1 2 3) '(2))` | `(3 1)` (elements of the first list not in the second, `eql` compare by default, optional `:test`/`:key` keywords; result order unspecified) |
| `set-exclusive-or` | `(set-exclusive-or '(1 2 3) '(2 3 4))` | `(1 4)` (symmetric difference: the elements of either list with no match in the other; optional `:test`/`:test-not`/`:key` keywords; result order unspecified) |
| `adjoin` | `(adjoin 1 '(2 3))` | `(1 2 3)` (prepend the item unless already a member; `eql` compare by default, optional `:test`/`:key` keywords) |
| `subsetp` | `(subsetp '(1 2) '(1 2 3))` | `T` (true when every element of the first list is a member of the second; `eql` compare by default, optional `:test`/`:key` keywords) |
| `nunion` / `nintersection` / `nset-difference` / `nset-exclusive-or` | `(nunion (list 1 2) (list 2 3))` | `(3 1 2)` (the destructive spellings of the four set operations; CLHS lets them answer the non-destructive result, and these do -- the arguments are never modified) |
| `list*` | `(list* 1 2 '(3 4))`, `(list* 1 2 3)` | `(1 2 3 4)`, `(1 2 . 3)` (cons the leading arguments onto the last one as the tail) |
| `acons` | `(acons 'a 1 nil)` | `((a . 1))` (prepend a `(key . value)` pair to an alist) |
| `endp` | `(endp nil)`, `(endp '(1))` | `t`, `nil` (end-of-list test; any other value signals a `type-error`) |
| `elt` | `(elt '(a b c) 1)` | `b` (0-based element access into a list, string or vector; an index outside it is a `type-error`) |
| `rassoc` | `(rassoc 2 '((a . 1) (b . 2)))` | `(b . 2)` (first pair whose cdr matches the value, or nil; `eql` compare by default, optional `:test`/`:key` keywords) |
| `rassoc-if` | `(rassoc-if #'oddp '((a . 2) (b . 3)))` | `(b . 3)` (first pair whose cdr satisfies the predicate, or nil; optional `:key`) |
| `rassoc-if-not` | `(rassoc-if-not #'numberp '((a . 1) (b . c)))` | `(b . c)` (first pair whose cdr FAILS the predicate, or nil; optional `:key`) |
| `pairlis` | `(pairlis '(a b) '(1 2))` | `((a . 1) (b . 2))` (pair up a list of keys and a list of values into an alist; an optional third argument is appended as the tail) |
| `copy-alist` | `(copy-alist '((a . 1)))` | `((a . 1))` (copy an alist's spine and its pair cells; the keys and values themselves are shared) |
| `revappend` | `(revappend '(1 2 3) '(4 5))` | `(3 2 1 4 5)` (reverse the first list and append the second) |
| `nreconc` | `(nreconc '(1 2 3) '(4 5))` | `(3 2 1 4 5)` (destructive `revappend`: expands to `(nconc (nreverse x) y)`, reusing the cons cells of the first list) |
| `maplist` | `(maplist #'identity '(1 2 3))` | `((1 2 3) (2 3) (3))` (apply to successive tails, collect results; takes any number of lists, stopping at the shortest) |
| `mapcon` | `(mapcon (lambda (x) (list (car x))) '(1 2 3))` | `(1 2 3)` (apply to successive tails, concatenate the result lists; takes any number of lists) |
| `mapl` | `(mapl #'identity '(1 2 3))` | `(1 2 3)` (apply to successive tails for effect, return the first list; takes any number of lists) |
| `sort` | `(sort '(3 1 2) #'<)` | `(1 2 3)` (destructively sort a list with a comparison predicate; not stable) |
| `merge` | `(merge 'list (list 1 3) (list 2 4) #'<)` | `(1 2 3 4)` (one sorted sequence from two, stable; the result type is built by `coerce`, so `list`/`vector`/`string`; non-destructive) |
| `rplaca` | `(rplaca x val)` | Destructively replace car of cons cell, return the cell |
| `rplacd` | `(rplacd x val)` | Destructively replace cdr of cons cell, return the cell |
| `1+` | `(1+ 41)` | `42` (same as `(+ x 1)`) |
| `1-` | `(1- 43)` | `42` (same as `(- x 1)`) |
| `zerop` | `(zerop 0)` | `t` |
| `plusp` | `(plusp 3)` | `t` |
| `minusp` | `(minusp -3)` | `t` |
| `evenp` | `(evenp 4)` | `t` |
| `oddp` | `(oddp 3)` | `t` |
| `abs` | `(abs -5)`, `(abs -3.14)` | `5`, `3.14` |
| `min` | `(min 3 5)`, `(min 5 2 8 1)` | `3`, `1` (variadic) |
| `max` | `(max 3 5)`, `(max 5 2 8 1)` | `5`, `8` (variadic) |
| `float` | `(float 42)` | `42.0` (convert to double) |
| `truncate` | `(truncate 3.7)`, `(truncate -7 2)` | `3`, `-3` (toward zero; with a divisor, the quotient of the division -- the remainder is observable through `multiple-value-bind`) |
| `floor` | `(floor 3.7)`, `(floor 7 2)` | `3`, `3` (toward negative infinity; with a divisor, the quotient of the division -- the remainder is observable through `multiple-value-bind`) |
| `ceiling` | `(ceiling 3.2)`, `(ceiling 7 2)` | `4`, `4` (toward positive infinity; with a divisor, the quotient of the division) |
| `round` | `(round 3.5)`, `(round 2.5)` | `4`, `2` (banker's rounding; an optional divisor rounds the quotient of the division) |
| `ffloor` | `(ffloor 7 2)` | `3.0` (like `floor`, but the primary value is always a float; the remainder is the same one `floor` answers) |
| `fceiling` | `(fceiling 7 2)` | `4.0` (like `ceiling`, but the primary value is always a float) |
| `ftruncate` | `(ftruncate -7 2)` | `-3.0` (like `truncate`, but the primary value is always a float) |
| `fround` | `(fround 7 2)` | `4.0` (like `round`, but the primary value is always a float) |
| `sqrt` | `(sqrt 16)`, `(sqrt 2)` | `4.0`, `1.4142135623730951` (always a float) |
| `isqrt` | `(isqrt 17)` | `4` (integer square root, floor of the real root) |
| `expt` | `(expt 2 10)`, `(expt 2.0 3)` | `1024`, `8.0` |
| `random` | `(random 100)`, `(random 1.0)` | a value in `[0, 100)` / `[0.0, 1.0)` (the result type follows the limit; `(random 1)` is always `0`). every backend draws from a generator inside the program (`ThreadLocalRandom` on the interpreter and JVM, a built-in generator on WASM), seeded once per run from the host's entropy where there is a host — WASI `random_get` in Preview 1 mode, `wasi:random@0.3.0` in `--component` mode — so the sequence differs each run |
| `make-random-state` | `(make-random-state t)` | a fresh random-state: newly seeded for `t`, else a copy of the given state (by default `*random-state*`), which repeats its draws. `random` takes a state as its second argument |
| `random-state-p` | `(random-state-p *random-state*)` | True for a random-state |
| `get-universal-time` | `(get-universal-time)` | seconds since 1900-01-01 GMT, as an integer on every backend (WASM reads the real host clock in Preview 1, `wasi:clocks@0.3.0` in `--component` mode) |
| `encode-universal-time` | `(encode-universal-time 0 0 0 1 1 1970 0)` | `2208988800` -- decoded components to universal time; a missing time zone is the local zone, daylight saving time included |
| `decode-universal-time` | `(decode-universal-time 2208988800 0)` | the nine decoded values (second, minute, hour, date, month, year, day-of-week, daylight-p, zone); without a zone, in the local zone |
| `get-decoded-time` | `(get-decoded-time)` | the current time as the nine decoded values in the local zone |
| `get-internal-real-time` | `(get-internal-real-time)` | elapsed real time in milliseconds (integer on every backend) |
| `get-internal-run-time` | `(get-internal-run-time)` | consumed run time in milliseconds (integer on every backend) |
| `sleep` | `(sleep 0.5)` | block for a non-negative number of seconds and return `nil` (no CPU spent on any backend; `--no-wasi` signals) |
| `lisp-implementation-type` `lisp-implementation-version` `software-type` `software-version` `machine-type` `machine-version` `machine-instance` `short-site-name` `long-site-name` | `(lisp-implementation-type)` | `"rontolisp"` — the environment enquiry constants: the version is the build's, `software-type` is `"Unix"`, `machine-type` is the ABI targeted (`"JVM"` / `"WASM32"`), and everything rontolisp cannot know is `nil` |
| `user-homedir-pathname` | `(user-homedir-pathname)` | The `HOME` directory as a DIRECTORY pathname (trailing separator), or `#P"/"` when the variable is unset |
| `invoke-debugger` | `(invoke-debugger c)` | Signals the condition and never returns -- no backend has a debugger to enter |
| `compile-file` `compile-file-pathname` | `(compile-file "x.lisp")` | Exist and signal: a rontolisp program is compiled whole (no fasl, no pathname naming one) |
| [`room`](room.md) | `(room)` | Print one line of memory information to `*standard-output*` and return `nil` |
| [`disassemble`](disassemble.md) | `(disassemble 'car)` | Check the function designator, print a placeholder line to `*standard-output*`, return `nil` |
| `exp` | `(exp 0)` | `1.0` (fdlibm on every backend: `StrictMath.exp` on the interpreter/JVM, the same algorithm on WASM) |
| `log` | `(log 1)` | `0.0` (natural log; fdlibm on every backend) |
| `sin` `cos` `tan` | `(sin 0)`, `(cos 0)` | `0.0`, `1.0` (fdlibm on every backend) |
| `asin` `acos` `atan` | `(atan 0)` | `0.0` (all backends, fdlibm on each) |
| `sinh` `cosh` `tanh` | `(tanh 0)` | `0.0` (all backends -- WASM derives all three from its software `exp`) |
| `asinh` `acosh` `atanh` | `(asinh 0)`, `(acosh 1)`, `(atanh 0)` | `0.0` (inverse hyperbolics; a real argument outside the domain crosses into the plane; the same bits on every backend) |
| `cis` | `(cis 0)` | `#C(1.0 0.0)` (the unit-circle point; always answers a complex) |
| `gcd` | `(gcd 12 18)`, `(gcd 24 36 60)` | `6`, `12` (variadic; greatest common divisor, `(gcd)` is `0`) |
| `lcm` | `(lcm 4 6)`, `(lcm 2 3 4)` | `12`, `12` (variadic; least common multiple; `0` if any argument is `0`, `(lcm)` is `1`) |
| `signum` | `(signum -5)`, `(signum 3.5)` | `-1`, `1.0` (sign, preserving integer/float type) |
| `complex` | `(complex 1 2)`, `(complex 1 0)` | `#C(1 2)`, `1` (a rational zero imaginary part demotes to the real; a float zero stays complex) |
| `complexp` | `(complexp #c(1 2))` | `t` |
| `realp` | `(realp 1/2)`, `(realp #c(1 2))` | `t`, `nil` (integers, ratios and floats are real; complexes are not) |
| `realpart` | `(realpart #c(1 2))` | `1` (a real answers itself) |
| `imagpart` | `(imagpart #c(1 2))`, `(imagpart 5.5)` | `2`, `0.0` (a real answers zero, float zero for a float) |
| `conjugate` | `(conjugate #c(1 2))` | `#C(1 -2)` (a real answers itself) |
| `phase` | `(phase 5)`, `(phase -5)` | `0.0`, pi (the angle in the complex plane, always a float) |
| `upgraded-complex-part-type` | `(upgraded-complex-part-type 'integer)` | `INTEGER` (a subtype of `real` answers itself) |
| `logand` | `(logand 12 10)`, `(logand 12 10 6)` | `8`, `0` (variadic bitwise AND; `(logand)` is `-1`) |
| `logior` | `(logior 12 10)`, `(logior 1 2 4 8)` | `14`, `15` (variadic bitwise inclusive OR; `(logior)` is `0`) |
| `logxor` | `(logxor 12 10)` | `6` (variadic bitwise exclusive OR; `(logxor)` is `0`) |
| `lognot` | `(lognot 5)` | `-6` (bitwise NOT, i.e. ones' complement) |
| `logandc1` | `(logandc1 12 10)` | `2` (AND of the complement of the first argument with the second) |
| `logandc2` | `(logandc2 12 10)` | `4` (AND of the first argument with the complement of the second) |
| `logorc1` | `(logorc1 12 10)` | `-5` (OR of the complement of the first argument with the second) |
| `logorc2` | `(logorc2 12 10)` | `-3` (OR of the first argument with the complement of the second) |
| `lognand` | `(lognand 12 10)` | `-9` (NAND of the two arguments; `(lognot (logand a b))`) |
| `lognor` | `(lognor 12 10)` | `-15` (NOR of the two arguments; `(lognot (logior a b))`) |
| `logeqv` | `(logeqv 12 10)`, `(logeqv)`, `(logeqv 27 22 53)` | `-7`, `-1`, `56` (variadic bitwise equivalence, folded left) |
| `ash` | `(ash 1 4)`, `(ash 255 -4)` | `16`, `15` (arithmetic shift: left for a non-negative count, right otherwise) |
| `logtest` | `(logtest 1 3)`, `(logtest 1 2)` | `T`, `NIL` (any bits set in common; `(not (zerop (logand a b)))`) |
| `logcount` | `(logcount 7)`, `(logcount -1)` | `3`, `0` (1 bits of a non-negative, 0 bits of a negative) |
| `boole` | `(boole boole-and 12 10)`, `(boole boole-orc1 12 10)` | `8`, `-5` (the bit operation a `boole-*` constant names) |
| `funcall` | `(funcall #'+ 3 4)` | Apply a function to args. Accepts a function value (`#'f`, a lambda) or a symbol naming a function (`(funcall 'car ...)`) |
| `mapcar` | `(mapcar #'car '((1 2) (3 4)))` | Apply a function to each element, return new list |
| `map` | `(map 'list #'+ '(1 2 3) '(10 20 30))` | `(11 22 33)` (map over sequences -- list/string -- up to the shortest, building a `'list`/`'string` result, or nil for effect) |
| `mapc` | `(mapc #'print '(1 2 3))` | Apply a function to each element for effect, return the first list; takes any number of lists, stopping at the shortest |
| `mapcan` | `(mapcan (lambda (x) (list x x)) '(1 2))` | `(1 1 2 2)` (apply a function and concatenate the result lists; takes any number of lists, and uses non-destructive `append`) |
| `apply` | `(apply #'+ 1 2 '(3 4))` | `10` (apply a function to the leading args plus the spread final list) |
| `values` | `(values 1 2 3)`, `(multiple-value-list (values 1 2 3))` | `1`, `(1 2 3)` -- an ordinary context keeps the primary value only; `multiple-value-bind`/`-list`/`-call`/`nth-value` receive all values of a literal `(values ...)` call, the multi-value built-ins (`floor` family, `gethash`, `parse-integer`, `values-list`) and a user function returning `(values ...)` |
| `reduce` | `(reduce #'+ '(1 2 3) :initial-value 0)` | Left fold: `(f (f (f init a) b) c)`. Plain form `(reduce f list)` uses the first element as init; the `:initial-value` keyword (literal) supplies an explicit seed |
| `every` | `(every #'evenp '(2 4 6))`, `(every #'< '(1 2) '(3 4))` | `t` if the predicate is non-nil for every element (tuple), else `nil`; any number of sequences, stopping at the shortest |
| `some` | `(some #'oddp '(2 4 5))`, `(some #'> '(1 5) '(3 4))` | The first non-nil predicate result, or `nil` if every element (tuple) fails; any number of sequences |
| `notany` | `(notany #'evenp '(1 3 5))` | `t` if the predicate is nil for every element (tuple), else `nil` (the complement of `some`) |
| `notevery` | `(notevery #'evenp '(2 4 5))` | `t` if the predicate is nil for some element (tuple), else `nil` (the complement of `every`) |
| `symbol-function` | `(symbol-function 'car)` | Return the function named by a symbol (a runtime-computed symbol resolves late to the same function value) |
| `identity` | `(identity 42)` | `42` (return the argument unchanged) |
| `constantly` | `(mapcar (constantly 7) '(a b c))` | `(7 7 7)` (a function of any arguments answering one fixed value) |
| `make-hash-table` | `(make-hash-table)`, `(make-hash-table :test 'equal)` | Create an empty hash table. `:test` is `eql` (the default), `eq`, `equal` or `equalp`; `:size`, `:rehash-size` and `:rehash-threshold` are ignored, any other keyword is a `program-error` |
| `gethash` | `(gethash key table)`, `(gethash key table default)` | Return the value stored under `key`, or `default` (nil if omitted) when absent |
| `(setf (gethash key table) v)` | `(setf (gethash "a" h) 1)` | Store `v` under `key`; works with `incf`/`decf`/`push` on the place |
| `remhash` | `(remhash key table)` | Remove the entry for `key`; returns `t` if one was removed, else `nil` |
| `clrhash` | `(clrhash table)` | Remove all entries; returns the table |
| `hash-table-count` | `(hash-table-count table)` | The number of entries |
| `hash-table-test` | `(hash-table-test table)` | The test lookup implements: `EQL` (the default) or `EQ` for an identity table, `EQUAL`, or `EQUALP` for a folding table |
| `hash-table-size` | `(hash-table-size table)` | The entry count (a rontolisp table has no separate capacity) |
| `hash-table-rehash-size` | `(hash-table-rehash-size table)` | The standard default `1.5` (growth belongs to the host map) |
| `hash-table-rehash-threshold` | `(hash-table-rehash-threshold table)` | The standard default `1.0` |
| `hash-table-p` | `(hash-table-p x)` | `t` if `x` is a hash table, else `nil` |
| `maphash` | `(maphash (lambda (k v) ...) table)` | Call the function on each key/value pair for effect; returns nil |
| `make-array` | `(make-array 5 :initial-element 0)`, `(make-array (list 2 3))` | Create an array of any rank; `:initial-element` sets every cell (nil if omitted). `:element-type` may be computed |
| `aref` | `(aref a i)`, `(aref a i j)` | Return the element at the given subscripts |
| `(setf (aref a i j) v)` | `(setf (aref a 0 0) 1)` | Store `v` at the subscripts; works with `incf`/`decf`/`push` on the place |
| `vector` | `(vector 1 2 3)` | `#(1 2 3)` (a fresh rank-1 array of the arguments) |
| `svref` | `(svref (vector 10 20 30) 1)` | `20` (vector element access; also a `setf` place) |
| `array-dimensions` | `(array-dimensions (make-array (list 2 3)))` | `(2 3)` (the dimension sizes as a list) |
| `array-dimension` | `(array-dimension (make-array (list 2 3)) 1)` | `3` (the size of one axis, 0-based) |
| `array-rank` | `(array-rank (vector 1 2))` | `1` (`2` for a rank-2 array, and so on) |
| `array-total-size` | `(array-total-size (make-array (list 2 3)))` | `6` (the total element count) |
| `row-major-aref` | `(row-major-aref (make-array (list 2 3)) 4)` | The element at a flat row-major index, independent of rank; also a `setf` place |
| `array-row-major-index` | `(array-row-major-index (make-array (list 2 3)) 1 1)` | `4` (the flat row-major index of the subscripts) |
| `array-in-bounds-p` | `(array-in-bounds-p (make-array (list 2 3)) 1 2)` | `t` -- the bounds check without signaling (`nil` for a non-array, a rank mismatch, or any out-of-range subscript) |
| `coerce` | `(coerce '(1 2 3) 'vector)`, `(coerce "ab" 'list)` | `#(1 2 3)`, `(#\a #\b)`; the `'list`/`'vector`/`'string` and float families, `t`, and a computed result type |
| `fill-pointer` | `(fill-pointer v)` | The fill pointer of a `:fill-pointer` vector (its effective length); also a `setf` place |
| `array-has-fill-pointer-p` | `(array-has-fill-pointer-p a)` | `t` if the array has a fill pointer, else `nil` |
| `adjustable-array-p` | `(adjustable-array-p a)` | `t` if the array was created `:adjustable`, else `nil` |
| `array-element-type` | `(array-element-type a)` | The upgraded element type; `t` when there is nothing to upgrade to |
| `upgraded-array-element-type` | `(upgraded-array-element-type 'bit)` | The element type of an array made with that `:element-type` |
| `vector-push` | `(vector-push x v)` | Store `x` at the fill pointer and return the index, or `nil` when full |
| `vector-pop` | `(vector-pop v)` | Decrement the fill pointer and return the element it passed |
| `vector-push-extend` | `(vector-push-extend x v &optional ext)` | Like `vector-push` but grows the vector when full |
| `subtypep` | `(subtypep 'integer 'number)` | `t` -- the built-in type lattice plus `defclass`/condition hierarchies; the second value tells whether the first is a decision; the compilers fold literal specifiers at compile time |
| `mask-field` | `(mask-field (byte 4 4) 255)` | `240` -- the `ldb` field left in its original position |
| `deposit-field` | `(deposit-field 0 (byte 4 0) 255)`, `(deposit-field 5 (byte 4 4) 0)` | `240`, `0` -- replace the byte field with `newbyte`'s bits at that field (unlike `dpb`'s low bits) |
| `ldb-test` | `(ldb-test (byte 4 4) 255)`, `(ldb-test (byte 4 4) 15)` | `T`, `NIL` -- whether any bit of the byte field is set |
| `scale-float` | `(scale-float 1.5 3)` | `12.0` -- `float × 2^n` with IEEE semantics |
| `float-radix` | `(float-radix 1.0)` | `2` -- the radix of the float representation (always binary) |
| `float-sign` | `(float-sign -2.5)`, `(float-sign -2.5 3.0)` | `-1.0`, `-3.0` -- the sign as a float (negative zero answers `-1.0`), or the second float's magnitude with the first's sign |
| `float-digits` | `(float-digits 1.5)`, `(float-digits 0.0)` | `53`, `53` -- radix-2 digits of the representation (53 for every double) |
| `float-precision` | `(float-precision 1.5)`, `(float-precision 0.0)` | `53`, `0` -- significant radix-2 digits (53 for every normal double, fewer for a subnormal) |
| `decode-float` | `(decode-float 6.5)` | `0.8125`, `3`, `1.0` -- significand in [1/2, 1), binary exponent, sign |
| `integer-decode-float` | `(integer-decode-float 6.5)` | `7318349394477056`, `-50`, `1` -- integer significand, binary exponent, integer sign |
| `char-name` | `(char-name #\Space)` | `"Space"` -- `nil` for graphic characters |
| `name-char` | `(name-char "space")` | `#\Space` -- the inverse of `char-name`, compared with `string-equal`; `nil` for a string naming no character |
| `fdefinition` | `(fdefinition 'car)` | the function value, like `symbol-function` |
| `use-package` | `(use-package :mypkg)` | add packages to a package's use list, so their external symbols are visible unqualified (a literal top-level call is a compile-time directive) |
| `unuse-package` | `(unuse-package :mypkg)` | the inverse of `use-package`: the packages leave the use list, so their external symbols stop being visible unqualified |
| `export` | `(export '(run))` | make symbols external in a package (a literal top-level call is a compile-time directive) |
| `unexport` | `(unexport 'run)` | the inverse of `export`: the symbol stays present but is no longer visible unqualified |
| `import` | `(import 'other:sym)` | make another package's symbol accessible unqualified -- the runtime form of `:import-from` (a literal top-level call is a compile-time directive) |
| `file-position` | `(file-position s)` | the position of a file stream (elements of a binary one, bytes of a character one) or of a string stream (characters), or the reposition when a second argument is given; `nil` for any stream whose position cannot be determined |
| `file-length` | `(file-length s)` | the byte length of the file a file stream is open on; `nil` for any other stream |
| `file-write-date` | `(file-write-date "x.txt")` | the file's modification time as a universal time; `nil` when it cannot be determined |
| [`file-author`](file-author.md) | `(file-author "x.txt")` | `nil` on every backend; a wild pathspec signals a `file-error` |
| `ensure-directories-exist` | `(ensure-directories-exist "logs/app.log")` | create the pathspec's directory component; two values, the pathspec and whether anything was created |
| `delete-file` | `(delete-file "notes.txt")` | delete the named file and return `t`; anything that leaves it in place signals, "it was not there" included |
| `rename-file` | `(rename-file "notes.txt" "notes.bak")` | rename (move) the file; three values, the defaulted new name as a pathname and the truename before and after. The new name is merged with the old one, so a bare file name keeps the directory, and one without a type the type too. Anything that leaves the file in place signals, "it was not there" included |
| `make-string-output-stream` | `(make-string-output-stream)` | a fresh string output stream -- the explicit form of what `with-output-to-string` builds |
| `make-string-input-stream` | `(make-string-input-stream string &optional start end)` | an input stream reading from a string -- the explicit form of what `with-input-from-string` binds |
| `get-output-stream-string` | `(get-output-stream-string s)` | everything written to a string output stream so far, CLEARING it (CL's contract) |
| `make-synonym-stream` | `(make-synonym-stream '*standard-output*)` | a stream forwarding every operation to the stream the named variable holds AT THAT MOMENT, for any symbol -- so rebinding the variable afterwards redirects it |
| `synonym-stream-symbol` | `(synonym-stream-symbol s)` | the symbol a synonym stream forwards to |
| `make-broadcast-stream` | `(make-broadcast-stream a b)` | an output stream fanning every write out to each component, in order; with no components, a discarding sink. A stream WITH components is a Gray stream and takes the whole output protocol |
| `make-two-way-stream` | `(make-two-way-stream in out)` | one stream over an input and an output component: reads come from `in`, writes reach `out`. A Gray stream, so the read and write protocols both dispatch on it |
| `two-way-stream-input-stream` | `(two-way-stream-input-stream s)` | the input component of a two-way stream |
| `two-way-stream-output-stream` | `(two-way-stream-output-stream s)` | the output component of a two-way stream |
| `make-echo-stream` | `(make-echo-stream in out)` | a two-way stream that also writes what it reads to the output component (the interactive-echo idiom) |
| `echo-stream-input-stream` | `(echo-stream-input-stream s)` | the input component of an echo stream |
| `echo-stream-output-stream` | `(echo-stream-output-stream s)` | the output component of an echo stream |
| `make-concatenated-stream` | `(make-concatenated-stream a b)` | an input stream reading its components in order, dropping each at its end of file |
| `concatenated-stream-streams` | `(concatenated-stream-streams s)` | the component list of a concatenated stream |
| `broadcast-stream-streams` | `(broadcast-stream-streams s)` | the component list of a broadcast stream |
| `file-string-length` | `(file-string-length s obj)` | how far writing the character or string would move `file-position`: its UTF-8 byte length |
| `interactive-stream-p` | `(interactive-stream-p s)` | whether a process standard stream is a terminal; `nil` for every other stream |
| `stream-external-format` | `(stream-external-format s)` | always `:utf-8` -- the one format the reader and every writer use |
| `pathnamep` | `(pathnamep #P"/tmp/x")` | `t` — whether the value is a pathname (the value `#P"..."` denotes); a string is NOT one, and it agrees with `(typep x 'pathname)` |
| `input-stream-p` | `(input-stream-p s)` | `t` when the stream can be read from |
| `output-stream-p` | `(output-stream-p s)` | `t` when the stream can be written to |
| `stream-element-type` | `(stream-element-type s)` | the integer type a binary file stream was opened with, `character` for a text stream |
| `class-of` | `(class-of 42)` | The value's class metaobject, `eq` to `(find-class 'integer)`; built-ins, CLOS and struct instances alike |
| `type-of` | `(type-of 42)` | `integer` -- the type NAME symbol: a struct/CLOS instance answers its structure/class name, agreeing with `(class-name (class-of x))` |
| `simple-condition-format-control` | `(simple-condition-format-control c)` | the condition's `:format-control` slot, or `nil` |
| `simple-condition-format-arguments` | `(simple-condition-format-arguments c)` | the condition's `:format-arguments` slot, or `nil` |
| `type-error-datum` | `(type-error-datum c)` | the `datum` slot of a `type-error` -- the object whose type was wrong |
| `type-error-expected-type` | `(type-error-expected-type c)` | the `expected-type` slot of a `type-error` |
| `cell-error-name` | `(cell-error-name c)` | the `name` slot of a `cell-error` (`unbound-variable`, `undefined-function`, `unbound-slot`) |
| `unbound-slot-instance` | `(unbound-slot-instance c)` | the object whose slot was unbound |
| `arithmetic-error-operation` | `(arithmetic-error-operation c)` | the `:operation` an `arithmetic-error` was made with, or `nil` |
| `arithmetic-error-operands` | `(arithmetic-error-operands c)` | the `:operands` an `arithmetic-error` was made with, or `nil` |
| `print-not-readable-object` | `(print-not-readable-object c)` | the object a `print-not-readable` was signalled for |
| `file-error-pathname` | `(file-error-pathname c)` | the pathname a failed file operation was given |
| `print-object` | `(print-object obj stream)` | the generic function the printer consults; define a method to control how instances of a type print |
| `describe` | `(describe obj)` | write `describe-object`'s description of the object; no values |
| `describe-object` | `(describe-object obj stream)` | the generic function `describe` calls; its system method writes the object and its type |
| `find-restart` | `(find-restart 'retry c)` | the innermost active restart with that name as a first-class object, or `nil`; one associated with another condition than the argument is not found |
| `invoke-restart` | `(invoke-restart :reconnect host)` | invoke a restart by name (symbol or keyword) or object, with arguments; a `restart-case` restart transfers control to its clause |
| `invoke-restart-interactively` | `(invoke-restart-interactively 'retry)` | invoke a restart with the arguments its `:interactive` function returns, with none where it has no such function |
| `compute-restarts` | `(compute-restarts)` | every active restart record, innermost first |
| `restart-name` | `(restart-name r)` | the name of a restart object |
| `muffle-warning` | `(muffle-warning w)` | invoke the `muffle-warning` restart a `warn` establishes, aborting the warning before it prints |
| `invalid-method-error` | `(invalid-method-error method "bad ~A" x)` | Signal, from a method combination's forms, that a method is refused |
| `method-combination-error` | `(method-combination-error "bad ~A" x)` | Signal, from a method combination's forms, that the methods are refused |
| `abort` | `(abort)` | invoke the innermost `abort` restart; an error when none is active |
| `continue` | `(continue)` | invoke the innermost `continue` restart (a `cerror`'s); `nil` when none is active |
| `use-value` | `(use-value v)` | invoke the innermost `use-value` restart with a value; `nil` when none is active |
| `store-value` | `(store-value v)` | invoke the innermost `store-value` restart with a value; `nil` when none is active |

