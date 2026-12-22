# What the default level pays for `%class-named`'s text

Difficulty: Medium

Filed 2026-12-22 out of o90; rewritten 2026-12-22 after measuring. Its first premise did not
hold: on the tree after the text, the source path's names found by `Class.forName` cost
`rest-controller -Pwebmvc`'s Worker code +16 B in the same 16,019 functions and the packed
data +773, no dispatch ladder moving (`.kb/java-frontend.md`, "A constant name handed on to
`Class.forName` finds its class", "By function"). Nothing is left of the ladders' plan.

What is left is o90's "Also open": at the default level `%class-named` as one text makes
modules larger than its arms (raw, the same tree ca8049239, arms -> text): `mvcfn -Pspring`'s
component 9,977,178 -> 9,977,739 (+561), `spring-proxies`' 13,933,435 -> 13,934,098 (+663),
`spring-boot-runtime-hints` +1,134 (o90's). Two parts (`.kb/java-frontend.md`, "A class by a
computed name", "What the default level pays"):

- **The reader**, 342 B at the default level against 67 at the size levels (its sum of
  three and its difference inlined with their overflow paths). Three rewrites measured, each
  some 230 B off a default-level module, none leaving every size-level module no larger.
- **The names**, some 340 B in `mvcfn`: an arm's literal is shared with the class's name,
  the text holds it again.

## Plan

1. Honour CLHS `(declare (optimize (speed 0)))` on the wasm-GC backends: a defun so declared
   is compiled with the speed trades declined (`Ctx.declinesSpeedTrades`, as a leaf's small
   copy is), and `%java-text-named` declares it. Expected: the reader near its size-level
   67 B at the default level, the size levels byte-identical. First grep the corpora
   (`size-report`, `ci-spec.yaml`, the bundled libraries) for `speed 0`: every program
   declaring it changes output. Docs: the en and ja pages saying `optimize` is a no-op.
2. Then measure whether the names' +340 B is worth the level reaching the Java lowering
   (the arms at the default level): a flag beside `oneThread` (`CompileFrontend` ->
   `JavaHostBoundary`), never on the JVM, whose size level emits the default's bytes.

Check each against the Workers (hello-servlet, hello-mvcfn-spring, mvcfn-spring,
rest-controller, `spring-boot-webmvc`), `rest-controller -Pwebmvc`'s Worker and component
and the three modules above, raw and gzip -9: none larger.
