What made the reflection tables of a run against the project's own AssertJ 3.27.7 whole,
found from the front end's own output only: the IR (`--dump-ir`) split into functions and
the arms of `%class-generic` and `%class-members` by class object and by what they answer
(`tools/`), and a temporary print of the calls looking a member up by its types. AssertJ's
sources were given to the front end, not read.

- `tools/forms.py IR N`: the N largest top-level forms; `chain.py IR '|%class-generic|' N`:
  its arms by class object; `genparts.py`, `classlevel.py`, `memparts.py`, `nullary.py`: an
  arm's bytes by the kind of declaration, by what is asked, by the kind of member, by
  whether a method takes parameters.
- `probes/Asked.java`: reflection asked in part, run with `javac -d jdk Asked.java && java -cp
  jdk Asked` (JDK 25; `jdk-asked.txt`), the java-spec case
  `reflection-asked-in-part-answers-that-part`.
- `sizes.txt`: the ten passing checks of m43's `probes/size/p/TenTest.java`, before and after.
