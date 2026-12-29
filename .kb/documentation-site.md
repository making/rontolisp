# Updating the Documentation Site

The manual is Markdown under `doc/<lang>/**`, rendered to `web/dist/docs` by the standalone
`docs-tool/` generator and published by `.github/workflows/pages.yaml`. It reuses the browser
playground's WebAssembly runtime, so `lisp` and `scheme` examples run in-page.

## Layout
- `doc/<lang>/nav.yaml` = sidebar/order; `doc/assets/docs.css` + `docs.js` = theme and
  runnable-cell wiring. Adding a `doc/<lang>/` with a `nav.yaml` auto-creates its site (`en` is
  default and gets the `/docs/` redirect).
- **The book measure belongs to the prose, not the article** (`docs.css`): `article.markdown`
  fills the column and each flowing child is capped at `--content-max` (68ch), `table` exempt —
  capping the article hides the Result column of `Function | Example | Result` tables. Code in
  a cell wraps (`a.fn-link` stays `nowrap`); `table:has(a.fn-link)` pins 22%/30%.

## Catalogs and subpages
- A catalog directory (`reference/functions/`, `reference/macros/`, `reference/special-forms/`)
  holds a `_catalog.yaml` (categories -> ordered `{slug, name}`) plus a table index page;
  docgen renders one page per entry with prev/next and auto-links each name in the index table.
- A category may override the top-level `index_page:` (`Catalog.Category.indexPage`) — how ONE
  `reference/functions/_catalog.yaml` backs 14 per-package table pages — and may point outside
  the catalog directory; `DocGen.generateLanguage` validates every `index_page` resolves.
- An optional top-level `label:` (`Catalog.label`) marks a catalog whose names collide with
  another's (`label: Scheme` on `scheme/reference/`, whose `car` is not `reference/functions/car`):
  the search index carries it as `"l"` and `docs.js` shows it beside the hit's title; the skill's
  operator index titles the catalog with it. A detail page at an index page's path is refused.
- A nav entry may own `subpages:` — rendered like catalog detail pages but absent from the
  sidebar; every descendant highlights its TOP-level ancestor's row (`DocGen.renderSubpages`'s
  `topDocPath`, threaded unchanged, versus `parent`/`backlink`, recomputed per level). A
  subpage is not a catalog entry but CAN be a catalog's `index_page`. Every catalog
  `index_page` is pinned to a `file:` page in the matching `doc/<lang>/nav.yaml` by
  `CatalogIndexPageTest` in the root suite, so a stray entry fails on every push
  without anyone having to build `docs-tool/`.

## Code-fence conventions (`DocExamplesTest`, docgen's `RunnableBlockTransformer`)
- ` ```lisp ` = runnable, self-contained "Run" cell; must not throw. Annotate `; => value`
  (prin1 form) to show + assert, or follow with a plain ` ``` ` block to assert stdout.
- **Every** `; =>` is asserted, on every page of every tree. An annotation belongs to a
  TOP-LEVEL form (after it on its line, or on the comment line just below); one written inside
  a form is checked against the whole form's value and will not match.
- A non-reproducible result (build timestamp, live headers, unseeded `random`) must not be an
  arrow — reshape it, comment it, or move to ` ```console `.
- **A live built-in package is not stable either**: a `; =>` listing what a shipped package
  holds goes red when an unrelated change adds a symbol — build the example's OWN packages.
  `do-symbols`' "sorted order" sorts on the OWNER-QUALIFIED spelling
  (`PackageResolver.accessibleSymbols`). An example's own package lists every symbol the
  example READ or interned under it (reading interns, `.kb/packages.md` "The member
  table"), parameters included -- filter by name rather than print the whole listing.
- ` ```scheme ` = a whole Scheme program on a fresh evaluator, stdout asserted by a following
  plain block. With any `; =>` in it, the block instead runs through a
  REPL session of its own, form by form, and each annotation is what that REPL echoes (the
  `write` text; nothing for a definition or an effect; several values joined by `, `).
  `exit` ends the block keeping its output. A ` ```stdin ` block right before a ` ```scheme `
  block is its standard input (every other block reads an empty one). A first line
  `; file: NAME` makes the block the file `NAME` for the page's other Scheme blocks.
