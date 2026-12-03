# n74. A reader label inside a `#S` literal on the compiled readers

Difficulty: Medium

The compiled one-argument `read-from-string` resolves `#n=`/`#n#` through `read`'s scanner: it
writes marker lists the emitted reader reads, and `%read-guarded`'s `%rd-unmark` walks conses and
arrays to resolve them (`.kb/read-load-streams.md`). A `#S(...)` slot is not walked, so
`(read-from-string "#1=#S(node :next #1#)")` answers a structure whose slot holds the marker list
`(%RD-LABEL# "1")` -- a silent misread, where the interpreter closes the circle.

- Walking an instance needs `%obj-slots`/`%obj-set`, which bring the instance runtime into every
  program splicing `%read-guarded`; gate the arm on a program that can hold instances, or have the
  emitted `#S` reader record the failure when a slot value is a marker list.
- Pin on the interpreter, JVM, P1 and component (ci-spec `runtime-read-labels-and-read-time-evaluation`
  is the case to extend); measure a guard program's size before and after.
