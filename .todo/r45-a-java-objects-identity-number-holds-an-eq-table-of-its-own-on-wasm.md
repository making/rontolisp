# A Java object's identity number holds an `eq` table of its own on wasm

Difficulty: High

`%java-identity-number` (`java.lisp`) keeps in an `eq` table the numbers `System.identityHashCode`, `Object.hashCode()`
and `Object.toString()` answer. On wasm an instance, a lambda, a general array, a builder and a cons already carry a
slot for such a number (`%identity-hash`, `.kb/hash-tables.md`, "The identity-hash slot"), so a program that makes no
other table holds the run time of tables for it alone: every one that holds the text of any object (`%string`), as
`println` of a collection does.

Measured 2027-01-01 at `--optimize=size`, raw / gzip -9 B, the number read from the slot:

| program | now | with the slot |
| --- | --- | --- |
| `shop` (size-report) | 49,014 / 26,475 | 44,923 / 24,921 |
| hello-servlet, hello-mvcfn, booking, mustache | 118,263, 144,609, 189,749, 86,533 | 35, 10, 12 and 17 less |
| `println(List.of("a", "b" + n))` | 20,822 / 10,453 | 16,074 / 8,377 |

by this body, for its size alone:

```lisp
(defun rontolisp::%java-identity-number (object)
  (let ((number (logand (%identity-hash object) 2147483647)))
    (if (eql number 0)
        ;; an int[] and every other packed array has no slot: a list of them, whose cell's
        ;; number is the array's (a table holds them in one bucket as it is)
        (let ((rest rontolisp::%java-identities))
          (while (and rest (not (eq (car rest) object))) (setq rest (cdr rest)))
          (if (null rest)
              (setq rest
                    (setq rontolisp::%java-identities
                          (cons object rontolisp::%java-identities))))
          (logand (%identity-hash rest) 2147483647))
        number)))
```

## Plan

1. One sequence on four backends: the numbers are printed and place the keys of a `HashMap`. Now it is
   `n * 1103515245 + 12345` from 0, in the order the objects are first asked for theirs; `_ihash` draws
   `fmix32(++seq)` from a count of the module the keys of every other `eq` table draw from too (`%java-array-classes`,
   `%java-monitors`, `%java-thread-groups`). A primitive that reads and writes the slot keeps the run time's own count,
   if each such key is numbered ahead of its put on every backend.
2. A string, a number and a character have no slot either: `_hash` answers of what they hold, and otherwise on the JVM
   and in the interpreter. A number of their content is allowed for them, the same one on every backend.
3. The start-up image (`.kb/startup-image.md`): the start-up is evaluated by the interpreter, where `%identity-hash` is
   the host's, another in each build, so it is barred there (`src/test/resources/startup-barred-builtins.txt`) and the
   body above loses the image: hello-mvcfn-spring is 1,138,246 / 675,646, from 410,823 / 282,231. `%java-identities` is
   frozen as the table it is, while a slot is 0 in the module. Either a module whose start-up numbered an object keeps
   the table, or the image writes the slots; `StartupFold.identityNumbers` reads the table.
4. No program may grow: spring-di is 847,156 / 501,625 with the body above, from 847,181 / 501,607; the rest-controller
   and the Boot Worker are not measured.
