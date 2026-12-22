# The closed Spring Workers' SpEL, ASM and CGLIB behind guards the image's heap decides

Difficulty: High

## Why

Measured 2026-12-22 (`.kb/java-frontend.md`, "SpEL, ASM and CGLIB still standing"): code bytes
of SpEL / ASM / CGLIB left in the closed Workers, whose start-up ran where they were compiled
and whose code after it is folded over that heap:

- rest-controller `Application` Worker: 74,405 / 1,473 / 10,343 (86,221 B of 1,489,791 code;
  module 2,137,532 / 1,059,005 raw / gzip -9)
- spring-boot-webmvc Worker: 77,928 / 28,006 / 10,985 (116,919 B of 3,473,542; module
  5,011,998 / 2,458,065)
- hello-mvcfn-spring Worker: 0

In spring-di the two entries are behind run-time guards: `bd.hasMethodOverrides()` (CGLIB's
`createEnhancedSubclass`) and a bean definition's `beanClassName != null`
(`StandardBeanExpressionResolver.evaluate`). In a closed Worker those guards read objects of the
image: if no code that runs after the start-up can change what they read, the image decides them.

## Plan

1. Measure first, in the two Workers: the chains (caller to callee) that keep each SpEL / ASM /
   CGLIB entry, and the guard on each, and why the fold does not decide it (the value read is
   written by reachable code? a collection whose `add` is reachable through another receiver?
   an interface call whose receivers are not narrowed?). Write the list into `.kb`.
2. For the guards the image could decide: a general rule of the fold (no library's class
   names), e.g. a field of an image object that no code after the start-up can write for that
   object -- sized by what it costs the fold (CPU, counts) and what it drops. If a sound rule
   needs an analysis the fold cannot afford, measure that and say so.
3. Every Worker and component: the same answers (the README requests, the spec legs), raw not
   larger; list what shrinks.

## Exit

Done when the residual is dropped by a sound general rule, or measured as beyond one (the guards
and why recorded in `.kb`).
