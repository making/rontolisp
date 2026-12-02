# write-string

`(write-string string &optional stream &key start end)`

Writes the raw string contents -- without surrounding quotes and without a trailing newline -- and returns the string: `write-line` minus the newline. With no stream argument it writes to standard output; given an output stream (a file stream or a `with-output-to-string` string stream) it writes there instead. The `:start`/`:end` keywords bound the written substring (a `nil` `:end` means the string's length); the full string is still the return value. A range outside the string (`:start` below 0, `:end` past the length, or `:start` after `:end`) or a non-`nil` bound that is not an integer is the same `type-error` as [`subseq`](subseq.md)'s, on every backend. A CLOS instance extending rontolisp's Gray output-stream base class also works as the stream -- the write dispatches to `rontolisp:stream-write-string`, with the bounds checked first and passed as integers. A [TCP or TLS socket handle](../../guides/tcp-sockets.md) works too: the string's UTF-8 bytes go into the socket's output buffer, with no trailing newline.

A value that is no string signals a `type-error` naming the operator (`WRITE-STRING: The value 5 is not of type STRING`). On the wasm-GC backends that needs a program with a catching form; without one the argument is not checked.

```lisp
(write-string "one, ")
(write-string "two")
```

```
one, two
```
