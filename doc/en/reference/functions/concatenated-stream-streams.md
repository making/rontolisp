# concatenated-stream-streams

`(concatenated-stream-streams stream)`

The components a [concatenated stream](make-concatenated-stream.md) still has to
read, the current one first. A component leaves the list once a read or
[`listen`](listen.md) finds its end.

```lisp
(let ((a (make-string-input-stream "A")) (b (make-string-input-stream "B")))
  (let ((s (make-concatenated-stream a b)))
    (list (length (concatenated-stream-streams s))
          (eq (car (concatenated-stream-streams s)) a))))
; => (2 T)
```
