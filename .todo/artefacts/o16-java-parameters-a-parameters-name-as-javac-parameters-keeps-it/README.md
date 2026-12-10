# o16 artefacts

Programs written here; compiled 2026-12-10 by JDK 25.0.5.1's javac without (`X.plain.out`) and
with `-parameters` (`X.parameters.out`), run with `java -cp`. Nothing of a JDK's source is in
them (`.kb/java-frontend-provenance.md`). The specification: javac's `-parameters` ("Generates
metadata for reflection on method parameters"), JVMS 4.7.24 (`MethodParameters`: a name, or
none, and `ACC_FINAL`, `ACC_SYNTHETIC`, `ACC_MANDATED` per parameter), `Parameter`'s Javadoc
(`getName` answers `argN` where the class file holds no name, `isNamePresent`).

| Behaviour | Evidence |
|---|---|
| under `-parameters` every declared parameter of a method or a constructor is named, `final` 16 | `Params.parameters.out`, `More.parameters.out` |
| an inner class's (a local class's in an instance method, an anonymous class's) instance around it: `this$N`, N how deep its class is declared (top level 0), `final` and implicit (32784); no name without `-parameters` | `Anon.*.out` (`Third`, `Fourth`, `InLocal`), `More.*.out` |
| an enum's constructor, and that of a constant's body: `$enum$name`, `$enum$ordinal`, synthetic (4096) | `Params.*.out` (`Size`), `More.*.out` (`Op.PLUS`) |
| an enum's `valueOf`: `name`, implicit (32768) | `Params.*.out`, `More.*.out` |
| a record's `equals` that it declares: `o`; one written keeps its own name | `More.parameters.out` (`Boxed.equals`, `Tagged.equals`) |
| a record's canonical constructor named either way, a compact one's implicit, an explicit one's `final` kept | `More.*.out` (`Boxed`, `Tagged`) |
| an anonymous class's constructor takes the names and `final` of the one it hands its arguments to; `x0` for an instance given with `outer.new` | `More.parameters.out` (`anon`), `Anon.parameters.out` (`outerGiven`) |
| a captured local: `val$name`, `final` synthetic (4112) | `More.*.out` (`LocalCapturing`, `anonFinal`) |
| without `-parameters`, where javac records any parameter of a member (an instance around it, an enum's, a record's canonical constructor), the others' `final` too | `Params.plain.out` (`Inner`), `More.plain.out` |
| a lambda's body and a JDK class's members keep no name either way | `Params.*.out` (`synthetic lambda$`, `String.indexOf`, `apply`) |

Not done here, as before: a captured local's parameter (the subset lists none), an anonymous
class's constructor's variable arity, a bridge, the given instance of `outer.new`
(`doc/*/java/deviations.md`).
