# n31. A servlet's `Part.write` over `wasi:blobstore`

Difficulty: Medium

What m12 left (`.kb/java-frontend.md`, "`Part.write` of a servlet over blobstore"): an
upload a servlet stores with `Part.write(name)` goes to a file of the multipart
configuration's `location` (`servlet-httpserver/`'s `FormPart`), which a component has
through `wasi:filesystem` and a Cloudflare Worker not at all. `rontolisp-java-api` now
declares `wasi:blobstore@0.2.0-draft` (`Blobstore`, `Containers`, `Types`), answered by
wasmCloud on a component and by the glue over R2 on a Worker.

- Decide where a part goes instead: the container `location` names, `write(name)` the
  object `name`, or another rule a Servlet program can state without naming rontolisp.
- `servlet-httpserver` depends on nothing of rontolisp, so the seam is a strategy of the
  container's (as sessions are a `SessionStore`) and a module of its own beside
  `servlet-httpserver-keyvalue` implements it over `Blobstore`.
- The guestbook-style example: an upload through a form on a Worker (R2) and under
  `wash dev`, the same war under Tomcat writing a file; docs in `doc/en` and `doc/ja`.
