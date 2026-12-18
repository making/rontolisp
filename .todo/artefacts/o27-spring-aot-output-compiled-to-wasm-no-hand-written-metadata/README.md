# o27: what the measurements left

`class-presence-outcomes.diff` (against 2440a8732, 2026-12-18): `JavaOutcomes`, a walk of a
library's source that answers a condition where a class nobody has decides it
(`ClassUtils.isPresent("tools.jackson.databind.ObjectMapper", loader)` kept in a
`static final boolean`: `false` in every run, as Spring's `PreComputeFieldFeature` tells a
native image), with `JavaClasses.sure` / `nobodyHas` (lookups that declare no class) and the
`if` statement's hook in `JavaLowering`. The statement such a condition never takes is not
lowered; the condition and the field's initializer still run. Measured and not kept
(`.kb/java-frontend.md`, "A condition the classes the program has decide: measured, not
kept"): no test was written for it.
