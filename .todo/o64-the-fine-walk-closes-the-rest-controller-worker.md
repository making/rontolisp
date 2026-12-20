# The fine walk closes the rest-controller Worker

Difficulty: High

The start-up fold walked finely first cut `hello-mvcfn-spring`'s Worker from 1,766,123 /
879,151 to 926,861 / 502,749 (raw / gzip -9), and `rest-controller`'s (2,145,791 / 1,057,159)
not by a byte: the walk reaches 18,420 of its 20,962 functions and is given up at 10 M joins
(`.kb/startup-image.md`, "The fine walk first", "Not closed, and compiled as before"). Its 15
requests enter 562,977 B of 1,500,023 B of code. None of the five things the walk keeps apart
closed the hello world without the other four, so a combination is judged whole, never a lever
alone.

Known of what holds it open (2026-12-20, the `exp-r8.diff` of
`.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/`):

1. `HandlerMethod.createWithResolvedBean()` asks `getBean` a name the walk loses
   (`transformedBeanName`); bean creation follows.
2. With the bean lookups answered too (a switch that is unsound), SpEL, evaluating a
   `@RequestParam`'s default, reads a bean of any name.

Plan:

1. By measurement switches alone, find whether a set of facts that can be made sound closes it:
   the name kept through `transformedBeanName`, a singleton's lookup by a known name answered
   while no reached code registers one, the default of a `@RequestParam` with no expression in
   it, then what comes next. Check each set by the functions the requests of
   `rest-controller-requests.txt` enter (`tools/estimate.py`): a set leaving one of them
   unreached is no bound.
2. Build the set where it cuts the module by 10% or more within the budget (200 M joins, not
   raised; the fine walk's share is to be as small as closes it). `hello-mvcfn-spring` stays
   closed, no module grows, and a program it does not close keeps its bytes.
3. Say of `WebMvcApplication` and `examples/java/mvcfn` whether the same set closes them.

Closed where no sound set closes it: the numbers and the reason go to `.kb/startup-image.md`.
