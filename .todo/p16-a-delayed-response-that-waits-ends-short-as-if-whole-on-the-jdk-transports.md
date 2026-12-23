# A delayed response that waits ends short, as if whole, on the interpreter and the JVM

Difficulty: Medium

Clack's delayed function may answer a future (`async-lambda`). The component and `--native` await it
(`%http-serve-responding`, `%http-serve-later`); the interpreter (`LispEvaluator.normalizeClackResponse`)
and the JVM (`%http-normalize-socket`) end the body where the function returns, which is its first real
wait. Measured 2026-12-23:

```lisp
(lambda (env)
  (declare (ignore env))
  (rontolisp:async-lambda (responder)
    (let ((writer (funcall responder (list 200 nil))))
      (dotimes (i 3)
        (rontolisp:await (funcall writer (format nil "~a;" i)))
        (rontolisp:await (rontolisp:wait-for 200)))
      (funcall writer "end" :close t))))
```

| | the client reads |
| --- | --- |
| `wasmtime serve` 51.0.0 | 200, `0;1;2;end` |
| the interpreter, the JVM | 200, `0;`, the last chunk with it |

With `(rontolisp:wait-for 0.02)`, which signals (milliseconds are an integer), the component cuts the
body short; the interpreter and the JVM answer the same whole `0;` and log nothing. Both are against
"a client never reads a failure as a whole body" (`.kb/http-server.md`, "Clack's streaming writer").
An `async-lambda` that awaits nothing but the writer is answered alike everywhere: `nil` there does
not suspend (`HttpHandlerTest`'s `/written`).

Plan:

1. The failing test first: a wait between two chunks, and a failure after one, in the delayed programs
   of `HttpHandlerTest` and `HttpHandlerJvmTest`.
2. Await what the delayed function answered before the body's end on both: a request has a thread of
   its own there, so the wait may block it. Mind `JvmHttpHandlerTravellingRuntimeTest` (what an
   `unwind-protect` or a `handler-case` adds to every served program).
3. The war and the reactor: what they answer today, then the same.
4. `doc/en/guides/http-handler.md` and its Japanese page name no limit now; none is needed once done.