- **Both kinds are Run cells, and the browser runs what the test checks.** `RunnableBlockTransformer`
  tags a cell `data-lang`; a `scheme` cell carries its stdin block as a hidden
  `textarea.cell-stdin` and a `; file:` block stays static. A ` ```clojure ` cell is the
  scheme shape exactly (fresh interpreter, the stdin block, the `; =>` session rule; no
  `; file:` blocks in the Clojure tree). `docs.js`'s `evalCell` picks
  `rontoSetLanguage`, then `rontoEval` (lisp: the page's shared interpreter) or, for scheme
  and clojure,
  `rontoRunProgram` / `rontoRunSession` (a fresh interpreter; the `; =>` rule is restated
  there) after `rontoPutFile`-ing the page's file blocks. Those calls are
  `eval/PlaygroundRepl`'s `run` / `transcript`, and `DocExamplesTest` runs both through
  `run` too (`.kb/source-language.md`, "The browser").
- **The cells run in a Web Worker, never on the page's thread** (`docs.js`: the playground's
  `ronto-worker.js` beside the runtime, started at the first Run; 2026-11-19). A cell's Run
  button is Stop while it runs: it ends the worker, and the next Run starts a fresh
  runtime (1.3 to 1.5 s measured, the Lisp cells' definitions gone -- what "Reset runtime"
  does too). Until then a cell ran on the page's thread: the runtime's start blocked it
  1.4 s and a program that never ended froze the tab. The worker brokers no fetch for
  this page (`ronto-worker.js?fetch=broker` is the playground's), so a cell's
  `rontolisp:fetch` is the worker's synchronous request. A cell shows standard error too,
  in the order written. Every Run cell of `doc/en` (2,051 pages) was run in node on the
  image before and after: three Java cells differ (the warning shown, the two HTTP
  examples saying why not) and none hangs. Measured again 2026-11-30 (2,361 pages, node, the
  k10 driver: `page.js`/`pages.sh` of the k10 artefacts): no cell hangs and none ends with a
  JavaScript exception (9 pages did, an `Error` of the image escaping `RontoPlayground.shown`).
  What still does not run says why in words: 42 Java interop cells (`.kb/java-interop.md`,
  "Browser playground"), 17 sockets and serving, 13 `ffi:`. Node has no synchronous XHR, so its
  14 fetch cells fail there only; in Chrome a fetch's await answers. Measured again 2026-12-23
  (2,939 Run cells of `doc/en`, node, a cell runner walking the fences as `docs.js` does): 112
  ERROR answers, the 9 Scheme file cells among the 121 before included and gone. The
  interpreter's file primitives go through the SourceLoader and `UploadedFiles` is their
  writable in-memory store (`.kb/read-load-streams.md`), so every Scheme file cell runs; the
  image's `Files.newOutputStream`/`newInputStream` already worked for binary, which is why
  `open-binary-output-file` ran before. The Clojure future pages run.
- ` ```starlark ` = a whole Starlark program on a fresh evaluator, stdout asserted by a
  following plain block (`DocExamplesTest`, through `PlaygroundRepl.run`), and a Run cell
  doing the same (`rontoRunProgram`; the stdin block rule as scheme). No annotation: its
  comment is `#`, and `docs.js` never takes it to `rontoRunSession`. Only a fence at column
  0 is checked, and an indented one would not parse anyway.
- ` ```java ` ON A PAGE UNDER `java/` = a whole program in the experimental subset of the Java
  language (a compact source file, or classes the first of which has the `main`), stdout
  asserted by a following plain block (`DocExamplesTest`, through `PlaygroundRepl.run`). On
  any other page it is host code for the JVM backend's interop and is not run. A Run cell on
  those pages only (`RunnableBlockTransformer.transform(html, javaSubset)`, `DocGen` passing
  whether the page's path holds `/java/`), run as the starlark cell is (`rontoRunProgram`,
  never `rontoRunSession`). A Java file that is no program (no `main`, read by a `.lisp`) goes
  in a ` ```console ` block, which nothing runs.
- ` ```console ` = static transcript or anything needing stdin/files/network or that signals
  (`read`, `open`, `load`, `with-open-file`, `error`, `rontolisp:fetch`); not executed.
  ` ```bash ` = shell. Plain ` ``` ` = expected output.
- Do NOT use dotted-pair literals (`'(a . 1)`) in `lisp` blocks — the reader rejects them.

## The newest release's version: `{{rontolisp-release}}`
A page writes `{{rontolisp-release}}` for it, in prose and in code: a Maven coordinate, a pom, a
jar's name. Both modes of docgen read every page through `Release.readPage`, which fills in
`--release YYYYMMDD`, so the site, its search and the skill agree and a release edits no page.
- **`pages.yaml` passes GitHub's latest release**, the one `releases/latest/download/<asset>`
  takes, and the last job of `release.yaml` runs `pages.yaml` again. Not the newest tag:
  `20261229`'s stood 5 h 13 min before Central had the artifacts, and a failed release leaves
  one. Not a file of the tree: that is a commit to develop each release. The tool looks
  nothing up itself: without `--release` (a local run) the pages say `YYYYMMDD`.
