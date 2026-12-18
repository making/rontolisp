# `ControllerMappingReflectiveProcessor` registers binding hints for `ResponseEntity` itself in a `@RestController`

**Affects:** 7.1.0 (the code reads the same on `main`)

A handler method of a `@RestController` that returns `ResponseEntity<T>` gets binding hints for
`ResponseEntity` and for every type its properties reach, where only `T` is ever bound.

`ControllerMappingReflectiveProcessor#registerReturnTypeHints` asks first whether the class or
the method carries `@ResponseBody` and, if so, registers the generic return type as it is:

```java
if (AnnotatedElementUtils.hasAnnotation(returnTypeParameter.getContainingClass(), ResponseBody.class) ||
		returnTypeParameter.hasMethodAnnotation(ResponseBody.class)) {
	this.bindingRegistrar.registerReflectionHints(hints, returnTypeParameter.getGenericParameterType());
}
else if (HttpEntity.class.isAssignableFrom(returnTypeParameter.getParameterType())) {
	Type httpEntityType = getHttpEntityType(returnTypeParameter);
	...
```

So in a `@RestController` the `HttpEntity` arm, which registers the body type alone, is never
taken, and `BindingReflectionHintsRegistrar` walks `ResponseEntity`: `HttpEntity`, `HttpHeaders`
with each of its accessors, `HttpStatusCode`, `MediaType`, `MimeType`, `CacheControl`,
`ContentDisposition`, `HttpRange`, `HttpMethod`, `URI`, `Charset`, `Locale`, ... A `ResponseEntity`
is written by `HttpEntityMethodProcessor`, which hands only its body to the message converters,
so nothing reads those hints.

## Reproducer

`BindingHintsOfResponseEntity.java` (attached; `java -cp <spring-web and its dependencies>
BindingHintsOfResponseEntity.java`) registers the hints of one handler method,
`ResponseEntity<String> hello()`, declared in a `@RestController` and in a `@Controller`:

```
Rest: 24 types
  BindingHintsOfResponseEntity$Rest
  java.lang.String
  java.net.InetSocketAddress
  java.net.SocketAddress
  java.net.URI
  java.nio.charset.Charset
  java.time.Duration
  java.time.Instant
  java.time.ZonedDateTime
  java.util.List
  java.util.Locale
  java.util.Locale$LanguageRange
  java.util.Map
  java.util.Set
  org.springframework.http.CacheControl
  org.springframework.http.ContentDisposition
  org.springframework.http.HttpEntity
  org.springframework.http.HttpHeaders
  org.springframework.http.HttpMethod
  org.springframework.http.HttpRange
  org.springframework.http.HttpStatusCode
  org.springframework.http.MediaType
  org.springframework.http.ResponseEntity
  org.springframework.util.MimeType
Plain: 2 types
  BindingHintsOfResponseEntity$Plain
  java.lang.String
```

## What it costs

For a small Spring MVC application (one `@RestController`, one `@ExceptionHandler` method
returning `ResponseEntity<String>`) processed ahead of time, the generated
`reachability-metadata.json` is 28,268 bytes with 96 reflection entries and 169 registered
methods; with that method returning `String` under `@ResponseStatus` it is 12,844 bytes, 77
entries and 47 methods. Every registered accessor of `HttpHeaders` is compiled into the image.

## Suggested change

Ask the `HttpEntity` question first, so that the entity type is registered whether or not the
class carries `@ResponseBody`; the same order would suit `registerParameterTypeHints`' `HttpEntity`
arm, which is already apart from the annotated parameters.
