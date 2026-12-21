# What a Spring Boot component's start does after its reflection is kept

Difficulty: Medium

Measured 2026-12-21 (`examples/java/spring-boot-webmvc`, a component of one thread, wasmtime
51.0.0, guest profile of the first request): with the methods a class object lists kept
(`Class.publicListed`, `Class.declaredListed`), the first request takes 2.2-2.3 s at `closed`
(5.8-6.2 before) and 7.5-9.4 s at the default level (14.3). The default level is still above
its 4.5-5.1 s of 2026-12-14; most of what is left there is its GC heap (o67).

## Done (2026-12-21)

1. **Measured** (`spring-boot-webmvc` closed component, instrumented jar, first request):
   `%java-string-hash` 150,000+ calls, 4,473 distinct strings by 150,000 (~97% hits).
   A memo in an eq table (`:java-hash-cache`) cut the first request CPU 2,130 -> 1,100 ms
   (-48.4%) but the `--no-wasi` Spring Workers' raw grew +239 (hello-mvcfn-spring, 926,895 ->
   927,134) and +241 B (rest-controller, 2,145,963 -> 2,146,204) -- reverted
   (not adopted; size is the priority).
2. **Adopted: the annotations line is read once per class object.** Counted: 4,700
   `%java-line-field` calls (441 samples of 2,373, 18.6%), 4,900 `%java-text-line` calls (183,
   7.7%), 1,100 `%java-jdk-annotations` calls with 533 distinct (line, member, what).
   `%java-annotation-line` keeps the line in a vector by the class object's place (8,192
   slots, nil until asked, `T` for none; `StartupImage.forgetCaches` leaves the global nil).
   Closed component first request CPU 2,220 -> 1,610 ms (-27.5%; 3 alternating rounds in
   turn, load 12.4-43.2), wall 2,233 -> 1,602 ms; component raw/gzip -9 5,533,010 -> 5,533,254
   (+244 B vs merged head `74b4bf0b3`, -35,002 vs `2f4c8de2b`; gzip -101).
   `--no-wasi` closed modules (the three Spring Workers and Boot) keep the plain read
   (`CompileFrontend.withoutAnnotationLineCache`): with the helper their raw grew 2,441 B
   (the callee/constant merges over the changed functions); gated, raw/gzip -9 identical to
   the merged head for the three Spring Workers (Boot +4 B raw, +7 gzip); all four smaller than
   `2f4c8de2b`. Pinned: JavaSpec (435 tests), `FetchSpecE2eTest#javaHttpServer` (`spring`,
   rest-controller, 106 tests), `StartupImageTest`; no new unit test (one written and dropped).

## Done (2026-12-21, round 2)

3. **Adopted: a string's hash is kept by the string object, off the `--no-wasi` modules.**
   `%java-string-hash` reads/writes an eq table (`%java-hash-cache`, made at the first call);
   `java.lisp` reads the branch under `#+rontolisp-java-hash-cache`, added by `JavaLibrary`
   to every target whose features lack `rontolisp-reactor`; `StartupImage.forgetCaches`
   nil's `RONTOLISP::%JAVA-HASH-CACHE`. Merged tree `68163ce8e`: closed component first
   request CPU 1,610 -> 1,130 ms (-29.8%; 3 alternating rounds, load 13.5), wall 1,616 ->
   1,128 ms; component raw/gzip -9 5,531,598 / 2,527,041 -> 5,531,733 / 2,527,134; its
   twelve requests alike. The four Workers byte-identical (hello-mvcfn-spring 926,005 /
   503,120, mvcfn-spring 1,846,306 / 918,449, rest-controller 2,137,499 / 1,058,993, Boot
   5,012,537 / 2,458,625). Pinned by `JavaLoweringTest#theLoweringTable`; JavaSpec (986
   tests) and `FetchSpecE2eTest#javaHttpServer` (`spring`, 1,486 tests) pass.
