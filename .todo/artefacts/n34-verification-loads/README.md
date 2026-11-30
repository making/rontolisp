# What a JVM's verification of a class loads

`probe/run.sh` compiles `probe/lib` with `probe/provided` and runs `probe/app/Main` with
`lib`'s classes but not `provided`'s on the class path: `gone.G` (a class whose superclass
`p.Base` and interface `p.Face` are present), `gone.GI` (an interface), `gone.GImpl`
(implements `GI`) and `gone.GE` (extends `RuntimeException`) are absent where the program runs.
`probe/gen.py` writes one class `p.C<Case>` per case: its `unused()` holds one conversion and
is never called, its `run()` is what `Main` calls, so what `run()` throws is the class's
linking. `probe/probe.out` is what JDK 25.0.5.1 printed (2026-11-30); `probe/subset.out` is
the subset's run (`rontolisp --java-source-path lib app/Main.java` from `probe/`), stdout
then the warnings.

## The specification (JVMS, Java SE 25 edition)

- 4.10.1.2, Verification Type System: `isAssignable(X, X).` (no loading for one type);
  `isWideningReference(class(_, _), class(To, L)) :- loadedClass(To, L, ToClass),
  classIsInterface(ToClass).` (the target is loaded to tell an interface);
  `isWideningReference(class(From, L1), class(To, L2)) :- From \= To, loadedClass(From, L1,
  FromClass), loadedClass(To, L2, ToClass), loadedSuperclasses(FromClass, Supers),
  member(ToClass, Supers).` (to a class: both, and the value's superclasses);
  `isWideningReference(arrayOf(X), arrayOf(Y)) :- isWideningReference(X, Y).`;
  `isAssignable(null, class(_, _)).`
- 4.10.1.4: `frameIsAssignable` (a stack map frame at a branch target: each local and stack
  entry assignable to the frame's type).
- 4.10.1.5: `handlerIsLegal` -- `isAssignable(ExceptionClass, class('java/lang/Throwable', BL))`.
- 4.10.1.9: `aastore` pops `class('java/lang/Object', BL)`; `athrow` pops
  `class('java/lang/Throwable', BL)`; `checkcast` and `instanceof` pop `Object`; `areturn`,
  `putfield`, `putstatic` and the invocations pop the declared types.
- 5.4: "Linking a class or interface involves verifying and preparing that class or
  interface, its direct superclass, its direct superinterfaces".
- 5.4.1: an attempt to verify that fails with a `LinkageError` fails every later attempt with
  the same error.

## What JDK 25 answered

Refused at link (`NoClassDefFoundError` naming the absent class), with the conversion in a
method never called: a value of `G` returned, passed, stored into a field or an instance
field's initializer as `Base` (a class); a local `Base b = g` followed by a branch or used as
`Base`; `G[]` as `Base[]`; `c ? g : b` as `Base`; a lambda `g -> g` as `Function<G, Base>`;
`GImpl` as `GI` (`gone/GI`: the target is loaded first); a `catch` of `GE`, a multi-catch with
it, `throw` of a `GE` value or of `new GE()`, `GE` as `RuntimeException`. A class under one
refused (`Child`), a class whose interface's default method is refused (`WithFace`), a nested
class (`Outer.Inner`; `Outer` links).

Linked: `G` as `Object`, as `G`, as `Face` (an interface); `G` passed as `Object`; a local
`Base b = g` with no branch after it and no use; an array store of `G` into `Object[]` or
`Base[]`; `G[]` as `Object`; `List<G>.add(g)`; `l.get(0)` of a `List<G>` as `Base` (javac
casts to `Base`) or as `Object`; a cast, `instanceof`, `new G()` as `Object`, `G.make()` as
`Object`, `g.name()`, `g.base()` (javac names `G.base`), `g.toString()` (javac names
`Object.toString`), `"" + g`, `synchronized (g)`, `G.class`; `GI` as `Object` and as `GI`; `GE`
as `Object`; a `throws GE` clause; a signature naming `G`; `null` as `G`.

Besides: a second call of a refused class throws a new `NoClassDefFoundError` with the same
message; `Class.forName(.., false, ..)` loads a refused class, `true` throws; its class
literal works, `getDeclaredMethods()` throws (a parameter's type is absent); `instanceof` of
it is `false`; an array of it is made.

## The subset (`probe/subset.out`)

The same outcome for every case but four:

- `InstanceFieldInitializer` (`final Base field = G.make()`): links. What a method of a class
  nobody has returns is not known.
- `LambdaReturn`: links. A lambda's body is not read against its function's type.
- `LocalNoBranch`: refused. A local is taken as stored as its declared type.
- `forName false`: throws. A refused class has no class object.
