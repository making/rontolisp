# pprint-logical-block

`(pprint-logical-block (stream object &key prefix per-line-prefix suffix) body...)`

Prints a logical block on `stream` (a stream variable; `nil` stands for `*standard-output*` and `t` for `*terminal-io*`) and returns `nil`. During the body the variable holds a pretty stream: everything the body prints to it is the block's text, `prefix` (or `per-line-prefix`) in front and `suffix` behind. When `object` is not a list it is printed with `write` and the body is skipped, which is Common Lisp's own rule and what makes the macro safe to wrap around a value that may or may not be a list.

The body takes the list's elements with [`pprint-pop`](pprint-pop.md) and stops at its end with [`pprint-exit-if-list-exhausted`](pprint-exit-if-list-exhausted.md), both of which leave the block, the suffix still written. A block opened inside it on the same stream nests.

When the outermost block ends its lines are laid out and the text goes to the stream it was opened on: the conditional newlines ([`pprint-newline`](../functions/pprint.md), `format`'s `~_`) break where the text would pass `*print-right-margin*` (80 when nil), a broken line starts at the block's indentation ([`pprint-indent`](../functions/pprint.md)), miser style takes over once a block starts within `*print-miser-width*` columns of the margin, and past `*print-lines*` lines the text ends with ` ..` and the open suffixes. A `per-line-prefix` starts every line of the block, a newline the body prints included. The block starts at the column the stream is at: a string output stream's own, column 0 on any other stream, as the standard takes the left margin where it cannot be determined. `*print-level*` and `*print-circle*` are not consulted.

```lisp
(let ((*print-right-margin* 16))
  (princ (with-output-to-string (s)
           (pprint-logical-block (s '(alpha beta gamma delta) :prefix "<" :suffix ">")
             (pprint-exit-if-list-exhausted)
             (loop (princ (pprint-pop) s)
                   (pprint-exit-if-list-exhausted)
                   (princ " " s)
                   (pprint-newline :linear s))))))
```

```
<ALPHA
 BETA
 GAMMA
 DELTA>
```
