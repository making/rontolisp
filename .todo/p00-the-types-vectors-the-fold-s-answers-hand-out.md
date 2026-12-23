# The types' vectors the fold's answers hand out

Difficulty: High

## Why

What o98 left (`.kb/startup-image.md`, "The fold": a table of a class's members, "What an
answer costs"). The fold asks the start-up's interpreter what a known class's members are,
and each member of an answer holds a vector of its own of the types it takes: read through
the members' class, more of them than a value keeps (128) are handed out, nil with them, so
the null checks of `Method.copy`, `Executable.names` and `Executable.converted` are no more
decided. Measured 2026-12-23: `rest-controller`'s Worker loses seven null checks in five
functions, `mvcfn` `-Pspring` four, and its fold joins 9% more for the same reach (73.1 ->
79.4 M). The bytes are no more the reason -- both Workers are below their size before the
answers since the classes written for annotations lost their makers (1,800,667 and
1,591,076 B) --, the joins are: the build time.

## Plan

1. A value keeping the vectors the answers made apart from the heap's: one container
   standing for them, as an instance's class stands for its instances -- what it holds the
   join of theirs, a write through it a write to each, a hand-out each one's. The rule a
   made container rests on, never the heap's, is what it must not break
   (`.kb/startup-image.md`, "Rejected: the vectors a slot of many instances holds as one
   container"). Measured on `rest-controller` and `mvcfn` `-Pspring`: the checks decided,
   the joins, the bytes; the Boot Worker's joins within the budget of 200 M.

## Exit

`mvcfn` `-Pspring`'s fold back near its 73 M joins with no Worker larger, or the measurement
says why it cannot be had.
