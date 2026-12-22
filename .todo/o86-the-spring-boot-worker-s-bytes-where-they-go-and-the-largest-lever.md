# The Spring Boot Worker's bytes: where they go, and the largest lever

Difficulty: High

## Why

`examples/cloudflare-workers/spring-boot-webmvc`'s Worker is the largest deployed module:
5,015,992 raw / 2,458,923 gzip -9 at `98ef1c757` (`--optimize=closed`, start-up image `all`).
The three closed Spring Workers' measurements so far are per lever (the start-up image, the
guards SpEL, ASM and CGLIB stand behind: `.kb/java-frontend.md`, "SpEL, ASM and CGLIB still
standing"); none says where the Boot Worker's five megabytes go as a whole.

## Plan

1. A census of the Boot Worker's module at the current tree: code by origin (Spring Boot,
   Spring Framework, logback, Jackson, Tomcat-free servlet layer, rontolisp's run time, the
   Java library subset), the data section (the start-up image's heap by class, strings,
   literals), types, globals, tables, the start function. Record it in `.kb` with the
   commit, as a table that sums to the module.
2. From the census, the levers that are general (no rule naming a library's class): what the
   image's heap holds that no reached code reads, code reached only from a value the image
   decides, duplicated bodies, encodings. Size each before making it.
3. Make the largest ones whose answers stay the same on a JDK and the four backends. Each
   kept or rejected lever's bytes go in `.kb`.

## Exit

Done when the census is recorded and every lever worth more than 1% of the module is made
or measured not worth it. The other Workers (hello-servlet, hello-mvcfn-spring,
mvcfn-spring, rest-controller) are not larger.
