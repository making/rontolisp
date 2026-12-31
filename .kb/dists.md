# Quicklisp-format dists (`ql:quickload`'s download half)

**Invariant: `eval/DistClient` is the ONLY thing that downloads a system, and it downloads
from a LIST of Quicklisp-format distributions rather than from Quicklisp.**
`LispEvaluator.askDists` and `LoadInliner.askDists` (`Ctx.dists`) ask it for `.asd`
directories; the rest is `.kb/asdf.md`.

Format, not vendor: distinfo (`name:`, `system-index-url:`, `release-index-url:`) ->
`systems.txt` (`project system-file system-name dep...`) + `releases.txt`
(`project url size md5 sha1 prefix file...`). Quicklisp and Ultralisp speak it identically.

## Installing and ordering
- `(ql-dist:install-dist NAME-OR-URL)` — known name (`quicklisp`, `ultralisp`) or distinfo
  URL; keyword options ignored (`AsdfSystems.checkIgnoredLoadOptions`); answers the NAME;
  a second install is a no-op keeping the first position.
- `--dist ultralisp` / `RONTOLISP_DISTS` — repeatable, COMMA-separated (a URL contains
  `File.pathSeparator`); `RontoLispCli.distSpecs`, a repeatable `CliOptionTable` entry.
- `ql:update-dist NAME` drops that dist's cached indexes; extracted releases are kept.
- **Search order = installation order, resolved PER SYSTEM** (`locate`, `collectProjects`).
  Quicklisp installs first UNLESS the spec list names it (`distNameOrNull`) — the whole
  ordering API. No `ql-dist:preference`.

## What is downloaded: what the search does not find
**`ql:quickload` is `asdf:load-system` with `quickloadDepth` up**: the two `locateAsd` answer a
missing `.asd` by asking the dists (`askDists`) and a second search. Under a quickload that is
`ensureAvailable`, whose failure is the quickload's error. So, as with Quicklisp's client:
- a system the search finds needs no dist: a project of its own, listed in none (rove's
  `run-system` quickloads the test system it runs, from the 2026-12-26 dist on), and with
  everything on the search path no request at all;
