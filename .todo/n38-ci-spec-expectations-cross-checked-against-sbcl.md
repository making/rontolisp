# n38. ci-spec expectations cross-checked against SBCL

Difficulty: Medium

`src/test/resources/ci-spec.yaml` expectations are written by hand ("Regenerate is manual"), and
all four backends are compared to that text. An expectation that is itself wrong passes on every
backend.

- Measure first: run each Common Lisp case's program under SBCL (2.2.9 is installed on this host)
  and diff its output against the expectation. Classify the mismatches: an expectation that is
  wrong (a bug: fix the behavior on all four backends, test first), a documented deviation
  (`doc/*/reference`, rontolisp extensions), or output that legitimately differs (printing of
  unreadable objects, implementation-dependent values).
- Then decide whether to keep the check: e.g. a per-case marker for an intended deviation and a
  test (or a script under `ansi-test/`-like tooling) that runs the rest under SBCL when it is on
  PATH and skips otherwise. Keep the test count down: one runner over all cases, not one per case.
- Cases that are not plain CL (Clojure, Java, rontolisp-only built-ins) are out of scope.
