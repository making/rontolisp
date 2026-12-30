# Session workflow: builds outside the reactor, the deploy job, cutting a release, the snapshot tag, long runs, shared `develop`, after-task checks

## Builds outside the root reactor

`./mvnw test` builds none of these; each needs something the core libraries may not have.

```bash
./mvnw -f docs-tool/pom.xml test               # the documentation site generator
./mvnw -f rontolisp-maven-plugin/pom.xml test  # the compile-src/main/lisp plugin
rontolisp-native/build.sh --test               # Cargo workspace (rustc >= 1.97): host shim + stub, then the Rust tests
./mvnw -f servlet-httpserver/pom.xml test      # the Servlet container (.kb/servlet-httpserver.md): no rontolisp at all
./mvnw -f jdbc-postgresql/pom.xml test         # the JDBC driver (.kb/jdbc-postgresql.md): no rontolisp at all, needs Docker
./mvnw -f rontolisp-java-wit/pom.xml verify    # @WitImport for Java programs (.kb/java-frontend.md, "WIT imports"): javac only
./mvnw -f rontolisp-java-wasi-config/pom.xml verify  # a WASI interface for Java programs, one module each (-config, -blobstore, -keyvalue): rontolisp-java-wit installed first
./mvnw -f servlet-httpserver-keyvalue/pom.xml test  # sessions in wasi:keyvalue (.kb/servlet-httpserver.md): servlet-httpserver, rontolisp-java-wit and rontolisp-java-wasi-keyvalue installed first
./mvnw -f servlet-httpserver-blobstore/pom.xml test  # Part.write in wasi:blobstore (.kb/servlet-httpserver.md): the same with rontolisp-java-wasi-blobstore
./mvnw -f servlet-httpserver-spring-boot/pom.xml test  # Spring Boot's web server (.kb/servlet-httpserver.md): servlet-httpserver installed first
./mvnw -f servlet-httpserver-spring-boot-starter-webmvc/pom.xml verify  # its starter, no classes: the two above installed first
./mvnw -f jdbc-spin-postgres/pom.xml test      # the JDBC driver over Spin's connection (.kb/jdbc-spin-postgres.md): rontolisp-java-wit and jdbc-postgresql installed first, needs Docker
./mvnw -f webmvc-fn-lite/pom.xml test          # WebMvc.fn on the Servlet API (.kb/webmvc-fn-lite.md): no rontolisp at all, beside Spring Framework
(cd examples/java/<name> && ../../../mvnw package)  # a Java example that uses a library (standalone, no parent), through the plugin's wasm goal: the deployed SNAPSHOTs
```

`rontolisp-maven-plugin` depends on the rontolisp artifact by coordinates, so a SNAPSHOT build
needs `./mvnw install -DskipTests` first, and its own `install` is what `MavenBuildE2eTest`
(`-Drontolisp.plugin.e2e=true`) needs. `rontolisp-native/` is the wasmtime precompile shim and
the runner stub a native executable is made of (`.kb/native-output.md`).

**A worktree beside others installs into a repository of its own** (checked 2026-11-19, Maven
3.9.16): `-Dmaven.repo.local=<own dir> -Dmaven.repo.local.tail=$HOME/.m2/repository` installs
the SNAPSHOTs into the own directory and reads everything else from the shared one, read-only.
`MavenBuildE2eTest`'s child builds get only `-Dmaven.repo.local`; export
`MAVEN_ARGS=-Dmaven.repo.local.tail=$HOME/.m2/repository` and they inherit the tail too.

**`git-commit-id` in a linked worktree walks the main one's untracked files** (JGit, for its dirty
flag): over five minutes with the scratch directories of `.claude/` there (2026-12-23).
`-Dmaven.gitcommitid.skip=true -Dgit.commit.id.abbrev=<id> -Dgit.branch=<name>` gives the build
the two values it reads.

`MavenBuildE2eTest` shells out to the Maven running it (`${maven.home}`) on its local repository
(`${settings.localRepository}`), and its offline jar fixture declares the
`maven-{resources,compiler,surefire,jar}-plugin.version` the module's pom pins -- all passed by
the module's surefire configuration. On 2026-10-07 the runner image `ubuntu-24.04`
20261004.327 moved `/usr/bin/mvn` to 3.10.0, and the test, then taking `mvn` from PATH
and each plugin's newest version in the local repository, picked `maven-jar-plugin` 3.5.1 -- a
jar without its dependencies, left by an online fixture build that only computed its lifecycle
-- so the offline `package` failed. The pinned versions are the ones the module's own `install`
executes in full, so the offline build resolves under any runner Maven. Rejected: pre-resolving
in the workflow (CI only, the local run stays broken) and dropping `-o` (network-bound, still
the PATH Maven).

