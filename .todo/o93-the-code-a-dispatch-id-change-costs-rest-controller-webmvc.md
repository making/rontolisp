# The code a change of the dispatch ids costs `rest-controller -Pwebmvc`

Difficulty: Medium

Filed 2026-12-22 out of o90 (its fourth lever, not reached). When a constant name handed on
to `Class.forName` came to find its class (`.kb/java-frontend.md`, "A constant name handed
on to `Class.forName` finds its class"), `rest-controller -Pwebmvc`'s Worker grew 2,186,651 /
1,078,754 -> 2,189,897 / 1,078,401 (+3,246 / -353), its code 1,677,741 -> 1,680,934 for 14
functions more, and `rest-controller`'s component +3,389 / -212: more than the one class
found (`RestClientException`) explains. The guess: the ids the `_dispatch_*` selectors are
encoded by moved (`.kb/optimize-dead-code-elimination.md`, "Sparse arity ladders").

`%class-named` as one text (o90) took those two back in part, on b635db6f3 without -> with:
the Worker 2,122,788 / 1,032,144 -> 2,121,219 / 1,031,854, the component 2,419,672 /
1,181,081 -> 2,418,790 / 1,181,243.

## Plan

1. Build the Worker on the tree before and after the rule with
   `-Drontolisp.wasm.debug-func-sizes` and diff the code by function: the arity ladders,
   the 14 functions more, or something else.
2. If the ladders: what an id's change costs them, and an encoding that does not move with
   one class more.

## Also open from o90

The speed levels pay for `%class-named`'s text (`.kb/java-frontend.md`, "A class by a
computed name"): `mvcfn -Pspring`'s component +561, `spring-proxies` +745,
`spring-boot-runtime-hints` +1,134 at the default level; the reader is some 340 B there
(generic arithmetic) against 67 at the size levels. The lowering does not know the level.
