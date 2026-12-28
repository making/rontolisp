# The install docs name the snapshot where a release is there to install

Difficulty: Low

Start once the first release is out (`.kb/session-workflow.md`, "Cutting a release"): `releases/latest` answers
404 until then.

The rule: no document names a version that has to be edited each month.

## Plan

1. Downloads: `https://github.com/making/rontolisp/releases/latest/download/<asset>`, the assets being
   `rontolisp-darwin-arm64`, `rontolisp-linux-amd64`, `rontolisp-linux-arm64` and `rontolisp-exec.jar`, and the
   snapshot's release as the way to what develop holds: `README.md`, `doc/{en,ja}/getting-started/build.md`, the jar
   in `lispresen/skills/lispresen/SKILL.md`.
2. lispresen's executables keep the snapshot's URL (`lispresen/README.md`, the skill): "Latest" is rontolisp's
   release, so no URL names the newest of lispresen's. Say that each release has one, `lispresen-YYYYMMDD`.
3. Maven coordinates: the first release's version, which stays valid, and where to find the newest (Maven Central).
   `doc/{en,ja}/compiling/maven-plugin.md`, `doc/{en,ja}/java/` (`servlet.md`, `spring-mvc.md`, `webmvc-fn.md`),
   `doc/{en,ja}/guides/java-interop.md` and the READMEs of `rontolisp-maven-plugin`, `servlet-httpserver-spring-boot`
   and `servlet-httpserver-spring-boot-starter-webmvc`. The snapshot repository and `--java-snapshots` are then only
   for the SNAPSHOT. The poms and READMEs of `examples/java` build with the checkout's SNAPSHOT and stay.
4. With no document left that downloads `rontolisp-0.1.0-SNAPSHOT-exec.jar`, drop that second name of the jar from
   `ci.yaml`'s `release`.
5. Run the commands as the documents have them on one platform, then `DocExamplesTest`, `PathCitationTest` and
   docs-tool's `DocGenTest`.