`MavenBuildE2eTest#anExampleOfTheCheckoutBuildsToAWarAndAComponentThatAnswerAlike` (2026-11-23)
builds `examples/java/guestbook` online: it installs a copy of the checkout's
`servlet-httpserver` into the local repository first (`install -DskipTests
-Dmaven.javadoc.skip=true`, the sources jar the wasm goal reads included) and packages with
`-nsu`, so the component is compiled from develop's module, never a newer deployed SNAPSHOT.
The plugin's version is passed as `-Drontolisp.version` (the example's pom pins
`0.1.0-SNAPSHOT`). The example is copied alone, with no parent (l51). The checkout is `rontolisp.plugin.e2e.checkout` (`${project.basedir}/..`).

The root `e2e/JarMavenConsumerE2eTest` (`-Drontolisp.jar.e2e=true`) works the same way: the root
pom's surefire configuration passes `${maven.home}`, `${settings.localRepository}` and the
`maven-{resources,compiler,install}-plugin.version` properties, every child build runs with
`-Dmaven.repo.local`, and the consumer pom declares the resources and compiler versions. It runs
Maven offline and `install-file` needs the install plugin, which only `install` executes, so run
`./mvnw install -DskipTests` first. Reproduced 2026-10-08 with Maven 3.10.0 first on PATH and an
empty scratch repository seeded by `./mvnw install -DskipTests`: the old test failed on
`maven-resources-plugin:3.5.0` (3.10.0's default) not being in the repository.

## The deploy job

`ci.yaml` `deploy:` publishes on `./mvnw`, as every other job builds: the runner's `/usr/bin/mvn`
moves with the image. Found on 2026-10-08: on 3.10.0 every snapshot publish got HTTP 401 with
unchanged credentials. 3.10 binds a server's credentials to the origins declared for its id
(`maven.repository.credentialScope`, default `origin`), and the id `central` always has the
built-in Maven Central repository's origin `https://repo.maven.apache.org`, so credentials under
`central` never reach `central.sonatype.com`. Reproduced locally against a dummy settings file and
a local HTTP server (`-DcentralSnapshotsUrl=http://127.0.0.1:PORT/...`): 3.9.16 sends
`Authorization`, 3.10.0 does not and logs `Not using credentials of server 'central'`.

The Portal credentials therefore live under `sonatype-central`, the `publishingServerId` of every
publishing pom and the id in each deploying workflow's settings; they must agree. Under 3.10 an id with no
declared origin still gets its credentials, with a warning. When the wrapper reaches 3.10, add
`<repositoryOrigins><repositoryOrigin>https://central.sonatype.com</repositoryOrigin>` to that
server (3.10 `strict` scope refuses it otherwise); 3.9.16 rejects the tag with a settings warning,
so it is not there yet. Rejected: `-Dmaven.repository.credentialScope=id` (turns the scoping off)
and `<repositoryOrigins>` on `central` (also hands the Portal token to `repo.maven.apache.org`).

**The side modules deploy from their own workflows** (2026-11-22): `servlet-httpserver`,
`servlet-httpserver-keyvalue`, `jdbc-postgresql`, `rontolisp-java-wit` and each
`rontolisp-java-wasi-*` (the dependencies of the other modules and of the examples, published so
their artifacts resolve; the wasi ones since 2026-11-30, their first deploy not yet observed)
each have a `deploy` job in their workflow, after its test job, on a push. A wasi module's job
installs `rontolisp-java-wit` from the checkout first. `webmvc-fn-lite` (`am.ik.spring`, l32; the group was `am.ik.webmvc` until 2026-11-23, l60, and that old
snapshot is no longer deployed) has the same job, copied from
`servlet-httpserver`'s: its first run published the snapshot (run 45015365504 on `154bee3fa`,
2026-11-22), so a new group under `am.ik` needs nothing set up. `jdbc-spin-postgres` (`am.ik.jdbc`, m24, 2026-11-25) has the
keyvalue module's job, its two dependencies installed from the checkout, and so has
`servlet-httpserver-blobstore` (2026-11-29; its first deploy not yet observed) and
`servlet-httpserver-spring-boot` (2026-12-13, `servlet-httpserver` installed from the checkout; not yet observed either), and `servlet-httpserver-spring-boot-starter-webmvc` (2026-12-14, both installed; `verify` in the place of the tests). Chosen over steps in `ci.yaml` `deploy:` because a
change to one module runs only its workflow, each deploys after its own tests, and the move to
repositories of their own (`.todo/l07`) takes the workflow file whole; the Vault, JDK and settings
steps are repeated four times for that. The pom does the rest, in one lifecycle (`-Psign deploy`):
the sources and javadoc jars are bound to `package` (the core and the Maven plugin bind them in
the `sign` profile, as no other build of theirs makes them), and `-Psign` binds `gpg:sign` to
`verify`. Locally `-Psign -Dgpg.skip install` is that job minus the signature and the upload.