4. **Profiled `StartupImage.Run` and fixed the struct-descendant scan** (`.kb/startup-image.md`,
   "The run"). Boot compile with `-Drontolisp.startup-image=true`: `Run.evaluate` 24.2 CPU /
   25.6 s wall (entry form 15.7/16.5; 61,050 definitions 6.2/6.5; 14,013 top-level forms 0.93;
   prescan 0.51; globals 0.41); `Image` constructor 2.7/2.9; `rewrite` 78.6 s wall (fold 71.0,
   68,781 JFR samples = 26.9% of the compile; encoding 9.8 s CPU). Top: `StartupFold.widened`
   6,848 self, `union` 2,225, `indexTexts` 1,970; in `Run.evaluate` (5,651 samples): expressions
   3,213 (`PackageResolver.operatorMember` 101, `resolveOperatorForm` 81, `splitQualified` 64;
   `SpecialVarCollector` 177; `JavaDeclarations$Walk.mentionsJava` 96), defstruct 1,312 (802 in
   `computeDescendantStructTags` and its set probes), defun 1,098 (`LispAsync.checkAll` 159).
   Fixed: `ClosRegistry` keeps the descendant tags per struct key in definition order instead
   of scanning every struct for each new predicate (`defstruct.md`). Merged tree: Boot
   start-up 30,082 -> 20,781 ms (-30.9%), fold 64,656 -> 67,653 ms (joins the same), module
   5,154,190 / 2,496,566 -> 5,154,353 / 2,496,636, compile 294.1 -> 263.1 s wall / 647.1 ->
   605.2 s CPU. Pinned by `ClosRegistryTest#descendantStructTagsFollowEveryStructRegistration`.
   Not changed: the fold (`widened`), `PackageResolver` resolution, `SpecialVarCollector`,
   `LispAsync.checkAll`.

## Done (2026-12-21, round 3)

5. **Adopted: the fold's walk repeats less work.** `spring-boot-webmvc` component
   (`-Drontolisp.startup-image=true` `.debug=true`, `SOURCE_DATE_EPOCH=1767225600`, base
   `12182a6cd` built as `base.jar`, 2 alternating runs each, `.kb/startup-image.md` "The
   fold walks faster without another answer"): fold `61,326`/`64,772` -> `51,121`/`51,249`
   ms (-16.6% / -20.9%, mean -18.8%); whole compile CPU `601.1`/`617.2` -> `557.8`/`579.7`
   s, wall `260.3`/`271.7` -> `240.6`/`251.7` s; start-up `22,109`/`20,758` ->
   `21,645`/`21,369` ms. Module raw / gzip -9 identical 5,154,353 / 2,496,636 (sha256
   `08224d34...`); the four Spring Workers (`hello-mvcfn-spring` 926,005 / 503,120,
   `mvcfn-spring` 1,846,306 / 918,449, `rest-controller` 2,137,499 / 1,058,993,
   `spring-boot-webmvc` 5,012,537 / 2,458,625) and the 33-program corpus byte-identical
   raw / gzip -9; walks 1,406,178 -> 1,406,212, joins 183,121,541 -> 183,126,419
   (+0.003%), the answers the same. Changes: `StartupFold.Prepared` once per `Image`
   (resolved program and both form maps shared by the two walks, maps sized by a cons
   count); one `NameMap`/`Target` lookup for operator kinds and callables; `Defun` flags
   and `builds` cache; `passesTest` one `get`; `Scope` `nameHash`; exact-size `ArrayList`
   `values` and indexed `blocked`; `calledEach` `textsOf` guard; `Readers` four last
   items; id-hash `ItemSet`/`ItemMap`, lazy `ItemMap`; `indexTexts` array stack and lazy
   aliases; `widened` copy-in-place/`ordered` no-sort/fused filter count/`Struct.wholeIn`/
   `El.elStruct`; singleton `join`, `handedJoin` no-array fast path, `union` range copy.
   Pinned: `StartupImageTest`, `JavaSpecE2eTest`, `FetchSpecE2eTest#javaHttpServer`.
   The mean reduction is below the 20% gate by ~1.2% (about 0.75 s of fold ms).

## Left (todo stays open)

1. **The kept method lists only where the members tables are texts** (plan 4): not measured or
   changed; the lists still cost programs asking reflection some bytes
   (`.kb/java-frontend.md`, "Invariant (2026-12-21): a class object keeps the methods its
   first question listed"). A native of `Class` the lowering answers, as `methodsTyped0`, if
   the passes it may add cost less than the bytes it saves.
2. **The fold's own tops** (measured above; round 3 cut the mean fold 18.8%):
   remaining JFR self tops of the new tree (`new3` profile, 60,692 samples): `widened` 6,938
   (counting loop 1,367, whole/class filter 1,506, transformations/groups 1,000+),
   `union` 2,143, `evalCons` 1,636, `calledEach` 1,635 (`blocked` 1,615 was the mixed
   `List` cost, fixed in round 3), `ItemSet.add` 1,631, `Readers.add` 1,387, `ItemMap.get`
   1,007, `values` 978, `recorded` 817; `Prepared` 2,501 inclusive on the calling thread;
   `HashMap` lookups 4,100 in total (`evalDataCons` 2,238). To clear the 20% gate (~0.75 s
   of fold ms) start with `widened`'s counting/filter and the `HashMap` lookups.

Keep: the answers of java-spec's reflection cases and of `FetchSpecE2eTest#javaHttpServer`'s
Spring programs, no Worker wasm larger, a program asking no such question byte-identical.
