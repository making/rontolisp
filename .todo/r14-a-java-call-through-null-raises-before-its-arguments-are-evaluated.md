# A Java call through null raises before its arguments are evaluated

Difficulty: Medium

`none().f(next("a"), next("b"))` where `none()` answers null raises its `NullPointerException` with neither argument
evaluated, on every backend. A JDK evaluates both, then raises (JLS 15.12.4.1, 15.12.4.2, 15.12.4.4). A call the
language's own classes answer (`s.charAt(next("c"))`) and one through an interface (`l.add(next("e"))`) are the same.
Measured 2026-12-30 against JDK 25.0.5: a field's store (`none().v = next("d")`), a compound assignment, an element's
store and a field's read in front of an operand already do as a JDK.

## Plan

1. The failing lines first, in java-spec's `a-call-is-direct-when-one-body-can-run-and-dispatched-otherwise`.
2. The lowering of a call (`JavaLowering`) tests its receiver behind the arguments where evaluating one can be seen: it
   calls, assigns, or can raise. Of variables and constants the test stays where it is.
3. The sizes: no listed program may grow by more than the calls it changes need; record them in
   `.kb/java-frontend.md`.
