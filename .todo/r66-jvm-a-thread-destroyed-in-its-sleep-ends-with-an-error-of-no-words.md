# r66. JVM: a thread destroyed in its sleep ends with an error of no words

Difficulty: Low

Measured 2027-01-02, unchanged by what was being worked on then:

```lisp
(let ((w (rontolisp:make-thread (lambda () (sleep 10)))))
  (sleep 0.05)
  (rontolisp:destroy-thread w)
  (print (handler-case (rontolisp:join-thread w) (error (e) (princ-to-string e)))))
```

The interpreter prints `"SLEEP was interrupted"` (`Environment.sleepMillis`), the JVM output
`"#<SIMPLE-ERROR :FORMAT-CONTROL NIL :FORMAT-ARGUMENTS NIL>"`: `JvmSleepCompiler` calls `Thread.sleep`, whose
`InterruptedException` has no message, and reaches `join-thread` as the thread's error. The end of a wait on
a socket under `destroy-thread` is the same on both (`.kb/threads.md`).

## Plan

The condition made of an `InterruptedException` says what the interpreter's says, where a throwable becomes a
condition, so that only a program with threads changes. Test: a case in `ThreadTest` / `JvmThreadTest`.