**Never name goals before `deploy`** (`package gpg:sign deploy`): `deploy` is a second lifecycle, which
builds the core's jar and exec jar again after they were signed (`version.properties` carries the
time of the build). Measured 2026-12-28 on the list `ci.yaml` had: the `.asc` of neither jar verified
against what was uploaded. A snapshot is never checked; Central refuses a release for it. With
`jar-no-fork` bound the second lifecycle fails outright (`We have duplicated artifacts attached`).

No order is enforced between the four: the keyvalue job installs its two dependencies from the
checkout, and the snapshot upload looks at no dependency.

Measured 2026-11-22 on `c3b6a52b6`: all four deploy jobs published (`am.ik.servlet` and
`am.ik.jdbc` are under the credentials' namespace, snapshots enabled); the keyvalue job's first
try failed on HTTP 429 from `repo.maven.apache.org` while installing its dependencies and passed
on a re-run. An empty project depending on `servlet-httpserver-keyvalue` and `jdbc-postgresql`
with only `https://central.sonatype.com/repository/maven-snapshots/` added and an empty local
repository resolved all four `0.1.0-SNAPSHOT` jars (`dependency:resolve`, Maven 3.9.16).

Measured 2026-11-22 with `--java-snapshots` (l33): `--java-source-dep am.ik.servlet:servlet-httpserver:0.1.0-SNAPSHOT`
(plus `am.ik.spring:webmvc-fn-lite:0.1.0-SNAPSHOT`) runs `examples/java/guestbook` and `examples/java/mvcfn`
on the interpreter, the sources jar bringing `jakarta.servlet-api`'s through the pom. The keyvalue module did
not (`cannot read WIT wit/keyvalue.wit beside a file of a jar`) until l35 read a `@WitImport` WIT in its jar
(`.kb/java-frontend.md`, "WIT imports"): `--java-source-dep am.ik.servlet:servlet-httpserver-keyvalue:0.1.0-SNAPSHOT
--java-snapshots` alone, its pom bringing the container, `rontolisp-java-api` and the Servlet API, compiles
`examples/java/guestbook` as a component importing `wasi:keyvalue/store@0.2.0-draft2` (2026-11-22, the
`20261122.093224-1` jar).

## Cutting a release

A release's version is its date in Japan, `YYYYMMDD`, about one a month, and every project goes out
under it. develop keeps its SNAPSHOT version: a release is a commit on top of one of develop's
that only its tags reach.

Vault's role `cicd` accepts a tag's run beside the branches' (`bound_claims`, `sub`):
`repo:making@106908/rontolisp@1472673073:ref:refs/tags/*`.

1. Pick a commit of develop whose CI is green.
2. `.github/scripts/cut-release.sh [YYYYMMDD [COMMIT]]` (default: today, `origin/develop`), from any
   checkout: it writes the commit and the tags `YYYYMMDD` and `lispresen-YYYYMMDD` into the
   repository, touches no working tree, pushes nothing and prints the push.
3. Push both tags as printed, with a user's credentials: a tag GITHUB_TOKEN pushes starts no
   workflow, and more than three tags in one push start none (never `--tags`).
4. Watch the `Release` run (`gh run list --workflow release.yaml`), two to four hours. Its first job,
   `check`, fails within a minute where Vault refuses the tag.
5. A job failed for a reason outside the tree: `gh run rerun <id> --failed`, never the whole run
   (binaries built again have other digests than the published plugin carries).
6. The tree is at fault: while `central` has not passed nothing is public, so delete both tags on
   origin and here, fix develop and cut the same date again. Once it passed the version is
   final, and the fix is a release of a later date. The script refuses a date whose tags exist.
7. `release` alone is refused: `gh run download <id> -p 'rontolisp-*'`, `gh release create YYYYMMDD
   --verify-tag` with the four files, then `gh workflow run lispresen.yaml --ref YYYYMMDD` and
   `gh workflow run pages.yaml --ref develop`.

`release.yaml`: `check`, then `ci` (all of `ci.yaml` but what publishes a snapshot) and `modules` (the
tests of the other twelve projects), then `central`, `release` (the GitHub release, "Latest"),
`lispresen` (`lispresen.yaml`, which downloads that release's binaries) and `pages` (`pages.yaml` on
develop, so the manual names the new version). Nothing else runs on a tag, and nothing is
published before everything passed.

- **One deployment holds every project of Maven Central**, through the reactor
  `.github/release/pom.xml`: Central validates and publishes a deployment as a whole, so no
  release is ever half out. The limits per organisation and month (hard after a grace of 30
  days) count publish operations too: 7 at the 90th percentile, beside 1,167 files and 78 MB
  (central.sonatype.org, "Maven Central Publishing Limits", 2026-12-28). A release is one
  operation, 336 files and 34.0 MB; a deployment a project would be 14 operations. The script
  refuses a reactor that misses a project with the publishing plugin.
- **The size is the limit that binds**: 80 MB a month for the organisation (the Usage Center,
  2026-12-28), its other projects included. The core is 30.5 of the 34.0: the jar 17.1 (13.6 on
  2026-11-25), the sources 12.9, the javadoc 0.4. Two things stay out:
  - The executable jar, 18.9 MB: only GitHub's releases carry it. `maven-shade-plugin`'s
    `outputFile` attaches nothing, so no deploy has it. Nor has a snapshot's, which would offer
    what its release lacks; nothing here names an `exec` classifier. The dependency-reduced pom
    is still written (3.6.2, against the parameter's documentation) and is the one published,
    without a dependency; without JLine the jar's REPL is a plain prompt.
  - The implementation's javadoc: 9.0 MB for every package, 2.0 of them `-use` pages. The `sign`
    profile's `<subpackages>` names the packages a Java program does: `am.ik.rontolisp.runtime`
    (`doc/en/guides/jvm-library.md`, `java:handle`, `java:view`) and `am.ik.rontolisp.cli`
    (`JvmSourceCompiler` in `doc/en/compiling/warnings.md`; the Maven plugin compiles through it
    and `WasmSourceCompiler`). An option's type elsewhere, `OptimizeLevel`, is named in full and
    has no page.
- Measured and not taken (2026-12-28): the resources the sources jar repeats from the jar, 3.0 MB;
  the classes' local variable tables, 1.9 MB.
- **The tag's workflows are the ones of its own commit**: nothing older than `release.yaml` can be
  released, and a fix of a workflow needs a new commit, not a re-run.
- **A release's job names no `target_commitish`**: GITHUB_TOKEN is refused one whose workflows
  differ from the default branch's tip (GitHub's REST reference, "Create a release"), and
  develop moves while the run lasts. With the tag there GitHub ignores it anyway.
- **A test takes this repository's modules from the checkout.** On a release's commit their version
  is in no repository yet: a leg that leaves one to the deployed SNAPSHOT passes on develop and
  fails here. `MavenBuildE2eTest`'s three legs on the checkout's examples pass on a cut commit
  (2026-12-28).
- **No document names a version to edit each month.** The assets' names carry none
  (`rontolisp-exec.jar` too), so a download is `releases/latest/download/<asset>`, always the
  newest release's. A Maven coordinate is `{{rontolisp-release}}` in `doc/**`, which the site's
  generator fills in, and `VERSION` in a README, beside a link to its artifact on Central
  (`.kb/documentation-site.md`, "The newest release's version"). The snapshot (its release,
  `--java-snapshots`, a plugin repository) is named only as what develop holds, and by
  `examples/java`, which builds with the checkout's. lispresen's release is never "Latest",
  so its executables keep the snapshot's URL; its skill's JVM build takes the sources from
  the tag of the jar's version, as develop's may need a newer rontolisp.
- What the script rewrites: every pom, and elsewhere `target/rontolisp-<version>-exec.jar` and
  `am.ik.*:<artifact>:<version>`. The snapshot's own URLs, lispresen's golden deck and what was
  measured stay.
- Checked 2026-12-28 without publishing, on a commit the script cut: `-f .github/release/pom.xml
  -Psign deploy` with a throwaway key against a local stand-in for the Portal, in a network
  namespace with loopback only (`unshare -rn`): one bundle, each of the 14 projects with its
  jar, sources, javadoc and pom, every signature and checksum right, every pom with what
  Central requires; again with every component published, it uploaded nothing and passed
  (`-DignorePublishedComponents=true`).
- The first, `20261229` (run 52534658000), passed on its 8th attempt after 5 h 45 min: seven
  ended with a macOS job no runner took ("A job no runner took"), and no other job failed.
  The jobs themselves add up to 3 h 20 min, `central` 44 minutes of it.

## The snapshot tag

`ci.yaml`'s `release` and `lispresen.yaml`'s `release` move their snapshot tag
(`0.1.0-SNAPSHOT`, `lispresen-0.1.0-SNAPSHOT`) in place through
`.github/scripts/move-snapshot-tag.sh`; the release is updated, never recreated (the comment in
`ci.yaml`), so an asset the job no longer uploads stays, stale, until `gh release delete-asset`.
GITHUB_TOKEN cannot hold the `workflows` permission, and GitHub refuses it any ref at
a commit with a `.github/workflows` file added or changed relative to the DEFAULT BRANCH's tip
(403 `Resource not accessible by integration`). Measured 2026-10-24: lispresen's run of
`71a37b3ef`, itself a workflow change, moved its tag while it was the tip; `a3de5305a`'s runs
were refused once `770fedc35` changed `ci.yaml` behind them; `0ee4585f2` moved while the tip
already had `lispresen.yaml`, which it lacked (a file only the tip has is no refusal). The
old-to-new diff is not what is checked. So a run that a workflow change overtook publishes
nothing and passes: a newer run of the same workflow publishes, and with none the script
dispatches one on the branch. A run older than the tag's commit publishes nothing either. Only a
token with `workflows` (a GitHub App or PAT secret) would let every run move the tag.

## A job no runner took

GitHub cancels a job no hosted runner takes within 15 minutes and does not retry it: conclusion
`cancelled`, no steps, no log, the run `failure`. Only the job's annotation says why (`gh api
repos/OWNER/REPO/check-runs/<job id>/annotations`): `The job was not acquired by Runner of type
hosted even after multiple attempts`, beside a notice of macOS arm64 capacity constraints.
Measured on `macos-latest` on 2026-12-21 (run 50833263061, `native-stubs` and `native-image`) and
2026-12-22 (run 50919904879, `native-image`); the tree is not at fault, and `gh run rerun <id>
--failed` got a runner at once hours later.

`rerun-unacquired.yaml` does that re-run by itself, up to the 6th attempt, when no job of the run
failed on its own (`.github/scripts/rerun-unacquired.sh`; `DRY_RUN=1` prints the decision for a
past run). It is a `workflow_run` workflow, so the default branch's copy is the one that runs, and
a new workflow with a macOS job has to be added to its list. Observed 2026-12-29 on the release
`20261229` (run 52534658000): attempts 2 to 6, each within half a minute of the one before; the
macOS pool stayed short, and two more by hand got there.
Rejected: pinning `macos-15` or `macos-26` (reported to draw on the same arm64 pool), and
publishing without the macOS binary (the release would mix two commits' assets).

## Waiting for a long run

**Never detach a test run and end the turn to wait for it.** Nothing wakes up to read the
result -- a stall indistinguishable from a crash. Block in the foreground on the process:

```bash
./mvnw ... test > run.log 2>&1 &          # or an already-running build
tail -f --pid=$! /dev/null                 # blocks until it exits; raise the tool timeout
echo "exit=$?"; grep -E 'BUILD (SUCCESS|FAILURE)' run.log
```

Three ways a run reports green when it is not:

- **Two maven runs in one worktree** corrupt `target/` and void BOTH results. One run per tree.
- **Editing `src/` while a run is in flight**: the compile phase saw a mixed tree. Freeze the
  sources until it finishes.
- **A truncated run looks clean**: an orphaned build from an earlier interrupted turn can kill
  it early, leaving zero failures and a short report set. Count
  `target/surefire-reports/*.txt` -- a full `./mvnw test` writes ~280 -- and check the exit
  code, not just the failure counts.

With subagents, the PARENT runs the suite (capturing the exit code) and hands the summary
back; the worker is told not to invoke maven.

## Working alongside other sessions

Several sessions push to `develop` at once, so what you tested is not what you push.

- **Take upstream in once, immediately before the final test run** (`git fetch origin`,
  `git merge origin/develop`), so the suite runs over the merged tree.
- **A merge AFTER that run does not require re-running the suite.** Merge, push, let CI cover
  the combination.
- In a worktree, `develop` is held by the main tree: `git fetch origin` ->
  `git merge origin/develop` -> `git push origin HEAD:develop`, retried from the fetch if the
  push is rejected.
- A semantic conflict passes `git merge` cleanly. When both sides touched one mechanism, read
  the other side's diff before pushing.
- **Claim a `.todo/NNN` number, never pick one**: `.todo/claim-number.sh "<why>" [count]`.
  Reading `.todo/` for the highest number cannot work -- two differently-named `NNN-*.md`
  files MERGE cleanly, so a duplicate survives (633 and 634 both happened on 2026-09-02). The
  counter is one file, `NEXT`, on the orphan branch `todo-seq`: claiming is a push to it, so
  racers fight over the same file and git rejects the loser, which retries. It also reads
  develop's live files and `.todo/history/` rows on every claim and skips anything taken, so
  a number filed without the script heals itself -- do NOT cross-check by hand. `todo-seq`
  shares no history with `develop` and must never be merged into it. Row format and the
  duplicate rule: `.todo/.history.md`.

## Java backslash-u rule

javac preprocesses `\u` everywhere, comments included: a raw `\u` without four hex
digits is an `illegal unicode escape` compile error, and a raw `\uXXXX` silently
translates (in a comment the formatter then writes the translated character back,
mangling the line; in a string literal it changes the value). b47 hit both in a javadoc
and a test comment. So: never write a raw `\u` in a `.java` file outside a string
literal -- use `\\u` (a doubled backslash shields it, even in comments) or words like
`backslash-u`. `RawBackslashUTest` pins this: it scans `src/main/java` and
`src/test/java` for an odd-backslash `u` outside string/char/text-block literals and
fails with the rule. It stays out of `src/web/java` and `src/native/java`, so the
`-Pweb`/`-Pnative` lanes are unaffected.

## Repository history

On 2026-11-26 the public history was rewritten into one commit, `37bdeb724` (tree identical
to the old `10087239d`). The old history is the private `making/rontolisp-archive`, the
local remote `archive` (push disabled): old commit IDs in `.kb`/`.todo` resolve with
`git show <id>` locally and in the archive repository, not on `making/rontolisp`. The
`.todo/history` links of earlier rows were repointed to the archive. Never push an
`archive/*` ref or a branch based on one to `origin`: it re-publishes the whole old history.

## After task completion

- Format Lisp: `java -jar target/rontolisp-0.1.0-SNAPSHOT-exec.jar format examples/ src/main/resources/ size-report/programs/ bench-report/programs/`
- A GUI change (`objc:`/`appkit:`, `RontoLispCli.main`'s thread hand-over, the embedded JVM
  blob) is verified by hand with `examples/macos/counter.lisp` on `java -jar`, the native
  binary AND the compiled outputs (`-o Counter.class --class-name Counter` under
  `java Counter`, `-o counter.jar` under `java -jar`) -- no test opens a window.
- Web profile: `./mvnw -Pweb compile` whenever `src/web/java` or a signature it overrides
  changed. Run it AFTER the test suite (or `clean` in between): it leaves the web source set
  in `target/classes`, and a later `./mvnw test` without `clean` fails with
  `NoClassDefFoundError` on excluded classes -- not a regression.
- Native profile: `./mvnw -Pnative clean package -DskipTests` whenever `src/native/java` or a
  member it aliases or substitutes changed (`NativeSubstitutionsTest` pins the member NAMES
  from the JVM lane, not the bodies); a `--blas` change is verified on the binary it produces
  (`.kb/native-downcalls.md`).
- Native E2E (`.kb/running-backends.md`) whenever `ci-spec.yaml` or cross-backend output
  changed.