- `{{` is a page's own text too (a Clojure set of maps, a Mustache tag); `{{rontolisp-` is
  reserved, and one that is not this placeholder fails the build with the page's name.
- Nothing else fills it in. Not in a block `DocExamplesTest` runs, which reads the Markdown. Nor in
  a README or a `SKILL.md`, which GitHub shows as it is: a module's README writes `VERSION`, says
  with a link that it is the newest on Maven Central, and links to the manual's page on the site,
  where the version is filled in (the examples' build with the checkout and link to its pages).
- `PathCitationTest.noDocumentSpellsAReleasesVersion` fails on a date from the first release on
  in any of these; an example's date is an earlier one. The tree's own version passes: on a
  release's commit `cut-release.sh` has written it for the SNAPSHOT.

## Keep all languages in sync
Every doc change is mirrored across BOTH trees in the SAME commit: same file set, same heading
layout, **byte-identical fenced code blocks**. Only prose, headings, link text, `nav.yaml`
`title:`/`lang_name:` and `_catalog.yaml` category `title:`s are translated (slugs and operator
`name:`s stay identical). `DocExamplesTest` executes EVERY tree (`DOC_ROOTS`).

**Heading ANCHORS are the reference language's, in every tree.** `DocGen` records the
first-rendered language's heading ids per doc-relative path and replaces every other language's
POSITIONALLY (`alignHeadingIds`), so `[x](page.md#anchor)` is written once with the en slug. A
tree whose page has a different heading COUNT fails the build (`IOException` naming the file);
`DocGenTest.everyAnchorLinkResolvesInEveryLanguage` walks the generated site.

## Search: two JSON files per language tree
`SearchIndex` emits `<lang>/search-index.json` (paths, titles, signatures, every H1-H3 heading)
and `<lang>/search-body.json` (section bodies); `docs.js` prefetches the first on idle for
`Ctrl+K` / `/` and fetches the second on the first keystroke. Matching is plain **substring** —
deliberate (no segmenter for Japanese). Rank, cheapest first: operator name > page title >
signature > heading > body, then earlier offset.
The English `search-body.json` is 3.15 MB (2026-11-22): past snakeyaml's default limit on
a document (3 MiB of code points), which `DocGenTest`'s `loadJson` read it under -- two of
its tests had been red since the manual grew past it, and with them `pages.yaml`, whose
`package` runs them. The helper lifts the limit; nothing of the generator reads the file.
- A search never crosses languages: `<body>` carries `data-search-base`.
- **Both files are keyed by POSITION** (`pages[i]`, `pages[i].h[j]`), so EVERY heading is
  indexed including the `<h1>` repeating the title — skipping it made the trees' indexes
  diverge. Anchors come from `alignHeadingIds`. `DocGenTest` pins the shape. `fetch` needs a
  real origin — preview over `jwebserver`, not `file://`.
- `DocGenTest` reads both files with snakeyaml (JSON is YAML). **snakeyaml 2.3 threw
  `IndexOutOfBoundsException` when a surrogate pair straddled its 1024-char read** -- content
  placement alone (an unrelated page's edit moved `clojure/deviations.md`'s supplementary
  characters onto the boundary, 2026-10-24); 2.6 reads one char less and is the floor.

## Build and preview
```bash
./mvnw -f docs-tool/pom.xml -DskipTests package
java -jar docs-tool/target/rontolisp-docgen.jar --source doc --out web/dist/docs   # [--release YYYYMMDD]
cd web/dist && jwebserver -p 8000                                 # http://localhost:8000/docs/
```
`-Pweb -DskipTests package` refreshes the playground wasm (only needed to run cells), and
`node web/playground-check.js` checks the image it built: what its exports answer for a
Java program on the interpreter, one that starts threads (the compiled route), the
refusals and a compile button, under a time limit so that a program that never ends fails.
It is the image's only automatic check -- the JVM suite has threads and cannot run the
image's routes -- and `pages.yaml` runs it before anything is published.
Without a system Binaryen, `npm exec binaryen` supplies `wasm-as` (130 worked, 2026-09-19; put
its `bin` on `PATH`; the build takes ~3 min). The exports can be driven from node by
`vm.runInThisContext` of `rontoplayground.js` with `config.wasm_path` set and `fetch` answering
a file path; the cells and the playground page from `chrome-headless-shell` (Playwright's cache)
over CDP -- how `.todo/893` and k10 were verified; no committed test does this (every Run cell of `doc/en` in node, a page's cells and the
playground page in Chrome).
`-Drontolisp.doc.fix=true -Dtest=DocExamplesTest#fixShownResults` rewrites `; =>` / output
blocks in both trees (manual-only). `-Drontolisp.doc.only=java/jdbc,java/wit` keeps
`DocExamplesTest` to the pages whose path holds one of the texts. `docs-tool` is NOT in the
root reactor, so its own tests run only in `pages.yaml` (which builds it WITHOUT `-DskipTests`
on purpose) or via `./mvnw -f docs-tool/pom.xml test`. In CI `pages.yaml` builds playground,
then docs into the same `web/dist` (never deleting it), then the skill, then deploys.

## The agent skill (`docs-tool` `skill` mode)
`rontolisp-docgen.jar skill --source doc --out web/dist/skill [--release YYYYMMDD]
[--plugin DIR@VERSION]` writes `rontolisp/SKILL.md` + `rontolisp/references/**`, a `.tar.gz`,
a `.skill` zip, `rontolisp-full.md`, `VERSION`/`version.json` and an install page to
`https://making.github.io/rontolisp/skill/`.

**Invariant: the skill is a VIEW of `doc/`, never a second copy.** The only hand-written text
is `docs-tool/src/main/resources/skill/SKILL.template.md`; everything else arrives through
`{{include:PATH}}` or a generated table. A language rule explained in the template belongs on a
doc page instead. Nothing is committed back to the repo.
- **Two install paths, both from `/skill/`.** Primary `marketplace.json` +
  `rontolisp-plugin.zip`: a marketplace added by URL downloads NOTHING but that JSON, so its
  plugin entry is an absolute `archive` URL, deliberately unversioned and without `sha256`.
  `claude plugin` rejects a non-https or loopback archive URL, so the install can only be
  exercised deployed. Secondary: the bare `.tar.gz`, which nothing updates for you.
- **`--plugin DIR@VERSION` adds a hand-written skill** (`lispresen/skills/lispresen`) to the
  same marketplace as `<name>-plugin.zip`, zipped as it is: the directory stays the only
  copy, and the install id is `lispresen@rontolisp` (one `marketplace add` for every skill
  in the repo). Its version is `<major.minor>.<git rev-list --count HEAD -- lispresen/skills
  SkillGen.java>`, computed in `pages.yaml`; no content digest, since only those paths can
  change it. Local check without touching real settings: `HOME=$T CLAUDE_CONFIG_DIR=$T/.claude
  claude plugin marketplace add <dir with .claude-plugin/marketplace.json, relative sources
  to the unzipped plugins>` then `plugin install` (passed 2026-10-24, Claude Code 2.1.309).
- Install page = `SkillGen.INSTALL_GUIDE` (`doc/<lang>/getting-started/agent-skill.md`)
  rendered into the `skill/index.html` chrome; its artifact links are absolute in the Markdown
  because they must work from both places.
- `examples/` is mirrored (`--examples`) under an ALLOWLIST
  (`SkillGen.EXAMPLE_TEXT_EXTENSIONS`) plus a build-directory skip list, so a `.wasm` cannot
  get in; a link to an excluded file is rewritten to `--repo-base`.
- `SkillGen.CONTENTS_PAGE` is `contents.md`, not `index.md`: a case-insensitive filesystem
  would let a generated `INDEX.md` eat the mirrored `doc/en/index.md`. Links are rewritten
  with a code mask (`SkillGen.codeMask`) because pages quote code containing `](...)`.
- Version = `<project major.minor>.<git rev-list --count HEAD -- doc docs-tool examples, plus
  the releases' tags up to the newest release>` (a release changes the pages that name it with
  no commit), a CANDIDATE only: `SkillGen` keeps `--previous-version` when `contentDigest`
  (published as `contentHash`) matches. Must stay monotonic, hence the counts and
  `fetch-depth: 0`.
  Local runs use `SkillGen.DEV_VERSION`; both archives use fixed timestamps.
- **The `.tar.gz` is plain ustar.** A path past 100 bytes is split at a `/` into the 155-byte
  prefix field (255 in all), which `tar` and Python's `tarfile` join back; no pax/GNU extension,
  so no extra entry for a reader to understand. A path past 255 fails the build (the Maven-layout
  Java examples reach 104; 2026-11-23).
- `SkillGenTest` is the anti-rot gate: fails when a bundled link no longer resolves, the
  frontmatter or a `{{placeholder}}` is broken, `SKILL.md` grows past 500 lines, or a catalog
  entry is missing from `operators.md`.
