# j75. Starlark: a build graph in the example's shape is still over CPython; the depth of a dict on wasm, what the JVM compiles

Difficulty: High

`.kb/starlark-frontend.md`, "A build graph in the example's shape" (2026-11-30): `graph.star`
(below) is 0.81 s on wasm, 0.80 on the component and 1.58 on the JVM against CPython's 0.52.
The collector is no longer the cost (3% of the run), and neither are a look-up's type tests.
Its parts (wasm / CPython user seconds): the targets made 0.20 / 0.22, `build_order` 0.22 /
0.12, `rebuilt_by` 0.24 / 0.12, `describe` 0.08 / 0.06, the tail 0.07 / 0.04.

## wasm: the depth of a dict

A dict is seven objects from its instance to an entry (instance, slots array, table cell,
header cons, record, buckets, entry), CPython's two, and the samples of
`%starlark-dict-cell` and `_ht_get` land after the loads of those objects' headers. At 200
targets instead of 2,000 (everything in the second-level cache) `rebuilt_by` is still 2.8
times CPython, so count the work as well as the misses. Each is a change to every
language's wasm, and each needs its ceiling measured first (by hand in the module):

- an instance's slots in the instance (one object and one cast fewer at every structure
  access);
- a hash table's count and record in its cell, with no header cons between;
- a dict's item without its `(key . value)` cell for a key that is its own normal form;
- carried, not reached: a hash table's entry as a struct (`_ht_get` 27 ns for a fixnum
  key; the 25 `_ht_*` functions, the trie and the JSON decoder's `emitFlatInsert` share
  the layout); a structure reader that takes an instance's slots once
  (`%starlark-m-append` is three guards and a push, each casting the instance again); a
  `def` of one call inlined at each call site (`wasmtime compile -C inlining=y` does not
  pay); `(i * 31) % m` by a variable as `_fx_mod`.

## The JVM: what it compiles

- 4.9 s of compilations in a 1.7 s run: `build_order`, `rebuilt_by`, `report`,
  `make_targets` and `_sortKeys` compiled two to four times each, 200-570 ms and 40-80 KB
  a time, mostly on-stack. Untried: a loop of a function as a method of its own (a
  smaller unit compiled sooner, and a type check not seen costing one loop its code);
  what of the inlined helpers makes a few KB of bytecode 80 KB of code.
- Compiled it is still 1.3 times CPython (400 rounds 7.4-8.2 s against 5.96). Its
  allocation (JFR, 600 MB in 40 rounds) is mostly string building: a framed string is
  `substring`, `substring`, `concat` a piece, so `"t%d_%d.c" % (i, k)` is a dozen objects;
  wasm makes such a chain one string ("A chain of concatenations is one string").
- Measured and not made: rejecting a struct predicate by the tag's hash before
  `String.equals` (nothing at 400 rounds).

## The programs

`graph.star` (`examples/starlark/targets.star` at size; CPython, Go and Java Starlark and the
four backends print `3489383`):

```python
def target(name, srcs = [], deps = []):
    return {"name": name, "srcs": srcs, "deps": deps}

def make_targets(n):
    targets = []
    for i in range(n):
        srcs = ["t%d_%d.c" % (i, k) for k in range(1 + i % 3)]
        deps = []
        for step in (1, 7, 31):
            j = i - step - (i * step) % 5
            if j >= 0:
                name = "t%d" % j
                if name not in deps:
                    deps.append(name)
        targets.append(target("t%d" % i, srcs = srcs, deps = deps))
    return targets

def build_order(targets):
    needs = {t["name"]: len(t["deps"]) for t in targets}
    users = {}
    for t in targets:
        for dep in t["deps"]:
            users.setdefault(dep, []).append(t["name"])
    ready = sorted([name for name, count in needs.items() if count == 0])
    order = []
    for _ in range(len(targets)):
        if not ready:
            break
        name = ready.pop(0)
        order.append(name)
        for user in users.get(name, []):
            needs[user] -= 1
            if needs[user] == 0:
                ready.append(user)
    if len(order) != len(targets):
        fail("dependency cycle")
    return order

def rebuilt_by(targets, by_name, order, changed):
    affected = {}
    for name in order:
        if name == changed or any([dep in affected for dep in by_name[name]["deps"]]):
            affected[name] = True
    return list(affected.keys())

def describe(t):
    count = len(t["srcs"])
    needs = ", ".join(t["deps"]) or "nothing"
    return "%s: %d source%s, needs %s" % (t["name"], count, "" if count == 1 else "s", needs)

def report(targets):
    by_name = {t["name"]: t for t in targets}
    order = build_order(targets)
    total = 0
    for name in order:
        total += len(describe(by_name[name]))
    for changed in ("t0", "t17", "t250", "t999"):
        total += len(rebuilt_by(targets, by_name, order, changed))
    largest = max(targets, key = lambda t: len(t["srcs"]))
    total += len("largest: {name} {srcs}".format(**largest))
    total += len(sorted([src for t in targets for src in t["srcs"]]))
    return total

def run(n, rounds):
    total = 0
    for r in range(rounds):
        total += report(make_targets(n + r))
    return total

print(run(2000, 40))
```

A part is the same file with `run` making the targets once and repeating one function 40
times. The eleven programs and the timing (best of three whole-process wall times per
backend, from a precompiled `.cwasm`) are `.kb/starlark-frontend.md`'s "Against CPython".

## Do

- Profile first (a sampler of the machine code on wasm, JFR on the JVM), price each
  change's ceiling by hand in the output, and compare builds by alternating their runs:
  the machine's clock drifts a tenth over an hour.
- Re-run the eleven and `graph.star` and record the table in `.kb/starlark-frontend.md`.
