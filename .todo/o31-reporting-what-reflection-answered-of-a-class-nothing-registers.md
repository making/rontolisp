# Reporting what reflection answered of a class nothing registers

Difficulty: Medium

Filed 2026-12-13. A class whose members the program does not keep answers as a type no
reachability metadata registers does in a native image: its lists are empty, a lookup by a
computed name is `NoSuchMethodException` / `NoSuchFieldException`
(`.kb/java-frontend.md`, "Reflection from reachability metadata"). Before, each such question
was refused where the program ran with a message naming the class. What that lost: a
program missing an entry now runs on with an empty answer (a serializer writes `{}`), and
nothing says which class to register.

GraalVM has the same trade and a switch for it: `--exact-reachability-metadata`, under
which the probes of 2026-11-25 saw a `MissingReflectionRegistrationError` where the default
answers silently, and a reporting mode for missing registrations. Read its Reachability
Metadata documentation first; no source of GraalVM's.

Goal: a way to see, for a run, each question a class not kept answered as unregistered --
the class, the question, once each -- without a byte in a module compiled without it.
Decide by measuring: a compile flag that lowers the old refusal (or a warning line) into
those answers, against a report at compile time of the classes whose class objects the
program holds and keeps no members of. The interpreter can report without a flag.

Measure on `examples/java/rest-controller` with an entry removed: what the user sees today,
and with each option.
