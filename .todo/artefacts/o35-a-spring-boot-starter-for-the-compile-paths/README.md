# o35: the JDK behaviour the library follows

Probes in `probes/`, run with `java <File>.java` on JDK 25.0.5.1 (2026-12-14). The java-spec
cases pin the same behaviour with these outputs.

`Dec.java` -- `new InputStreamReader(InputStream, CharsetDecoder)`: a reported malformed input
mid-stream after the characters before it, `REPLACE` writing U+FFFD, a null decoder:

```
UTF8 hé java.nio.charset.MalformedInputException: Input length = 2 4 65533 i 55357 -1 NPE
```

`Dec2.java` -- the same at read sizes 1, 3 and 8, malformed mid-stream and at the end; bytes
reported stay reported on the next read, characters decoded beside them in that read are not
handed over:

```
1  java.nio.charset.MalformedInputException: Input length = 1 then  then java.nio.charset.MalformedInputException: Input length = 1
3  java.nio.charset.MalformedInputException: Input length = 1 then  then java.nio.charset.MalformedInputException: Input length = 1
8  java.nio.charset.MalformedInputException: Input length = 1 then  then java.nio.charset.MalformedInputException: Input length = 1
1 h|é| java.nio.charset.MalformedInputException: Input length = 2
3 hé| java.nio.charset.MalformedInputException: Input length = 2
8 hé| java.nio.charset.MalformedInputException: Input length = 2
```

`Rp.java` -- `RuntimePermission`'s two constructors, its empty actions, equality and
`implies`; the feature release of `java.version` and `java.specification.version`:

```
getClassLoader true true true 25 25
```
