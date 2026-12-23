# The Spring Boot Worker's bytes: a second census

Difficulty: High

## Why

o86 took the Spring Boot Worker (`examples/cloudflare-workers/spring-boot-webmvc`,
`--optimize=closed`, start-up image `all`) from 4,959,485 to 4,035,870 B raw, and o89's
table by funcId to 3,991,630 / 2,044,102 (raw / gzip -9). Its census
(`.kb/spring-boot-worker-census.md`) was taken before most of those levers, so where the
bytes are now is not known. Raw bytes come first, gzip recorded beside them.

## Plan

1. Take the census again on the integration head with o86's tools
   (`.todo/artefacts/o86-the-spring-boot-worker-s-bytes-where-they-go-and-the-largest-lever/`):
   code by family, the data pack's stream by kind, globals, tables, types. Record it in
   `.kb/spring-boot-worker-census.md` beside the old one.
2. Rank what is over 1% of the module (about 40 KB) and make the largest lever that leaves no
   Worker larger (hello-servlet, hello-mvcfn-spring, mvcfn-spring, rest-controller,
   spring-boot-rest-client, Boot) and the corpus (the Java examples, size-report, ci-spec)
   no larger. Already measured and not worth it: o86's "under 1%" list, o03's Left, o89's
   Levers (`.todo/o89-a-first-request-s-bodies-still-compiled-whole.md`); SpEL, ASM and CGLIB still standing (`.kb/java-frontend.md`)
   is 116,919 B on this Worker and needs a rule no one has found.

## Exit

The census recorded and a lever over 1% made, or each candidate over 1% measured and
recorded as not worth it.
