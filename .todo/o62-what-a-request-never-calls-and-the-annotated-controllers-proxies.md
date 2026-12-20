# What a request never calls, and the annotated controller's proxies against its resolvers

Difficulty: High

The rest of `o23`'s plan, cut out when `o23` closed (2026-12-19). Goal:
`examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it. The source stays the one a JDK runs and the 15 answers stay the
JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`). No lever
that makes the first request slower (node 24, recorded).

Measured 2026-12-19 at `700ed0c5b` (raw / gzip -9 -n -B; `rest-controller` `Application`,
start-up kept): 2,156,950 / 1,055,989; `WebMvcApplication` 1,819,665 / 851,898;
hello-mvcfn-spring 1,779,294 / 879,482 (size 5,122,252 / 1,714,347); lite 258,563 / 113,350;
spring-di 3,564,646 / 1,040,135 (size 1,668,593 / 802,267; component 3,577,001 / 1,045,471;
size component 1,679,826 / 807,445); spring-boot-webmvc Worker (`mvn package`)
5,091,245 / 2,463,613 before this round's merge at `edb47df19`. Everything measured in
`o23`'s rounds is in `.kb/optimize-dead-code-elimination.md` and the notes it links.

**Round 1 (2026-12-19, at `65103fedb`, partial).** Measured before the round's merge:
`Application` Worker (start-up kept) 2,150,658 raw / 1,057,746 gzip -9 -n B, bodies
1,502,871 B in 14,436 functions; `hello-mvcfn-spring` 1,772,692 / 881,249, bodies
1,235,265 B in 11,484 functions. Plan 1 done: the finished `Application` module was
instrumented outside the compiler (one exported mutable i64 global per defined function
incremented at each body's entry) and run in one node v24.22.3 instance through the 15
`rest-controller` requests (instrumented and plain modules answered all 15 identically).
Called at least once 563,085 B / 4,283 f; never called 939,786 B / 10,153 f (62.5 %):
by first static entry from called/root code, 415,674 B / 4,441 f an untaken branch of a
called function, 264,987 B / 3,075 f behind `%jdk-*`/`%class-*` reflection tables (o06's),
45,083 B / 600 f behind Object dispatcher arms, 213,364 B / 2,032 f behind funcall ladder
arms, 678 B / 5 f roots only. Numbers and package table:
`.kb/optimize-dead-code-elimination.md`, "What a request never calls". Plan 3 measured
there too: `Application` over `hello-mvcfn-spring` +267,606 B / +2,952 f; added machinery
68,090 B (mvc.method/annotation/condition/bind + web.method + servlet.mvc), annotation
synthesis 5,414 B, proxies 1,592 B (jdk.proxy1 1,571, java.beans 21), controller 2,076 B,
tiny-json 7,028, DataBinder 7,765, Spring HTTP 18,611, web other 15,699, servlet
transport 11,766, reflection tables 29,467 (o06), ripple through java.*, Lisp and
dispatchers the rest.

**Round 2 (2026-12-20, at `25a3c0d85`, partial).** `Application` Worker
(`-Drontolisp.startup-image=true`, `--no-wasi --host-output --optimize=closed
--emit-worker-entry`) 2,147,378 raw / 1,055,700 gzip -9 -n B, 14,382 functions, bodies
1,500,023 B. Instrumented and run in node v24.22.3 through the same 15 requests: called
4,283 f / 562,977 B; never called 10,099 f / 937,046 B, attributed by first static entry
from called/root code to an untaken branch 440,761 B / 4,762 f, reflection tables
229,931 / 2,691, ladder arms 208,244 / 1,957, Object dispatcher arms 58,110 / 689.
The static investigation (numbers in `.kb/optimize-dead-code-elimination.md`, "What the
named guards are held by") found **no sound static lever** in Plan 2's pools and nothing
was added: ceilings (subtree B) `%CONDITION-REPORT-STR` 29,446, `%JAVA-FORMAT-CHECKED`
16,406, `_dispatch_8` 11,734, `%JAVA-FLOAT-STRING` 3,442, `%POS-WALK` 2,798, the three
never-called ladders 8,841; every named guard is a reachable error/message path
(`%SIGNAL-TEXT` catch arm, `HashMap.<init>` "Illegal load factor", `princ-to-string` of
a condition, `(error FAILURE)` making `conditionNarrowing` bail, java.lisp's
`(error "~A ..." x)` renderer sites), so removing it changes an answer. Ladder arms: the
top makers (by island bytes: `Assign.getValueInternal` 57,562 B, `detectHandlerMethods`
20,672, `FrameworkServlet.loadInitializer` 7,766, `Field.jdk` 7,707, ...) each pass the
closure to a method that funcalls it or store it in a member table; none was shown
statically not to reach a call through a value. Closing this todo now needs a new
kind of static argument (value flow / escape analysis for a closure, or value-kind
facts such as "no float box is constructed"), not another pass over the same pools.

Remaining:
1. **Plan 2: a sound static lever among what a request never calls.** Investigated in
   round 2 (above): every uncalled function is statically reachable and the named guards
   are reachable error paths; no lever added. A next round must either build the
   value-flow/value-kind analysis its premise needs or propose a different pool.
2. Each lever measured as this file's top asks (served corpus closed lane, JavaSpecE2eTest,
   sizes of the Workers/examples/size-report, then the merge and the two lanes again); two
   consecutive levers under 0.5 % of `Application`'s raw size close the todo with the
   numbers and the reason in `.kb/optimize-dead-code-elimination.md`. No lever measured
   yet; the todo stays open.

Original plan:

1. **Plan 1: what the requests never call.** (Done 2026-12-19, above.) Body bytes by package are in `o23`'s anatomy
   (2026-12-18, `07301367d`, `-Drontolisp.wasm.debug-func-sizes`): `Application` 2,229,512 B
   had code 1,575,671 (bodies 1,558,757 in 14,398 functions), data 594,387, globals 41,188.
   Bodies outside the reflection tables: SpEL 71,171; web.servlet 69,054; beans.factory
   58,767; java.util 145,412 / 1,747; java.time 64,279 / 602; regex 36,642; java.text 27,519;
   cglib 9,989. The tables (`%jdk-*`/`%class-*` 125,781) and the start-up image's loader
   (`_func_326` 27,856) belong to o06, not here. What a request does not run still needs a
   dynamic call counter per function (node 24): the packages are statically reachable through
   the tables and the start-up.
2. **Plan 3: the annotated controller's own.** (Done 2026-12-19, above; the original text follows.)
   2026-12-18 `Application` bodies 1,558,757 against hello-mvcfn-spring 1,284,713 = 274,044 B
   more; 2026-12-12 `Application` over hello-mvcfn-spring 103,319 / 33,210 with both
   start-ups in the module, 289,901 / 111,800 with both images; java.beans 3,547 B. Split
   what the annotated controller adds (handler mapping and adapter, argument resolvers, the
   annotations' synthesis, proxies) by function bodies and measure each share.

Exit condition: when two consecutive levers each shrink `Application`'s raw size by less than
0.5 % (of its raw bytes at the time), record the numbers and the reason in
`.kb/optimize-dead-code-elimination.md` and close this todo: remove the todo file in one
commit, then add its row to `.todo/history/2026-12.md` in the next.
