# a99: the dump round trip over the ci-spec corpus -- the harness

The numbers live in `.kb/ir-dump.md` ("Round trip, measured 2026-12-24"); this directory
keeps what produced them. Nothing here is built or tested with the tree.

## The corpus run

`WORK` is a scratch directory, `CLASSES` the build's `target/classes`, `TESTS` its
`target/test-classes` (`./mvnw package -DskipTests`).

```bash
python3 mkmarked.py src/test/resources/ci-spec.yaml WORK/ci-marked.lisp   # one program, a marker line a case
java -cp TESTS Stage.java WORK/direct WORK/dump WORK/rerun                 # the corpus fixtures, a directory a run
cp WORK/ci-marked.lisp WORK/direct/ && cp WORK/ci-marked.lisp WORK/dump/                 # a program loads beside itself
(cd WORK/direct && java -Xmx6g -cp CLASSES am.ik.rontolisp.cli.RontoLispCli ci-marked.lisp -- alpha beta > ../direct.out)
(cd WORK/dump && java -Xmx6g -cp CLASSES am.ik.rontolisp.cli.RontoLispCli ci-marked.lisp --dump-ir > ../dump.lisp)
javac -cp CLASSES -d WORK/driver TolerantRun.java DriverAccess.java
cp WORK/dump.lisp WORK/rerun/
(cd WORK/rerun && java -Xmx6g -cp ../driver:CLASSES am.ik.rontolisp.cli.TolerantRun --std dump.lisp alpha beta > ../rerun.out 2> ../rerun.err)
python3 cmp.py WORK/direct.out WORK/rerun.out list                         # the cases whose output differs
python3 casediff.py WORK/direct.out WORK/rerun.out INDEX...                # what differs in them
grep -c '@@ERR' WORK/rerun.err                                             # the failing forms
```

The dump with its `#+rontolisp-interpreter` lines dropped and its `#-rontolisp-interpreter`
guards taken off is the compile's IR: compared with an earlier build's, it shows what a change
did to the forms a compile reads (`grep -v '^#+rontolisp-interpreter ' dump.lisp | sed
's/^#-rontolisp-interpreter //'`).

`TolerantRun` goes on after a failing form, which the CLI does not: the first one ends a
real run. It evaluates a form at a time, so a definition later in the file is not read
ahead (one case differs by that alone). Each run takes about half a minute and 1.7 GB.

## The corpus and its dump compiled as one program (the JVM)

```bash
java -cp TESTS Stage.java WORK/jvmsrc WORK/jvmdump && cp WORK/ci-marked.lisp WORK/jvmsrc/ && cp WORK/dump.lisp WORK/jvmdump/
(cd WORK/jvmsrc && java -Xmx10g -cp CLASSES am.ik.rontolisp.cli.RontoLispCli ci-marked.lisp -o Test.class && java -Xss512m Test alpha beta > ../jvmsrc.out)
(cd WORK/jvmdump && java -Xmx10g -cp CLASSES am.ik.rontolisp.cli.RontoLispCli dump.lisp -o Test.class && timeout 600 java -Xss512m Test alpha beta > ../jvmdump.out)
python3 cmp.py WORK/jvmsrc.out WORK/jvmdump.out list
```

Each compile takes about two minutes. Where the dump's stops (2026-12-25): the item's "Left".

## One case at a time, on the interpreter and the JVM

```bash
python3 percase.py CLASSES src/test/resources/ci-spec.yaml WORK/cases WORK/direct INDEX... > WORK/cases.log
python3 classify.py WORK/cases.log
```

`INDEX` is a case's position in `ci-spec.yaml`, the first being 0 -- the number `cmp.py`
prints, as long as the spec is the one the marked program was made from. The classes: the
dump re-run differs from the source on the interpreter alone, on the JVM alone, on both
(or the dump does not compile).