- a dependency the index does not name is found when the load first asks: `systems.txt` names one
  by its PRIMARY system (cl-smtp's `frugal-uuid/non-frugal` is listed as `frugal-uuid`), so
  `collectProjects` misses what a secondary system needs (`ironclad/prngs`). Not
  over-approximated there (every `P/...` entry's deps): that downloads each primary's test
  frameworks.

Pinned over the `secondaryDependencyDist` and `localProject` fixtures by
`LispEvaluatorQuicklispTest.onlyWhatTheSearchDoesNotFindIsDownloaded` and
`LoadInlinerTest.aProgramWhoseLoadDownloadsCompilesAndRunsOnJvm`.

## Any other load: `--fetch-systems`
**`asdf:load-system` and `:depends-on` reach no network unless the user says so** (user decision,
2026-12-31). Outside a quickload the question is `fetchMissing`, answered as `setMissingSystems` says:
- `FETCH`: `--fetch-systems` or `RONTOLISP_FETCH_SYSTEMS=1`. Any other value of the variable is off
  and any value on the option is refused, unlike this repo's other switches: what opens the network
  must not be `=0`, and the report spells `=1`.
- `SUGGEST`, the command line's default: the report names the option and that nothing was checked.
- `REPORT`, a client's default, and an evaluator without a client: neither, for a caller with no
  such option (`JvmSourceCompiler`/`WasmSourceCompiler` and so the Maven goals, the playground).

A name no dist lists and a failed download leave the system missing: the condition classes of a
missing system, the reason in the text. **The report is one text**, `AsdfSystems.notFound`: the
interpreter hands its tail to asdf.lisp's `:detail`, a compile path fails with the whole
(`LoadInlinerTest.aMissingSystemIsReportedInTheInterpretersWords`). `find-system`,
`:weakly-depends-on` and a compiled program's run time never ask. Every entry point:
`RontoLispCliStreamsTest.aLoadThatLacksASystemNamesTheOptionThatFetchesItAtEveryEntryPoint`
(`RontoLispCli.distClients` takes an in-memory dist).

## What a release contributes
- **Only the `.asd` files its dist index NAMES** (`releases.txt`'s trailing `file...`
  column, dirs added by `collectAsdDirs`) — a whole-tarball walk let a vendored snapshot
  (`iterate-release-*/ext/alexandria/alexandria.asd`) compete for that system name.
- Per DIRECTORY, not per file (`AsdfSystems.locate` asks each dir for `NAME.asd`).
- FALLBACK: a release whose index names no existing `.asd` gets the whole-release walk.
- **Directories SORTED within a release** (`addAsdDirs`), projects in dependency order —
  otherwise one lockfile gave two developers different programs
  (`.kb/emitted-output-determinism.md`).

## Identity and cache
- `ensureIndex` runs on the first lookup that REACHES a dist.
- Name resolution must not need the network: `distNameOrNull` takes a known name as
  written, maps a known HOST (`dist.ultralisp.org`, `beta.quicklisp.org`, ...) to its
  name, else slugs host+path; `distinfoUrl` canonicalizes a known dist to ONE URL.
- Root `<base>/<dist>/`, `<base>` = `RONTOLISP_DIST_HOME` or `~/.rontolisp`;
  `RONTOLISP_QUICKLISP_HOME` overrides the quicklisp directory alone. **Both env vars are
  read in `createDefault` and passed in as overrides, never inside `homeFor`** — a client
  built with an explicit base (every test) must not pick up the developer's cache.

- **Installs are atomic, because existence IS the "installed" mark** (`ensureProject`
  reuses any `software/<prefix>/` directory): a tarball extracts into a private
  `software/.staging-*` dir and the finished prefix dir is RENAMED into place;
  a failed or crashed extraction leaves no `<prefix>/` (a stale staging dir at worst,
  ignored), and losing the rename to another installer means using the winner's tree. The
  indexes are written temp + `ATOMIC_MOVE`, `releases.txt` before `systems.txt`. Before
  this, a truncated download or a second process quickloading at once (a concurrent
  `ClPostgresE2eTest` on a cold cache) saw a partial tree and kept it forever.
  Pinned by `DistClientTest.aFailedExtractionLeavesNoReleaseBehind...` /
  `aReleaseAnotherInstallerFinishedFirstIsUsedAsItIs`. A partial tree written by an older
  build is not detected; delete it by hand.

## The shared artifact layer (`am.ik.artifact`)
Language-independent (no rontolisp import, `PackageCycleTest`); DistClient is its first
consumer, the Maven resolver (`.kb/maven-resolver.md`) and the git fetcher build on it.
`ArtifactCache` (root = `RONTOLISP_DIST_HOME` / `~/.rontolisp`, read only in
`createDefault`; `area(name)` per consumer; `download(url, size, Checksum...)`),
`HttpDownloader` (a non-200 status is an `HttpStatusException`, `isNotFound()` for 404, so a
consumer searching several repositories tells "not here" from a failure), `Checksum`,
`Archives` (tar.gz incl. GNU `L` and PAX `path`; zip; `safeResolve`), `AtomicInstall`
(`installDirectory` via `.staging-*` + rename, `writeFile`). Layer and DistClient messages
name no operation; the two `askDists` prefix a quickload's with `QL:QUICKLOAD:`.
- **Verification: size + `file-md5`, never the `sha1` column.** Checked 2026-10-08: on
  Quicklisp (alexandria, split-sequence) and Ultralisp (4 releases) the archive's size
  and MD5 match the index; the archive's SHA-1 never does. Quicklisp's `content-sha1` is
  the SHA-1 of every regular file's bytes concatenated in sorted path order; Ultralisp's
  matches neither that nor a name+content variant. Checked before extraction, so a
  refused download installs nothing (`DistClientTest.aTruncatedDownload...`,
  `anArchiveWhoseBytesDoNotMatchTheIndexedMd5...`, `...IndexedMd5IsMalformed...`).
- **Timeouts**: connect 30 s, IDLE 60 s (no byte, headers or body; a slow large body is
  fine) -- `sendAsync` + a counting body subscriber, cancelled on a silent slice
  (`HttpDownloaderTest`).
- **zip**: refused without an end-of-central-directory record -- `ZipInputStream` reads a
  zip cut at an entry boundary as a complete shorter one (`ArchivesTest`).

## Compile path and browser
- `LoadInliner.distDirective` matches a literal top-level `ql-dist:install-dist` /
  `ql:update-dist`, applies it to `ctx.dists()` WHILE SPLICING (dists must be configured
  before the `quickload` forms below them) and consumes the form. Computed argument =
  hard error; NESTED occurrences rejected by both compilers in the same `case` as
  `REQUIRE`/`PROVIDE`/`ASDF_DEFSYSTEM`.
- Web profile: `Target_HttpDownloader` substitutes `get(String, HttpAccess)` (the only path to
  `HttpClient` and `ProxyTunnel`)
  and refuses every download; the consumer's prefix makes it land on its own call site
  (`QL:QUICKLOAD: downloading ... is not available in the browser playground`).
  `Target_Checksum` keeps the JCA `MessageDigest` lookup out of the image (why
  `Checksum` validates digest length from a table, not `MessageDigest`).

## Tests and docs
`DistClientTest` (fixtures write `{sums}`, filled by `DistTestSupport` with the served
tarball's size and MD5), `LispEvaluatorQuicklispTest`,
`LoadInlinerTest.installDistIsConsumedAtCompileTimeAndTheQuickloadBelowItUsesTheDist`,
`RontoLispCliTest.theDistsAndWhatIsFetchedFromThemReadTheOptionThenTheEnvironment`. **No
automated E2E hits the real network**; the four-backend Ultralisp check is manual, and so is
`--fetch-systems` with cl-postgres as a `:depends-on` from Quicklisp (2026-12-31). Docs:
`guides/asdf-systems.md`, `reference/functions/ql-dist-install-dist.md`,
`reference/functions/ql-update-dist.md`, `reference/packages.md`.
