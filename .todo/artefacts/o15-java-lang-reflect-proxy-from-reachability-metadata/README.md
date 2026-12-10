# `java.lang.reflect.Proxy`: what each behaviour rests on

Nothing here was read off a JDK's or GraalVM's sources. A behaviour is either the API
specification's (Java SE 25, `java.lang.reflect.Proxy`, `InvocationHandler`,
`UndeclaredThrowableException`; GraalVM's Reachability Metadata page for the entry's form) or
what the probes under `probes/` printed on JDK 25.0.5.1 and Oracle GraalVM `native-image`
25.0.5.1 (2026-12-10).

## The probes

Each is one program; `probes/outputs/jdk/<name>.out` is what JDK 25.0.5.1 printed
(`java -XX:-ShowCodeDetailsInExceptionMessages <name>.java`, so that a `NullPointerException`
carries no text of the JDK's code).

| Probe | Asks |
| --- | --- |
| `Calls` | the arguments, the answers and their conversions (`null` for no argument, boxes, `null` or another class answered for a primitive or a reference) |
| `Thrown` | what a call throws for what the handler throws, by the `throws` clauses of every method of the signature |
| `Methods` | which `Method` the handler is handed: two interfaces, an interface above, `Object`'s three, a generic interface, a default, a private and a static method |
| `Order` | the same where one signature has several return types, and what a list is refused with |
| `Signatures`, `Which` | the words and the order of the refusals; which of several conflicting signatures is named |
| `Classes` | a proxy class's name, modifiers, superclass, interfaces, `isProxyClass`, `getInvocationHandler`, its own members, the loader |
| `ClassesSubset` | `Classes` without what the subset does not have (a proxy class's own members, the loader's refusals) |
| `Annotated` | an annotation as a proxy, and a proxy of `ParameterizedType` whose handler calls the wrapped type's methods by reflection (the shape of Spring's type wrapper) |
| `packages/Packages` | the package and the modifiers of a proxy class of interfaces that are not public |
| `native-image/Native` | a list written as class literals, a computed list, entries of the three forms, a condition |

`probes/META-INF` and `probes/packages/META-INF` declare the lists the probes compute, so
that `rontolisp <name>.java` runs them from `probes/` (from `probes/packages/` for
`Packages.java`). `probes/native-image/outputs/` holds what the image printed with no
metadata (`none`), with `meta-new` (`new`), `meta-old` (`old`) and `meta-older` (`older`),
and the same program on the JDK (`jdk`); a refusal's help text is cut after its first
sentence.

## The specification's

- A proxy class is final, extends `Proxy`, implements the list in its order; `$Proxy` opens
  its name; it is public where every interface is, and otherwise not public and in the
  package of the interfaces that are not ("Package and Module Membership of Proxy Class").
- A call is the handler's `invoke(proxy, method, args)`; `args` is `null` for a method of no
  parameter and holds boxes for primitives; a `null` answer for a primitive return type is a
  `NullPointerException`, an answer of another class a `ClassCastException`
  (`InvocationHandler.invoke`).
- `hashCode`, `equals` and `toString` are handed with `Object`'s `Method`, whatever interface
  declares them again; the other methods of `Object` are `Object`'s.
- A signature several interfaces have is handed the `Method` of the foremost interface that
  contains it, directly or through an interface above ("Methods Duplicated in Multiple Proxy
  Interfaces").
- A checked exception that is not assignable to a type every method of the signature
  declares comes out inside an `UndeclaredThrowableException`; unchecked ones as they are
  (the same section; `InvocationHandler.invoke`).
- The restrictions `newProxyInstance` refuses with `IllegalArgumentException`: no interface,
  a sealed interface, an interface twice, interfaces that are not public in different
  packages, a signature whose return types none of which is assignable to all the others (a
  primitive type or `void` only with itself). `NullPointerException` for a `null` handler,
  list or element.
- `isProxyClass(null)` and `getInvocationHandler(null)` are a `NullPointerException`,
  `getInvocationHandler` of no proxy instance an `IllegalArgumentException`.

## Measured, where the specification says nothing

- The words of each refusal, and their order: each interface in the list's order (`<name>
  is not an interface`, `<name> is a sealed interface`, `repeated interface: <name>`), then
  `cannot have non-public interfaces in different packages`, then `methods with same
  signature <name>(<types>) but incompatible return types: ..` (`Signatures`, `Order`,
  `Classes`, `Packages`). `not a proxy instance` (`Classes`).
- "Foremost" walks an interface's own methods before those of the interfaces it extends,
  each in its `extends` order (`Methods`, `Order`: `C12`, `C21`, `Deep`, `Shallow`).
- The class is `jdk.proxy<n>.$Proxy<m>`, `public final`; `<package>.$Proxy<m>`, `final`,
  with an interface that is not public; a public interface nested in a class that is not
  public counts as public (`Packages`).
- `UndeclaredThrowableException`: its message is `null`, its cause the exception
  (`Thrown`).
- `native-image`: a list of class literals at the call or in the local variable given to it
  needs no entry; a computed list needs `{"type": {"proxy": [..]}}` in that order; a
  `typeReached` entry counts once the class is reached; `proxy-config.json` counts as an
  array of lists and as an array of `{"interfaces": [..]}`; one of its entries under a
  `typeReachable` condition did not count, reached or not.

## Where the subset answers differently (all four backends alike)

- `Methods`, `Order`: a JDK hands another `Method` than the foremost where the methods of a
  signature return different types or a bridge stands for one, and returns a wider answer
  through the wider interface; the subset follows the specification's rule and has one method
  a signature, so that call is a `ClassCastException`. A generic method's answer is not
  checked at the caller (`Order`, its last line).
- `Signatures`: which of several conflicting signatures the refusal names (`Which`: a JDK's
  choice follows neither the declarations nor the names).
- `Annotated`: the order of `getDeclaredMethods()`, an identity hash, and
  `isProxyClass` of a written annotation's class (`false`: an annotation is no proxy).
- `Calls`: the module words a JDK's `ClassCastException` ends with. `Thrown`,
  `ClassesSubset` and `Packages` print the JDK's lines.
- `Classes` is not run: a proxy class's own members (`getMethods`, `getConstructor`) and the
  loader's refusals are not in the subset.
