# Raw types, C-style array dimensions, hexadecimal floating literals, a variadic record component

Difficulty: Medium

Language gaps spring-context 7.1.0's sources meet (census of `.todo/n47`, file and count from
`.todo/artefacts/n47-spring-context-di-program/census-2026-12-01.txt`). javac 25 accepts every
site; the subset refuses each where it is lowered. Language rules come from the JLS; behavior
checked by probes on JDK 25 (`.kb/java-frontend-provenance.md`).

- **An array dimension after a variable's name** (`Class[] types`, written `Class types[]`;
  JLS 10.2): 36 sites, `ConfigurationClassEnhancer` 14, `CglibAopProxy` 10,
  `CglibSubclassingInstantiationStrategy` 8, `ObjenesisCglibAopProxy` 3, cglib `Enhancer` 1.
  Locals, fields, parameters, and a method's `int f()[]`.
- **A hexadecimal floating-point literal** (`0x1p-53`, JLS 3.10.2): 17 sites, `NumberUtils`.
- **A variable arity record component** (`record R(String... names)`, JLS 8.10.1): 6 sites,
  `MethodDescriptor`, `DisposableBeanAdapter`, `AbstractAutowireCapableBeanFactory`.
- **Raw types and unchecked conversion** (JLS 5.1.9, 4.8): a raw `List` / `Map` / `Comparable`
  / `Iterator` / `EnumSet` taking an `Object`, a raw `new TreeSet<>(..)` / `TreeMap<>`, a
  lambda returning a raw type: `AbstractNestablePropertyAccessor` 7, `CollectionFactory` 4,
  `PathMatchingResourcePatternResolver` 4, `Nullness`, `DefaultListableBeanFactory`,
  `Indexer`, `StandardTypeComparator`.
- **Two single** (`PlaceholderParser`: `reference to PlaceholderResolutionException is
  ambiguous`; `ComponentScanAnnotationParser`: an anonymous subclass calling a protected
  constructor of `AbstractTypeHierarchyTraversingFilter` reported as `has protected access`):
  read each against javac first; each may be a resolution bug rather than a gap.

Done: each form a case of `src/test/resources/java-spec.yaml` (extend an existing case where
one covers the area), run on the four backends; the census of n47 re-taken without these lines.
