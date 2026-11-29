package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.WitExportDirective.Backend;
import am.ik.rontolisp.compiler.WitImportDirective.Directive;
import am.ik.rontolisp.compiler.WitImportDirective.FieldStyle;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link WitImportDirective}: the
 * {@code (rontolisp:wit-import "kv.wit" :interface "wasi:keyvalue/store@0.2.0" :package
 * kv)} directive and its lowering -- <em>one WIT, a different implementation per backend,
 * zero source changes</em>.
 *
 * <p>
 * The two lowerings are what the whole design rests on, so they are pinned as printed
 * s-expressions: on Preview 1 WASM one {@code rontolisp:wasm-import} per WIT function
 * (literally the hand-written import block, which is why the emitted module stays
 * byte-identical to it), and on the interpreter and the JVM an ORDINARY {@code defun} per
 * function dispatching through {@code rontolisp::%wit-call} (which is why
 * {@code #'kv:open} / {@code funcall} / {@code mapcar} need no extra wiring).
 *
 * <p>
 * Every contract violation must be a compile error naming the WIT <strong>file and
 * line</strong> -- without it the same mismatch only surfaces as a missing-import trap at
 * instantiation -- so each error leg pins the location too.
 */
class WitImportDirectiveTest {

	private static final String WIT = "kv.wit";

	private static final String STORE = "wasi:keyvalue/store@0.2.0";

	private static final String API = "example:app/api@0.1.0";

	// wasi:keyvalue's store, trimmed to the types the Preview 1 boundary carries: a
	// freestanding func plus a resource with a constructor, methods and a static func --
	// every shape the name mapping has a rule for.
	private static final String KEYVALUE = """
			package wasi:keyvalue@0.2.0;

			interface store {
			  open: func(identifier: string) -> u32;

			  resource bucket {
			    constructor(name: string);
			    get: func(key: string) -> string;
			    set: func(key: string, value: string);
			    count: static func(prefix: string) -> u32;
			  }
			}
			""";

	// A freestanding host interface, the shape a browser/JS host binds.
	private static final String GL = """
			package example:gfx@0.1.0;

			interface gl {
			  create-shader: func(source: string) -> u32;
			  set-uniform: func(name: string, value: f64);
			  is-ready: func() -> bool;
			}
			""";

	// wasi:http in miniature: `outgoing-handler` uses `error-code` from `types`, and
	// `error-code`'s `DNS-error` case carries a `DNS-error-payload` record that
	// `outgoing-handler` never imported. The gate walks type structure, so it meets that
	// payload -- and can only resolve it in the interface that DEFINES the variant.
	private static final String HTTP = """
			package wasi:http@0.2.0;

			interface types {
			  record DNS-error-payload {
			    rcode: option<string>,
			    info-code: option<u16>
			  }

			  variant error-code {
			    DNS-timeout,
			    DNS-error(DNS-error-payload),
			    connection-refused,
			    internal-error(option<string>)
			  }

			  resource outgoing-request;

			  resource future-incoming-response;
			}

			interface outgoing-handler {
			  use types.{outgoing-request, future-incoming-response, error-code};

			  handle: func(request: outgoing-request) -> result<future-incoming-response, error-code>;
			}
			""";

	private static final String TWO_INTERFACES = """
			package example:app@0.1.0;

			interface api {
			  ping: func();
			}

			interface admin {
			  reset: func();
			}
			""";

	private static LispCons form(String source) {
		return (LispCons) LispReader.readFromString(source);
	}

	// An interface whose body starts at WIT line 4, so the line an error names is easy to
	// read off the test.
	private static String iface(String body) {
		return "package example:app@0.1.0;\n\ninterface api {\n" + body + "\n}\n";
	}

	private static List<LispVal> lower(String wit, Backend backend, Directive directive) {
		return WitImportDirective.lower(directive, wit, WIT, backend);
	}

	// The `api` interface of iface(...), bound without a package.
	private static List<LispVal> lowerApi(String body, Backend backend) {
		return lower(iface(body), backend, new Directive(WIT, API, null, null, FieldStyle.CAMEL));
	}

	// The keyvalue store, with a filter over the resource DROPS -- the one thing the WIT
	// does not decide, since a drop is not a WIT function and binds only when the program
	// names it. Every function binds (no member filter).
	private static List<LispVal> lowerKeyvalue(Backend backend, @Nullable Set<String> dropFilter) {
		return WitImportDirective.lower(new Directive(WIT, STORE, "kv", null, FieldStyle.CAMEL), KEYVALUE, WIT, backend,
				null, dropFilter);
	}

	private static String printed(List<LispVal> forms) {
		return String.join("\n", forms.stream().map(LispVal::print).toList());
	}

	@Test
	void isDirectiveRecognizesTheQualifiedForm() {
		assertThat(WitImportDirective.isDirective(form("(rontolisp:wit-import \"kv.wit\" :interface \"store\")")))
			.isTrue();
		assertThat(WitImportDirective.isDirective(form("(rontolisp:wasm-import 'f :from \"m\")"))).isFalse();
		assertThat(WitImportDirective.isDirective(form("(rontolisp:wit-export \"w.wit\")"))).isFalse();
		assertThat(WitImportDirective.isDirective(form("(defun f (x) x)"))).isFalse();
	}

	@Test
	void parsesTheInterfaceAloneAndDefaultsToCamelCaseFields() {
		// :camel is the default -- the JavaScript convention, and what jco produces.
		assertThat(WitImportDirective.parse(form("(rontolisp:wit-import \"wit/kv.wit\" :interface \"" + STORE + "\")")))
			.isEqualTo(new Directive("wit/kv.wit", STORE, null, null, FieldStyle.CAMEL));
	}

	@Test
	void parsesEveryOption() {
		assertThat(WitImportDirective.parse(form("(rontolisp:wit-import \"wit/kv.wit\" :interface \"" + STORE + "\" "
				+ ":package kv :from \"keyvalue\" :field-style :kebab)")))
			.isEqualTo(new Directive("wit/kv.wit", STORE, "KV", "keyvalue", FieldStyle.KEBAB));
		assertThat(WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" :interface store :blocking t"
				+ " :aliases ((\"rows\" \"stream<row>\") (\"done\" \"future<result<_, error>>\")))")))
			.isEqualTo(new Directive("kv.wit", "store", null, null, FieldStyle.CAMEL, null, false, false, true,
					List.of(new WitImportDirective.Alias("rows", "stream<row>"),
							new WitImportDirective.Alias("done", "future<result<_, error>>"))));
		assertThatThrownBy(() -> WitImportDirective
			.parse(form("(rontolisp:wit-import \"kv.wit\" :interface store :aliases (\"rows\"))")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("rontolisp:wit-import :aliases expects a list of (\"name\" \"type\") pairs");
	}

	@Test
	void parsesADesignatorWrittenAsABareSymbol() {
		// A name may be written as a symbol in the WIT's own spelling, not just a string.
		assertThat(WitImportDirective
			.parse(form("(rontolisp:wit-import \"kv.wit\" :interface store :package kv :from keyvalue)")))
			.isEqualTo(new Directive("kv.wit", "store", "KV", "keyvalue", FieldStyle.CAMEL));
	}

	@Test
	void requiresTheInterfaceOption() {
		// The path alone does not say WHAT to bind: a .wit file may declare several
		// interfaces, so :interface is required rather than guessed.
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\")")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("rontolisp:wit-import requires :interface")
			.hasMessageContaining("wasi:keyvalue/store@0.2.0");
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" :package kv)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("rontolisp:wit-import requires :interface");
	}

	@Test
	void rejectsANonStringPath() {
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import kv :interface \"store\")")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("expects a WIT file path string");
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("expects a WIT file path string");
	}

	@Test
	void rejectsAnUnknownOption() {
		assertThatThrownBy(
				() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" :interface \"s\" :world w)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("Unknown rontolisp:wit-import option :WORLD");
	}

	@Test
	void rejectsANonKeywordOptionAndAMissingValue() {
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" store)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("Expected a keyword option");
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" :interface)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("Missing value for :INTERFACE");
	}

	@Test
	void rejectsAKeywordAsANameAndAnUnknownFieldStyle() {
		assertThatThrownBy(() -> WitImportDirective.parse(form("(rontolisp:wit-import \"kv.wit\" :interface :store)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("rontolisp:wit-import :interface expects a name");
		assertThatThrownBy(() -> WitImportDirective
			.parse(form("(rontolisp:wit-import \"kv.wit\" :interface \"s\" :field-style :snake)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(":field-style expects :camel or :kebab");
		assertThatThrownBy(() -> WitImportDirective
			.parse(form("(rontolisp:wit-import \"kv.wit\" :interface \"s\" :field-style \"camel\")")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(":field-style expects :camel or :kebab");
	}

	@Test
	void lowersEachWitFunctionIntoAProviderDefunOnTheInterpreterAndJvm() {
		// An ORDINARY defun per WIT function -- that is what makes #'kv:bucket-get,
		// funcall, mapcar and eval work with no extra wiring. The resource mapping is
		// visible here: `bucket.get` -> `bucket-get` with the handle as the leading
		// `self`,
		// `constructor(bucket)` -> `bucket-new`, a static func -> `bucket-count`. The WIT
		// parameter names become the lambda list verbatim.
		List<LispVal> forms = lower(KEYVALUE, Backend.OTHER, new Directive(WIT, STORE, "kv", null, FieldStyle.CAMEL));
		assertThat(printed(forms)).isEqualTo(
				"(DEFPACKAGE |kv| (:USE CL) (:EXPORT |open| |bucket-new| |bucket-get| |bucket-set| |bucket-count|))\n(DEFUN kv:|open| (|identifier|) (RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"open\" |identifier|))\n(DEFUN kv:|bucket-new| (|name|) (RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"bucket-new\" |name|))\n(DEFUN kv:|bucket-get| (|self| |key|) (RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"bucket-get\" |self| |key|))\n(DEFUN kv:|bucket-set| (|self| |key| |value|) (RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"bucket-set\" |self| |key| |value|))\n(DEFUN kv:|bucket-count| (|prefix|) (RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"bucket-count\" |prefix|))");
	}

	@Test
	void thePackageDesignatorKeepsItsCase() {
		// rontolisp symbols are case-preserving, so the synthesized defpackage must name
		// the package EXACTLY as written: lowercasing it here (while the bindings keep
		// their case) defined `KV:open` in a package named `kv`, and every call site then
		// failed to resolve with "No such package: KV".
		List<LispVal> forms = lower(KEYVALUE, Backend.OTHER, new Directive(WIT, STORE, "KV", null, FieldStyle.CAMEL));
		assertThat(printed(forms)).startsWith("(DEFPACKAGE KV (:USE CL) (:EXPORT |open|")
			.contains("(DEFUN KV:|open| (|identifier|) ");
	}

	@Test
	void bindsTheNamesInTheCurrentPackageWithoutThePackageOption() {
		// No :package -> no defpackage, and each binding lands in the current package
		// under the READER's spelling of its WIT label: OPEN, not |open|. That is the
		// only spelling a hand-written call site can produce -- `(open ...)` goes
		// through the upcasing reader -- and without a package there is no export table
		// in between to match the two through, the way a `kv:open` reference meets
		// kv:|open|. Binding the label verbatim here defined a name nothing could
		// reach: the documented package-less example failed on EVERY backend at once
		// (undefined function on the interpreter, a call-time error stub on wasm-GC, an
		// unsupported operation under --no-gc), and it silently dropped gl.lisp's whole
		// error path out of every browser demo.
		List<LispVal> forms = lower(KEYVALUE, Backend.OTHER, new Directive(WIT, STORE, null, null, FieldStyle.CAMEL));
		assertThat(forms).hasSize(5);
		assertThat(printed(forms)).doesNotContain("DEFPACKAGE")
			.startsWith("(DEFUN OPEN (|identifier|) (RONTOLISP::%WIT-CALL \"" + STORE + "\" \"open\" |identifier|))");
		// The WIT member string the provider is called with is the LABEL, untouched by
		// the Lisp-side spelling -- the provider protocol is the WIT's, not the reader's.
		assertThat(printed(forms)).contains("\"bucket-get\" |self| |key|");
	}

	@Test
	void aPackageLessBindingIsNamedWhatACallSiteReadsTo() {
		// The end-to-end shape of the guide's own first wit-import example, on the two
		// lowerings a package-less directive reaches: the defun the interpreter and the
		// JVM get, and the wasm-import Preview 1 and --no-gc get. Both must carry the
		// name `(add-ints n 10)` reads to, ADD-INTS, while the import FIELD keeps the
		// camelCase spelling of the label (the host's name, which never upcases).
		String wit = """
				package example:host@0.1.0;

				interface math {
				  add-ints: func(a: s32, b: s32) -> s32;
				}
				""";
		Directive directive = new Directive(WIT, "example:host/math@0.1.0", null, null, FieldStyle.CAMEL);
		assertThat(printed(WitImportDirective.lower(directive, wit, WIT, Backend.OTHER)))
			.isEqualTo("(DEFUN ADD-INTS (|a| |b|) (RONTOLISP::%WIT-CALL \"example:host/math@0.1.0\" \"add-ints\""
					+ " |a| |b|))");
		assertThat(printed(WitImportDirective.lower(directive, wit, WIT, Backend.WASM_GC))).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'ADD-INTS :FROM \"math\" :AS \"addInts\" :PARAMS '(:INT :INT) :RETURNS :INT)");
	}

	@Test
	void lowersEachWitFunctionIntoAWasmImportOnPreview1() {
		// The same WIT, the same names -- but each binding is now the wasm-import
		// directive
		// a hand-written program would carry. The default import module is the
		// interface's
		// bare name; the field is the camelCase spelling of the Lisp member name (so a
		// resource method's field is bucketGet, matching a jco-transpiled host).
		List<LispVal> forms = lower(KEYVALUE, Backend.WASM_GC, new Directive(WIT, STORE, null, null, FieldStyle.CAMEL));
		assertThat(printed(forms)).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'OPEN :FROM \"store\" :AS \"open\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'BUCKET-NEW :FROM \"store\" :AS \"bucketNew\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'BUCKET-GET :FROM \"store\" :AS \"bucketGet\" :PARAMS '(:INT :STRING) :RETURNS :STRING)\n(RONTOLISP:WASM-IMPORT 'BUCKET-SET :FROM \"store\" :AS \"bucketSet\" :PARAMS '(:INT :STRING :STRING) :RETURNS :VOID)\n(RONTOLISP:WASM-IMPORT 'BUCKET-COUNT :FROM \"store\" :AS \"bucketCount\" :PARAMS '(:STRING) :RETURNS :INT)");
	}

	@Test
	void lowersAFreestandingInterfaceWithTheDefaultCamelCaseFields() {
		// The name mapping the docs pin: create-shader -> the import field createShader.
		// A func with no parameters lowers to an empty :params list, and one with no
		// result
		// to :returns :VOID.
		List<LispVal> forms = lower(GL, Backend.WASM_GC,
				new Directive(WIT, "example:gfx/gl@0.1.0", null, null, FieldStyle.CAMEL));
		assertThat(printed(forms)).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'CREATE-SHADER :FROM \"gl\" :AS \"createShader\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'SET-UNIFORM :FROM \"gl\" :AS \"setUniform\" :PARAMS '(:STRING :FLOAT) :RETURNS :VOID)\n(RONTOLISP:WASM-IMPORT 'IS-READY :FROM \"gl\" :AS \"isReady\" :PARAMS 'NIL :RETURNS :BOOL)");
	}

	@Test
	void kebabFieldStyleKeepsTheWitLabelVerbatimAndFromOverridesTheModule() {
		List<LispVal> forms = lower(GL, Backend.WASM_GC,
				new Directive(WIT, "example:gfx/gl@0.1.0", null, "graphics", FieldStyle.KEBAB));
		assertThat(printed(forms)).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'CREATE-SHADER :FROM \"graphics\" :AS \"create-shader\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'SET-UNIFORM :FROM \"graphics\" :AS \"set-uniform\" :PARAMS '(:STRING :FLOAT) :RETURNS :VOID)\n(RONTOLISP:WASM-IMPORT 'IS-READY :FROM \"graphics\" :AS \"is-ready\" :PARAMS 'NIL :RETURNS :BOOL)");
	}

	@Test
	void lowersAFreestandingInterfaceIntoPackageQualifiedDefuns() {
		// The same GL interface on the interpreter: gl:create-shader, and the member name
		// the provider receives is the BARE one ("create-shader"), not the qualified
		// symbol.
		List<LispVal> forms = lower(GL, Backend.OTHER,
				new Directive(WIT, "example:gfx/gl@0.1.0", "gl", null, FieldStyle.CAMEL));
		assertThat(printed(forms)).isEqualTo(
				"(DEFPACKAGE |gl| (:USE CL) (:EXPORT |create-shader| |set-uniform| |is-ready|))\n(DEFUN gl:|create-shader| (|source|) (RONTOLISP::%WIT-CALL \"example:gfx/gl@0.1.0\" \"create-shader\" |source|))\n(DEFUN gl:|set-uniform| (|name| |value|) (RONTOLISP::%WIT-CALL \"example:gfx/gl@0.1.0\" \"set-uniform\" |name| |value|))\n(DEFUN gl:|is-ready| NIL (RONTOLISP::%WIT-CALL \"example:gfx/gl@0.1.0\" \"is-ready\"))");
	}

	@Test
	void bindsAnInterfaceNamedByAnUnversionedIdOrABareName() {
		// The reference is resolved by WitResolver, so the unversioned id and the bare
		// name name the same interface -- and each lowers to the CANONICAL id, which is
		// what the provider registry is keyed by. Lowering the reference as written
		// instead would compile cleanly and then die at runtime ("No provider is bound
		// for the WIT interface admin") for two of the three spellings of one interface.
		Directive full = new Directive(WIT, "example:app/admin@0.1.0", null, null, FieldStyle.CAMEL);
		Directive unversioned = new Directive(WIT, "example:app/admin", null, null, FieldStyle.CAMEL);
		Directive bare = new Directive(WIT, "admin", null, null, FieldStyle.CAMEL);
		String canonical = "(DEFUN RESET NIL (RONTOLISP::%WIT-CALL \"example:app/admin@0.1.0\" \"reset\"))";
		assertThat(printed(lower(TWO_INTERFACES, Backend.OTHER, full))).isEqualTo(canonical);
		assertThat(printed(lower(TWO_INTERFACES, Backend.OTHER, unversioned))).isEqualTo(canonical);
		assertThat(printed(lower(TWO_INTERFACES, Backend.OTHER, bare))).isEqualTo(canonical);
	}

	@Test
	void reportsAnUnknownInterfaceNamingTheOnesTheFileDefines() {
		Directive directive = new Directive(WIT, "nope", null, null, FieldStyle.CAMEL);
		assertThatThrownBy(() -> lower(TWO_INTERFACES, Backend.OTHER, directive))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit: no interface 'nope' (found: example:app/api@0.1.0, example:app/admin@0.1.0)");
	}

	@Test
	void carriesTheResourceHandleAsAnInteger() {
		// A WIT resource is an opaque integer handle (the settled mapping), whether it is
		// referenced as `borrow<bucket>`, `own<bucket>` or by its bare name.
		String body = """
				resource bucket {
				  get: func(key: string) -> string;
				}
				size: func(b: borrow<bucket>) -> u32;
				drop-it: func(b: own<bucket>);
				owner: func(b: bucket) -> string;""";
		assertThat(printed(lowerApi(body, Backend.WASM_GC))).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'BUCKET-GET :FROM \"api\" :AS \"bucketGet\" :PARAMS '(:INT :STRING) :RETURNS :STRING)\n(RONTOLISP:WASM-IMPORT 'SIZE :FROM \"api\" :AS \"size\" :PARAMS '(:INT) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'DROP-IT :FROM \"api\" :AS \"dropIt\" :PARAMS '(:INT) :RETURNS :VOID)\n(RONTOLISP:WASM-IMPORT 'OWNER :FROM \"api\" :AS \"owner\" :PARAMS '(:INT) :RETURNS :STRING)");
	}

	@Test
	void bindsAResourceDropOnlyWhenTheProgramNamesIt() {
		// A resource is released by its interface's drop, which WIT declares no function
		// for -- so WitResolver.functions never yields one, and a program that receives a
		// handle would have no way to give it back. It binds as `<resource>-drop`,
		// symmetric with the `<resource>-new` a constructor binds.
		//
		// And ONLY when the program names it, on every backend: a drop is not a WIT
		// function, so it is outside the "Preview 1 binds every function" convention --
		// and that one rule is what keeps every artifact that existed before drops
		// byte-identical, since nothing in one references a `-drop` name.
		assertThat(printed(lowerKeyvalue(Backend.OTHER, Set.of("bucket-get")))).doesNotContain("bucket-drop")
			.doesNotContain("with-bucket");
		assertThat(printed(lowerKeyvalue(Backend.OTHER, Set.of("bucket-drop")))).contains("kv:|bucket-drop|")
			.doesNotContain("with-bucket");
		// with-<resource> drops the handle on any exit, so naming it binds the drop too.
		assertThat(printed(lowerKeyvalue(Backend.WASM_COMPONENT, Set.of("with-bucket"))))
			.contains("(:DROP \"bucket\" \"kv:bucket-drop\")")
			.contains("(DEFMACRO kv:|with-bucket| (|binding| &BODY |body|) (LIST 'LET (LIST |binding|) "
					+ "(LIST 'UNWIND-PROTECT (CONS 'PROGN |body|) (LIST 'kv:|bucket-drop| (CAR |binding|)))))");
		// No filter at all = every resource's drop: --no-prune / --dynamic, and the
		// interpreter, which produces no artifact to keep identical.
		assertThat(printed(lowerKeyvalue(Backend.OTHER, null))).contains("kv:|bucket-drop|");
		// The 5-arg overload binds NONE, which is what leaves every existing caller --
		// and
		// every artifact it built -- exactly as it was.
		assertThat(printed(WitImportDirective.lower(new Directive(WIT, STORE, "kv", null, FieldStyle.CAMEL), KEYVALUE,
				WIT, Backend.OTHER, null)))
			.doesNotContain("bucket-drop");
	}

	@Test
	void lowersAResourceDropIntoAProviderDefunOnTheInterpreterAndJvm() {
		// An ordinary provider defun, like every other binding, and the bound name joins
		// the package's exports. The core does NOT decide what a drop MEANS -- the
		// provider does (a Java store closes a connection, a Lisp one releases a handle
		// into its table; one with nothing to release just returns nil).
		List<LispVal> forms = lowerKeyvalue(Backend.OTHER, Set.of("bucket-drop"));
		assertThat(printed(forms))
			.startsWith("(DEFPACKAGE |kv| (:USE CL) "
					+ "(:EXPORT |open| |bucket-new| |bucket-get| |bucket-set| |bucket-count| |bucket-drop|))")
			.endsWith("(DEFUN kv:|bucket-drop| (|self|) "
					+ "(RONTOLISP::%WIT-CALL \"wasi:keyvalue/store@0.2.0\" \"bucket-drop\" |self|))");
	}

	@Test
	void lowersAResourceDropIntoANoOpDefunOnPreview1() {
		// A no-op defun and NO rontolisp:wasm-import -- the absence is the point. A
		// Preview 1 handle is an opaque integer the host handed over, so there is nothing
		// on the guest side to release; importing a `[resource-drop]bucket` field would
		// INVENT a host function the interface never declared, breaking both the
		// byte-identity-with-a-hand-written-import-block property and the browser demos'
		// hand-written JS import objects.
		List<LispVal> forms = lowerKeyvalue(Backend.WASM_GC, Set.of("bucket-drop"));
		assertThat(printed(forms)).isEqualTo(
				"(DEFPACKAGE |kv| (:USE CL) (:EXPORT |open| |bucket-new| |bucket-get| |bucket-set| |bucket-count| |bucket-drop|))\n(RONTOLISP:WASM-IMPORT 'kv:|open| :FROM \"store\" :AS \"open\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'kv:|bucket-new| :FROM \"store\" :AS \"bucketNew\" :PARAMS '(:STRING) :RETURNS :INT)\n(RONTOLISP:WASM-IMPORT 'kv:|bucket-get| :FROM \"store\" :AS \"bucketGet\" :PARAMS '(:INT :STRING) :RETURNS :STRING)\n(RONTOLISP:WASM-IMPORT 'kv:|bucket-set| :FROM \"store\" :AS \"bucketSet\" :PARAMS '(:INT :STRING :STRING) :RETURNS :VOID)\n(RONTOLISP:WASM-IMPORT 'kv:|bucket-count| :FROM \"store\" :AS \"bucketCount\" :PARAMS '(:STRING) :RETURNS :INT)\n(DEFUN kv:|bucket-drop| (|self|) |self| NIL)");
	}

	@Test
	void carriesAResourceDropAsAKeywordMemberOfTheComponentImportForm() {
		// On --component a drop is a SECOND emission kind (`canon resource.drop` produces
		// a core function with no component function behind it), so the internal form has
		// to tell it apart from a bound function: the (:drop "bucket" "kv:bucket-drop")
		// member's keyword head is what does it, against a ("member" "lisp-name") pair.
		assertThat(lowerKeyvalue(Backend.WASM_COMPONENT, Set.of("bucket-drop")).get(1).print())
			.startsWith("(RONTOLISP::%COMPONENT-IMPORT \"wasi:keyvalue/store@0.2.0\"")
			.endsWith("(:DROP \"bucket\" \"kv:bucket-drop\"))");
		assertThat(lowerKeyvalue(Backend.WASM_COMPONENT, Set.of()).get(1).print()).doesNotContain(":DROP");
	}

	@Test
	void reportsAResourceThatDeclaresAMethodCalledDropAgainstTheWitLine() {
		// The drop's name is SYNTHESIZED, so it goes through the same duplicate check
		// every
		// binding does: `bucket.drop` already binds `bucket-drop` in the flat Lisp-2
		// function namespace, and the two cannot both have it. Reported whether or not
		// the
		// program names the drop, because the interface cannot be bound coherently either
		// way.
		String body = """
				resource bucket {
				  drop: func();
				}""";
		assertThatThrownBy(() -> lowerApi(body, Backend.OTHER)).isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:4: interface 'api' binds 'bucket-drop' twice");
	}

	@Test
	void lowersAnAsyncFuncMemberWithAsyncTOnPreview1() {
		// An `async func` member answers a future on every backend: the interpreter/JVM
		// bind it as an async-defun, --component as a real subtask future, and Preview 1
		// lowers it to `wasm-import :async t` -- the settled degenerate future, so
		// `futurep` agrees everywhere and the declaration is not reactor-specific.
		assertThat(printed(lowerApi("  pull: async func(url: string) -> string;", Backend.WASM_GC))).isEqualTo(
				"(RONTOLISP:WASM-IMPORT 'PULL :FROM \"api\" :AS \"pull\" :PARAMS '(:STRING) :RETURNS :STRING :ASYNC T)");
		// A plain member stays exactly as it was -- the option is absent, not nil, so
		// every pre-:async artifact keeps its byte identity.
		assertThat(printed(lowerApi("  pull: func(url: string) -> string;", Backend.WASM_GC))).doesNotContain(":ASYNC");
		// :blocking t binds it as a call that waits and answers the value: a plain
		// import,
		// a plain provider call, a component's synchronous lowering.
		Directive blocking = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, false, false, true, List.of());
		String body = "  pull: async func(url: string) -> string;";
		assertThat(printed(lower(iface(body), Backend.WASM_GC, blocking)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'PULL :FROM \"api\" :AS \"pull\" :PARAMS '(:STRING) :RETURNS :STRING)");
		assertThat(printed(lower(iface(body), Backend.OTHER, blocking)))
			.isEqualTo("(DEFUN PULL (|url|) (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"pull\" |url|))");
		assertThat(printed(lower(iface(body), Backend.WASM_COMPONENT, blocking))).contains("(\"pull\" \"PULL\")")
			.doesNotContain(":ASYNC-CALL")
			.doesNotContain("ASYNC-DEFUN")
			.doesNotContain(":ASYNC-START");
		// <member>-start / <member>-wait, the call in two halves, bind when the program
		// names one, on a component alone: the start async-lowers the call, the wait
		// waits where it is for the answer, a result's error arm signalled (the raw wait
		// answers the envelope a front end reads itself)
		String result = "  pull: async func(url: string) -> result<string, string>;";
		Set<String> halves = Set.of("pull-start");
		assertThat(
				printed(WitImportDirective.lower(blocking, iface(result), WIT, Backend.WASM_COMPONENT, halves, halves)))
			.contains("(:ASYNC-START \"pull\" \"PULL-START\" \"%PULL-WAIT\")")
			.contains("(DEFUN PULL-WAIT (|token|) (RONTOLISP::%WIT-RESULT (%PULL-WAIT |token|)))")
			.doesNotContain("(\"pull\" \"PULL\")");
		assertThatThrownBy(
				() -> WitImportDirective.lower(blocking, iface(result), WIT, Backend.WASM_GC, halves, halves))
			.hasMessageContaining("only the --component backend");
		Set<String> both = Set.of("pull", "pull-wait");
		assertThatThrownBy(
				() -> WitImportDirective.lower(blocking, iface(result), WIT, Backend.WASM_COMPONENT, both, both))
			.hasMessage("kv.wit:4: 'pull' is bound both as a call that waits (:blocking t) and as one 'pull-start' "
					+ "begins, which a component lowers twice");
	}

	@Test
	void carriesAByteStringAcrossThePreview1Boundary() {
		// list<u8> is a rontolisp string (the settled mapping), so it crosses as :STRING
		// -- the same designator, and the same text, as a WIT string.
		assertThat(printed(lowerApi("  put: func(data: list<u8>) -> list<u8>;", Backend.WASM_GC)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'PUT :FROM \"api\" :AS \"put\" :PARAMS '(:STRING) :RETURNS :STRING)");
	}

	@Test
	void parsesTheOctetsFlag() {
		String head = "(rontolisp:wit-import \"kv.wit\" :interface \"" + STORE + "\" :octets ";
		assertThat(WitImportDirective.parse(form(head + "t)")))
			.isEqualTo(new Directive("kv.wit", STORE, null, null, FieldStyle.CAMEL, null, true));
		assertThat(WitImportDirective.parse(form(head + "nil)")))
			.isEqualTo(new Directive("kv.wit", STORE, null, null, FieldStyle.CAMEL));
		assertThatThrownBy(() -> WitImportDirective.parse(form(head + "1)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("rontolisp:wit-import :octets expects t or nil");
	}

	@Test
	void octetsLeadTheComponentFormAndCrossAPreview1ModuleAsOctets() {
		String wit = iface("  put: func(data: list<u8>) -> list<u8>;\n  ping: func() -> u32;");
		Directive octets = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, true);
		// --component: the marker leads the members, so every wrapper of this binding
		// lifts a list<u8> as an octet vector
		assertThat(printed(lower(wit, Backend.WASM_COMPONENT, octets)))
			.startsWith("(RONTOLISP::%COMPONENT-IMPORT \"" + API + "\" ")
			.contains("\" (:OCTETS T) (\"put\" \"PUT\") (\"ping\" \"PING\"))");
		assertThat(printed(lower(wit, Backend.WASM_COMPONENT, new Directive(WIT, API, null, null, FieldStyle.CAMEL))))
			.doesNotContain(":OCTETS");
		// the interpreter and the JVM hand the provider's value over as it is
		assertThat(printed(lower(wit, Backend.OTHER, octets)))
			.isEqualTo(printed(lower(wit, Backend.OTHER, new Directive(WIT, API, null, null, FieldStyle.CAMEL))));
		// a wasm-GC core module declares the list :octets both ways, where it is :string
		// text without the option; a member without one binds as before
		assertThat(printed(lower(wit, Backend.WASM_GC, octets)))
			.contains("(RONTOLISP:WASM-IMPORT 'PUT :FROM \"api\" :AS \"put\" :PARAMS '(:OCTETS) :RETURNS :OCTETS)");
		assertThat(printed(lower(wit, Backend.WASM_GC, new Directive(WIT, API, null, null, FieldStyle.CAMEL))))
			.contains("(RONTOLISP:WASM-IMPORT 'PUT :FROM \"api\" :AS \"put\" :PARAMS '(:STRING) :RETURNS :STRING)");
		assertThat(printed(lower(iface("  ping: func() -> u32;"), Backend.WASM_GC, octets)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'PING :FROM \"api\" :AS \"ping\" :PARAMS 'NIL :RETURNS :INT)");
		// --no-gc has no byte vector: refused where a member carries one
		assertThatThrownBy(() -> lower(wit, Backend.WASM_NO_GC, octets))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(
					"kv.wit:4: 'put': :octets t crosses a list<u8> as a byte vector, which --no-gc has " + "none of");
		assertThat(printed(lower(iface("  ping: func() -> u32;"), Backend.WASM_NO_GC, octets)))
			.isEqualTo(printed(lower(iface("  ping: func() -> u32;"), Backend.WASM_NO_GC,
					new Directive(WIT, API, null, null, FieldStyle.CAMEL))));
	}

	@Test
	void unescapesAPercentEscapedWitLabel() {
		// %type / %flags are legal WIT (they occur in the WASI WIT itself): the % is
		// source
		// escaping, and the component-model label is the bare word.
		assertThat(printed(lowerApi("  emit: func(%type: string);", Backend.OTHER)))
			.isEqualTo("(DEFUN EMIT (|type|) (RONTOLISP::%WIT-CALL \"" + API + "\" \"emit\" |type|))");
	}

	@Test
	void resolvesATypeBroughtInByAUseClause() {
		String wit = """
				package example:app@0.1.0;

				interface types {
				  record point { x: s32, y: s32 }
				}

				interface api {
				  use types.{point};

				  save: func(p: point);
				}
				""";
		Directive directive = new Directive(WIT, API, null, null, FieldStyle.CAMEL);
		// On the interpreter every representation crosses, so the record simply binds.
		assertThat(printed(lower(wit, Backend.OTHER, directive)))
			.isEqualTo("(DEFUN SAVE (|p|) (RONTOLISP::%WIT-CALL \"" + API + "\" \"save\" |p|))");
		// And the WASM leg proves the name was RESOLVED through the use clause rather
		// than
		// reported as undefined: it is refused as a record (PLIST), not as an unknown
		// type.
		assertThatThrownBy(() -> lower(wit, Backend.WASM_GC, directive))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:10: 'save': the WIT type of parameter 'p' does not cross the Preview 1 "
					+ "WASM import boundary")
			.hasMessageContaining("PLIST");
	}

	@Test
	void theComponentGateWalksAUsedVariantIntoTheScopeThatDefinesIt() {
		// The gate walks type structure, and the walk crosses a use clause here:
		// `handle`'s
		// result is a `result<_, error-code>`, `error-code` belongs to `types`, and its
		// DNS-error case carries a `DNS-error-payload` that `outgoing-handler` never
		// imported. Judged in the scope the walk STARTED in, that payload is an undefined
		// type and the whole component import is refused -- which is what this used to
		// do.
		// Judged in the scope that WROTE it, it is a record, and the canonical ABI
		// marshals
		// it.
		Directive directive = new Directive(WIT, "wasi:http/outgoing-handler@0.2.0", null, null, FieldStyle.CAMEL);
		List<LispVal> forms = WitImportDirective.lower(directive, HTTP, WIT, Backend.WASM_COMPONENT);
		// A result-returning function is bound as the raw envelope member plus the public
		// wrapper that unwraps it (and signals the error arm).
		assertThat(forms).hasSize(2);
		assertThat(forms.get(0).print())
			.startsWith("(RONTOLISP::%COMPONENT-IMPORT \"wasi:http/outgoing-handler@0.2.0\" \"package wasi:http@0.2.0;")
			.endsWith("(\"handle\" \"%HANDLE\"))");
		assertThat(forms.get(1).print())
			.isEqualTo("(DEFUN HANDLE (|request|) (RONTOLISP::%WIT-RESULT (%HANDLE |request|)))");
	}

	@Test
	void theComponentGateStillReportsAnUndefinedTypeAgainstTheWitLine() {
		// Following a use clause is not the same as searching every interface in the
		// file:
		// `DNS-error-payload` is defined in `types`, but `outgoing-handler` imported
		// `error-code` alone, so writing the payload type in ITS signature is an
		// undefined
		// reference -- resolving it anyway would silently bind a same-named type from
		// whichever interface happened to be nearest.
		String wit = """
				package wasi:http@0.2.0;

				interface types {
				  record DNS-error-payload {
				    rcode: option<string>
				  }

				  variant error-code {
				    DNS-error(DNS-error-payload)
				  }
				}

				interface outgoing-handler {
				  use types.{error-code};

				  describe: func(p: DNS-error-payload) -> string;
				}
				""";
		Directive directive = new Directive(WIT, "wasi:http/outgoing-handler@0.2.0", null, null, FieldStyle.CAMEL);
		assertThatThrownBy(() -> WitImportDirective.lower(directive, wit, WIT, Backend.WASM_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:16: 'describe': the WIT type of parameter 'p' is 'DNS-error-payload', which the file "
					+ "does not define (nor import with a use clause)");
		// A name nothing defines anywhere is reported the same way, from the same gate.
		assertThatThrownBy(() -> lowerApi("  save: func(p: point);", Backend.WASM_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:4: 'save': the WIT type of parameter 'p' is 'point', which the file does not define "
					+ "(nor import with a use clause)");
	}

	@Test
	void bindsTheRichTypesOnTheInterpreterAndJvm() {
		// The boundary there is an ordinary Lisp call, so every settled representation
		// crosses: a record is a plist, an option is the value or nil, a result's ok arm
		// is
		// the value (its error arm signals rontolisp:wit-error, which the provider does).
		String body = """
				record point { x: s32, y: s32 }
				find: func(key: string) -> option<point>;
				fetch: func(url: string) -> result<string, string>;
				save: func(p: point) -> result<_, string>;
				now: func() -> u64;
				explain: func(e: error-context) -> result<u32, error-context>;""";
		assertThat(printed(lowerApi(body, Backend.OTHER))).isEqualTo(
				"(DEFUN FIND (|key|) (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"find\" |key|))\n(DEFUN FETCH (|url|) (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"fetch\" |url|))\n(DEFUN SAVE (|p|) (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"save\" |p|))\n(DEFUN NOW NIL (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"now\"))\n(DEFUN EXPLAIN (|e|) (RONTOLISP::%WIT-CALL \"example:app/api@0.1.0\" \"explain\" |e|))");
		// An error-context is a handle the provider's on the interpreter and the JVM, an
		// integer on a Preview 1 module, like a resource's.
		assertThat(printed(lowerApi("  explain: func(e: error-context) -> error-context;", Backend.WASM_GC)))
			.isEqualTo(printed(lowerApi("  explain: func(e: u32) -> u32;", Backend.WASM_GC)));
	}

	@Test
	void refusesATypeThePreview1BoundaryCannotMarshalNamingItsSettledRepresentation() {
		// Only the flat set rontolisp:wasm-import can carry crosses on Preview 1. The
		// error
		// names the settled house representation, so it says what the value WOULD be
		// rather
		// than just refusing -- and it must NOT cite a .todo file, which is deleted the
		// moment the work lands.
		assertThatThrownBy(() -> lowerApi("  find: func(key: string) -> option<string>;", Backend.WASM_GC))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:4: 'find': the WIT type of the result does not cross the Preview 1 WASM "
					+ "import boundary")
			.hasMessageContaining("NIL_OR_VALUE")
			.hasMessageNotContaining(".todo");
		assertThatThrownBy(() -> lowerApi("  fetch: func(url: string) -> result<string, string>;", Backend.WASM_GC))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:4: 'fetch': the WIT type of the result does not cross")
			.hasMessageContaining("RESULT")
			.hasMessageNotContaining(".todo");
		// s64/u64: the wasm-GC backend's integers are i31ref, so a wide int is refused
		// here
		// even though the interpreter and the JVM bind it (see the test above).
		assertThatThrownBy(() -> lowerApi("  now: func() -> u64;", Backend.WASM_GC))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:4: 'now': the WIT type of the result does not cross")
			.hasMessageContaining("BIGNUM_INT");
		// A parameter is checked the same way, and named as such.
		assertThatThrownBy(() -> lowerApi("  save: func(tags: list<string>);", Backend.WASM_GC))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:4: 'save': the WIT type of parameter 'tags' does not cross")
			.hasMessageContaining("LIST");
		// A --no-wasi core module's host is the glue, which lifts the canonical ABI:
		// there
		// the interface is imported as a component's core module imports it, only the
		// members the program names -- and a flat one keeps the Preview 1 block, unless
		// the directive asks (:canonical t, the Java front end's on --no-wasi).
		String api = iface("  find: func(key: string) -> option<string>;\n  add: func(a: s32, b: s32) -> s32;");
		Directive plain = new Directive(WIT, API, null, null, FieldStyle.CAMEL);
		assertThat(printed(WitImportDirective.lower(plain, WitSource.file(WIT, api), Backend.WASM_GC, null, Set.of(),
				new WitImportDirective.CanonicalCore(Set.of("find")))))
			.startsWith("(RONTOLISP::%COMPONENT-IMPORT \"example:app/api@0.1.0\"")
			.endsWith("(\"find\" \"FIND\"))");
		String flat = iface("  add: func(a: s32, b: s32) -> s32;");
		assertThat(printed(WitImportDirective.lower(plain, WitSource.file(WIT, flat), Backend.WASM_GC, null, Set.of(),
				new WitImportDirective.CanonicalCore(Set.of("add")))))
			.isEqualTo(printed(lower(flat, Backend.WASM_GC, plain)));
		Directive canonical = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, false, true);
		assertThat(printed(WitImportDirective.lower(canonical, WitSource.file(WIT, flat), Backend.WASM_GC, null,
				Set.of(), new WitImportDirective.CanonicalCore(Set.of("add")))))
			.startsWith("(RONTOLISP::%COMPONENT-IMPORT \"example:app/api@0.1.0\"");
		// One lowering per resource: a flat interface takes the canonical ABI too where
		// one that takes it uses a resource of it -- a handle is the glue's index on one
		// side and the host's own on the other (wasi:io/error beside wasi:io/streams).
		String shared = """
				package example:app@0.1.0;
				interface faults {
				  resource fault {
				    text: func() -> string;
				  }
				}
				interface api {
				  use faults.{fault};
				  find: func(key: string) -> result<string, fault>;
				}
				interface plain {
				  add: func(a: s32, b: s32) -> s32;
				}
				""";
		List<Directive> decided = WitImportDirective.canonicalBySharing(
				List.of(new Directive(WIT, "example:app/faults", null, null, FieldStyle.CAMEL),
						new Directive(WIT, API, null, null, FieldStyle.CAMEL),
						new Directive(WIT, "example:app/plain", null, null, FieldStyle.CAMEL)),
				java.util.Collections.nCopies(3, WitSource.file(WIT, shared)),
				java.util.Collections.nCopies(3, (Set<String>) null));
		assertThat(decided).extracting(Directive::canonical).containsExactly(true, false, false);
		// What only a component's host runs stays a component's: an async func.
		assertThatThrownBy(() -> WitImportDirective.lower(plain,
				WitSource.file(WIT, iface("  find: async func(key: string) -> option<string>;")), Backend.WASM_GC, null,
				Set.of(), new WitImportDirective.CanonicalCore(null)))
			.hasMessage("kv.wit:4: 'find' is an async func, which a --no-wasi core module cannot import through the"
					+ " canonical ABI (the call would be a subtask, which only a component's host runs); compile with"
					+ " --component");
	}

	@Test
	void refusesAStreamOrAFutureOnEveryNonComponentBackend() {
		// A stream/future needs the component-model async ABI, so only --component can
		// marshal it; the interpreter, the JVM and Preview 1 WASM have no rontolisp value
		// for it and refuse it, naming the WIT line.
		for (Backend backend : new Backend[] { Backend.OTHER, Backend.WASM_GC }) {
			assertThatThrownBy(() -> lowerApi("  read: func(handle: u32) -> stream<u8>;", backend)).as("%s", backend)
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessage("kv.wit:4: 'read': the WIT type of the result is a stream or a future, which only the "
						+ "--component backend can marshal (through the canonical ABI's async built-ins); the "
						+ "interpreter, the JVM and Preview 1 WASM have no rontolisp value for it");
			assertThatThrownBy(() -> lowerApi("  wait: func(f: future<string>);", backend)).as("%s", backend)
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessage("kv.wit:4: 'wait': the WIT type of parameter 'f' is a stream or a future, which only the "
						+ "--component backend can marshal (through the canonical ABI's async built-ins); the "
						+ "interpreter, the JVM and Preview 1 WASM have no rontolisp value for it");
		}
	}

	@Test
	void acceptsAStreamAndAFutureAcrossTheComponentBoundary() {
		// On --component the canonical ABI marshals the async value types: a stream<u8>
		// crosses as a byte-stream handle and a future<result<...>> as a readable handle,
		// so the front-end admits them (the wrapper is driven off the WIT text carried in
		// the %component-import form, not a flat designator).
		String body = """
				enum error-code { failed }
				send: func(body: stream<u8>) -> future<result<_, error-code>>;""";
		List<LispVal> forms = lowerApi(body, Backend.WASM_COMPONENT);
		assertThat(printed(forms)).contains("RONTOLISP::%COMPONENT-IMPORT").contains("send");
		// error-context is behind a feature gate of the component model, which a host
		// enables by a flag: a member taking it is refused where the program names it,
		// and the interface binds the members it does not name, the WIT as published.
		String explained = iface(body + "\n  explain: func(e: error-context) -> result<_, error-context>;");
		Directive directive = new Directive(WIT, API, null, null, FieldStyle.CAMEL);
		assertThat(printed(WitImportDirective.lower(directive, explained, WIT, Backend.WASM_COMPONENT, Set.of("send"),
				Set.of("send"))))
			.contains("explain: func(e: error-context)")
			.endsWith(" (\"send\" \"SEND\"))");
		for (Backend backend : new Backend[] { Backend.WASM_COMPONENT, Backend.WASM_NO_GC_COMPONENT }) {
			assertThatThrownBy(() -> WitImportDirective.lower(directive, explained, WIT, backend, Set.of("explain"),
					Set.of("explain")))
				.as("%s", backend)
				.hasMessage("kv.wit:6: 'explain': the WIT type of parameter 'e' names error-context, which the "
						+ "component model gates behind a feature a host enables by a flag (wasmtime run -W "
						+ "component-model-error-context=y): a component naming it is refused by default, so no "
						+ "component rontolisp makes carries one");
		}
	}

	@Test
	void aStreamOfValuesCrossesAsAHandleItsAliasReadsAndNoGuestWrites() {
		// A stream of another element than u8 crosses as its handle; an alias of it --
		// the WIT's own, or one the directive adds for a stream the WIT writes where it
		// is used -- binds a read of so many values, never a write: the guest reads it.
		String body = "  list: func() -> tuple<stream<string>, future<result<_, string>>>;";
		Directive aliased = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, false, false, false,
				List.of(new WitImportDirective.Alias("names", "stream<string>"),
						new WitImportDirective.Alias("listed", "future<result<_, string>>")));
		Set<String> named = Set.of("list", "names-read", "names-drop-readable", "listed-read");
		String printed = printed(
				WitImportDirective.lower(aliased, iface(body), WIT, Backend.WASM_COMPONENT, named, named));
		assertThat(printed).contains("(:ASYNC \"names\" \"read\" \"NAMES-READ\")")
			.contains("(:ASYNC \"names\" \"drop-readable\" \"NAMES-DROP-READABLE\")")
			.contains("(:ASYNC \"listed\" \"read\" \"LISTED-READ\")")
			.contains("type names = stream<string>;")
			.contains("type listed = future<result<_, string>>;");
		Set<String> writes = Set.of("list", "names-write");
		assertThatThrownBy(
				() -> WitImportDirective.lower(aliased, iface(body), WIT, Backend.WASM_COMPONENT, writes, writes))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining(
					"'names-write': the alias 'names' names a stream of string, which is read-only for " + "the guest");
		// an alias of a name the interface has is refused, as two of one name would be
		Directive taken = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, false, false, false,
				List.of(new WitImportDirective.Alias("list", "stream<string>")));
		assertThatThrownBy(
				() -> WitImportDirective.lower(taken, iface(body), WIT, Backend.WASM_COMPONENT, named, named))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit: rontolisp:wit-import :aliases names 'list', which interface 'api' already declares");
	}

	@Test
	void refusesABareFutureWithNoPayloadOnTheComponentBoundary() {
		// future.read needs a payload type to lift, so a bare (unparameterized) future is
		// refused with the WIT line named.
		assertThatThrownBy(() -> lowerApi("  wait: func(f: future);", Backend.WASM_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("is a bare future with no payload type");
	}

	// An interface in the wasi:http@0.3 style: async type ALIASES anchor the built-in
	// names (`type body-stream = stream<u8>` binds body-stream-read and friends).
	private static final String ASYNC_ALIAS_BODY = """
			resource fields {
			  get: func(name: string) -> string;
			}
			type trailers = fields;
			enum error-code { failed }
			type body-stream = stream<u8>;
			type trailers-future = future<result<option<trailers>, error-code>>;
			probe: func(f: fields) -> u32;""";

	@Test
	void anAsyncAliasBindsItsBuiltInsOnlyWhenTheProgramNamesThem() {
		// Like a drop, an async built-in is not a WIT function: it binds ONLY when the
		// program references it, which is what keeps every artifact that existed before
		// async built-ins byte-identical. Referenced ops become (:async alias op name)
		// members of the %component-import form.
		Set<String> named = Set.of("probe", "body-stream-read", "trailers-future-read", "trailers-future-resolve");
		List<LispVal> forms = WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL),
				iface(ASYNC_ALIAS_BODY), WIT, Backend.WASM_COMPONENT, named, named);
		String printed = printed(forms);
		assertThat(printed).contains("(:ASYNC \"body-stream\" \"read\" \"BODY-STREAM-READ\")")
			.contains("(:ASYNC \"trailers-future\" \"read\" \"TRAILERS-FUTURE-READ\")");
		assertThat(printed).doesNotContain("body-stream-write").doesNotContain("drop-readable");
		// A future's -resolve, the write that does not wait, is Lisp over built-ins of
		// its own names: the two halves of the write and the drop of the writable end,
		// the writes still unread and the memory the read ones left kept in two
		// variables.
		assertThat(printed).contains("(:ASYNC \"trailers-future\" \"write-start\" \"%TRAILERS-FUTURE-RESOLVE-START\")")
			.contains("(:ASYNC \"trailers-future\" \"write-settle\" \"%TRAILERS-FUTURE-RESOLVE-SETTLE\")")
			.contains("(:ASYNC \"trailers-future\" \"drop-writable\" \"%TRAILERS-FUTURE-RESOLVE-DROP\")")
			.contains("(DEFVAR %TRAILERS-FUTURE-RESOLVE-PENDING NIL)")
			.contains("(DEFVAR %TRAILERS-FUTURE-RESOLVE-FREE NIL)")
			.contains("(DEFUN TRAILERS-FUTURE-RESOLVE (WRITABLE VALUE) ")
			.doesNotContain("\"TRAILERS-FUTURE-WRITE\"");
	}

	@Test
	void anUnreferencedAsyncAliasBindsNothing() {
		// The drop rule applies: with a filter in force, an async member the program
		// never names binds nothing -- the byte-identity guard for every artifact that
		// existed before async built-ins.
		List<LispVal> filtered = WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL),
				iface(ASYNC_ALIAS_BODY), WIT, Backend.WASM_COMPONENT, Set.of("probe"), Set.of("probe"));
		assertThat(printed(filtered)).doesNotContain(":ASYNC");
		// A bind-everything pass (no filter, i.e. --no-prune) binds them all on
		// --component, like a drop...
		List<LispVal> unfiltered = WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL),
				iface(ASYNC_ALIAS_BODY), WIT, Backend.WASM_COMPONENT, null, null);
		// (cancel-read is a stream's alone: no future read is ever left in flight)
		assertThat(printed(unfiltered)).contains("(:ASYNC \"body-stream\" \"new\"")
			.contains("(:ASYNC \"body-stream\" \"cancel-read\"")
			.contains("(:ASYNC \"trailers-future\" \"drop-writable\"")
			.doesNotContain("(:ASYNC \"trailers-future\" \"cancel-read\"");
		// ...but SKIPS them on a backend without the async ABI: the alias itself is
		// legal WIT, and a program that never touches the built-ins must keep compiling
		// everywhere -- including the interpreter and the JVM.
		for (Backend backend : new Backend[] { Backend.OTHER, Backend.WASM_GC }) {
			List<LispVal> forms = WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL),
					iface(ASYNC_ALIAS_BODY), WIT, backend, null, null);
			assertThat(printed(forms)).as("%s", backend).doesNotContain(":async").doesNotContain("body-stream-read");
		}
	}

	@Test
	void anAsyncBuiltInReferencedOffTheComponentBackendIsAClearError() {
		// The async canonical built-ins are a component-model mechanism; a program that
		// names one on the interpreter, the JVM or Preview 1 WASM gets the reason, not
		// an undefined-function fallout.
		for (Backend backend : new Backend[] { Backend.OTHER, Backend.WASM_GC }) {
			assertThatThrownBy(() -> WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL),
					iface(ASYNC_ALIAS_BODY), WIT, backend, Set.of("probe", "body-stream-read"),
					Set.of("probe", "body-stream-read")))
				.as("%s", backend)
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("body-stream-read")
				.hasMessageContaining("only the --component backend");
		}
	}

	@Test
	void anAsyncAliasToABareFutureIsRefusedWhenBound() {
		String body = "  type signal = future;\n  probe: func() -> u32;";
		assertThatThrownBy(
				() -> WitImportDirective.lower(new Directive(WIT, API, null, null, FieldStyle.CAMEL), iface(body), WIT,
						Backend.WASM_COMPONENT, Set.of("probe", "signal-read"), Set.of("probe", "signal-read")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("names a bare future with no payload type");
	}

	@Test
	void reportsANamedTypeTheFileDoesNotDefineAgainstTheWitLine() {
		assertThatThrownBy(() -> lowerApi("  save: func(p: point);", Backend.OTHER))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:4: 'save': the WIT type of parameter 'p' is 'point', which the file does not define "
					+ "(nor import with a use clause)");
	}

	@Test
	void reportsAnInterfaceWithNoFunctionsAgainstItsWitLine() {
		// A binding-less import is always a mistake (a typo in :interface, or a
		// types-only
		// interface), so it is an error rather than a silent no-op.
		assertThatThrownBy(() -> lowerApi("  record point { x: s32, y: s32 }", Backend.OTHER))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:3: interface 'api' declares no functions");
	}

	@Test
	void reportsADuplicateBindingAgainstTheWitLine() {
		// The flat Lisp-2 function namespace has one `bucket-get`: a freestanding func of
		// that name and a `bucket.get` method cannot both bind.
		String body = """
				bucket-get: func(key: string) -> string;
				resource bucket {
				  get: func(key: string) -> string;
				}""";
		assertThatThrownBy(() -> lowerApi(body, Backend.OTHER)).isInstanceOf(UnsupportedOperationException.class)
			.hasMessage("kv.wit:6: interface 'api' binds 'bucket-get' twice");
	}

	@Test
	void reportsAResourceMethodParameterNamedSelfAgainstTheWitLine() {
		// rontolisp passes the handle as the first argument of a method, under the name
		// `self`: a WIT parameter of that name would be shadowed by it.
		String body = """
				resource bucket {
				  get: func(self: string) -> string;
				}""";
		assertThatThrownBy(() -> lowerApi(body, Backend.OTHER)).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:5: 'bucket-get' declares a parameter named 'self'")
			.hasMessageContaining("the resource handle");
	}

	@Test
	void theNoGcBackendGetsThePreview1LoweringWithItsOwnWidths() {
		// Both WASM core-module backends lower a wit-import to the same
		// rontolisp:wasm-import block -- same directive, same injector, one world serving
		// both. What differs is the WIDTH each designator keeps, because the vocabulary
		// follows the house integer, and --no-gc's is i64: the whole fixed-width family
		// crosses there, so a `u32` stays :U32 (and zero-extends) where the i31ref
		// backend has to collapse it onto :INT, and s64/u64 -- which that backend refuses
		// by name -- cross at all. Its wit-EXPORT side already carries those widths: an
		// import and an export of ONE world must not disagree about which backend can
		// bind it.
		assertThat(printed(lowerApi("  count: func(name: string) -> u32;", Backend.WASM_GC)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'COUNT :FROM \"api\" :AS \"count\" :PARAMS '(:STRING) :RETURNS :INT)");
		assertThat(printed(lowerApi("  count: func(name: string) -> u32;", Backend.WASM_NO_GC)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'COUNT :FROM \"api\" :AS \"count\" :PARAMS '(:STRING) :RETURNS :U32)");

		String wide = "  ticks: func(since: s64) -> u64;";
		assertThat(printed(lowerApi(wide, Backend.WASM_NO_GC)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'TICKS :FROM \"api\" :AS \"ticks\" :PARAMS '(:S64) :RETURNS :U64)");
		assertThatThrownBy(() -> lowerApi(wide, Backend.WASM_GC)).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("does not cross the Preview 1 WASM import boundary");
	}

	@Test
	void theNoGcComponentLowersToTheCanonicalImportNames() {
		// The same wasm-import block as Preview 1 --no-gc, named the way the component's
		// canon-lowered instance import is typed: the interface's canonical id as the
		// module (never the bare name or :from), the WIT label verbatim as the field
		// (never the camelCase field style), and the WIT parameter names carried as
		// :param-names -- a composed provider type-checks against all three.
		assertThat(printed(lowerApi("  count: func(name: string) -> u32;", Backend.WASM_NO_GC_COMPONENT)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'COUNT :FROM \"example:app/api@0.1.0\" :AS \"count\" :PARAMS"
					+ " '(:STRING) :PARAM-NAMES '(\"name\") :RETURNS :U32)");
		assertThat(printed(lower(iface("  set-text: func(id: string, text: string);"), Backend.WASM_NO_GC_COMPONENT,
				new Directive(WIT, API, "host", "env", FieldStyle.CAMEL))))
			.isEqualTo("(DEFPACKAGE |host| (:USE CL) (:EXPORT |set-text|))\n(RONTOLISP:WASM-IMPORT 'host:|set-text|"
					+ " :FROM \"example:app/api@0.1.0\" :AS \"set-text\" :PARAMS '(:STRING :STRING) :PARAM-NAMES"
					+ " '(\"id\" \"text\") :RETURNS :VOID)");
		// A resource's functions are named as the canonical ABI names them, a handle is
		// the u32 it passes, typed for the wrap (a method's self borrowed, a
		// constructor's result owned), and the drop is the resource's built-in.
		assertThat(printed(lowerKeyvalue(Backend.WASM_NO_GC_COMPONENT, Set.of("bucket-drop"))).lines()
			.map(line -> line.replace(" :FROM \"" + STORE + "\"", ""))
			.toList())
			.containsExactly(
					"(DEFPACKAGE |kv| (:USE CL) (:EXPORT |open| |bucket-new| |bucket-get| |bucket-set| |bucket-count|"
							+ " |bucket-drop|))",
					"(RONTOLISP:WASM-IMPORT 'kv:|open| :AS \"open\" :PARAMS '(:STRING) :PARAM-NAMES"
							+ " '(\"identifier\") :RETURNS :U32)",
					"(RONTOLISP:WASM-IMPORT 'kv:|bucket-new| :AS \"[constructor]bucket\" :PARAMS '(:STRING)"
							+ " :PARAM-NAMES '(\"name\") :RETURNS :U32 :RETURNS-HANDLE \"bucket\")",
					"(RONTOLISP:WASM-IMPORT 'kv:|bucket-get| :AS \"[method]bucket.get\" :PARAMS '(:U32 :STRING)"
							+ " :PARAM-NAMES '(\"self\" \"key\") :RETURNS :STRING :PARAM-HANDLES '((:BORROW"
							+ " \"bucket\") NIL))",
					"(RONTOLISP:WASM-IMPORT 'kv:|bucket-set| :AS \"[method]bucket.set\" :PARAMS '(:U32 :STRING"
							+ " :STRING) :PARAM-NAMES '(\"self\" \"key\" \"value\") :RETURNS :VOID :PARAM-HANDLES"
							+ " '((:BORROW \"bucket\") NIL NIL))",
					"(RONTOLISP:WASM-IMPORT 'kv:|bucket-count| :AS \"[static]bucket.count\" :PARAMS '(:STRING)"
							+ " :PARAM-NAMES '(\"prefix\") :RETURNS :U32)",
					"(RONTOLISP:WASM-IMPORT 'kv:|bucket-drop| :AS \"[resource-drop]bucket\" :PARAMS '(:U32)"
							+ " :PARAM-NAMES '(\"self\") :RETURNS :VOID)");
	}

	@Test
	void theNoGcComponentRefusesWhatItsInstanceTypeCannotName() {
		// A component's import instance type names the REAL WIT types, and the scalar
		// wrap can spell only the flat primitives and the handles of the interface's own
		// resources: a handle of another interface's resource and a list stop at the
		// WIT line, pointing at the default backend's --component.
		assertThatThrownBy(() -> WitImportDirective.lower(
				new Directive(WIT, "wasi:http/outgoing-handler@0.2.0", null, null, FieldStyle.CAMEL), HTTP, WIT,
				Backend.WASM_NO_GC_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit:")
			.hasMessageContaining("'handle': the WIT type of parameter 'request' is a handle of the resource "
					+ "'outgoing-request' of wasi:http/types@0.2.0, which --no-gc --component cannot bind");
		assertThatThrownBy(() -> lowerApi("  tags: func(all: list<string>) -> u32;", Backend.WASM_NO_GC_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith(
					"kv.wit:4: 'tags': the WIT type of parameter 'all' is not one --no-gc --component" + " can carry");
		// An f32 or a char has no scalar spelling on the module either: it would be
		// imported as f64 / i64, which a host implementing the WIT does not link.
		for (String type : List.of("f32", "char")) {
			assertThatThrownBy(() -> lowerApi("  f: func(x: " + type + ") -> " + type + ";", Backend.WASM_NO_GC))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageStartingWith("kv.wit:4: 'f': the WIT type of parameter 'x' is not one --no-gc can carry");
			assertThatThrownBy(
					() -> lowerApi("  f: func(x: " + type + ") -> " + type + ";", Backend.WASM_NO_GC_COMPONENT))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("is not one --no-gc --component can carry");
		}
	}

	@Test
	void theNoGcBackendBindsAnAsyncFuncOnlyAsACallThatWaits() {
		// --no-gc has no value for the future an async func's binding answers, so the
		// member binds under :blocking t alone, as a call that waits and answers its
		// value: the plain import of a core module (the GC module's lowering, which its
		// host answers at once or suspends), and in a component the import its wrap
		// types `async func` and lowers synchronously. Without the option the refusal
		// names the WIT member and line, not the wasm-import the lowering would have
		// produced.
		String body = "  pull: async func(url: string) -> string;";
		Directive blocking = new Directive(WIT, API, null, null, FieldStyle.CAMEL, null, false, false, true, List.of());
		assertThat(printed(lower(iface(body), Backend.WASM_NO_GC, blocking)))
			.isEqualTo(printed(lower(iface(body), Backend.WASM_GC, blocking)));
		assertThat(printed(lower(iface(body), Backend.WASM_NO_GC_COMPONENT, blocking)))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'PULL :FROM \"example:app/api@0.1.0\" :AS \"pull\" :PARAMS"
					+ " '(:STRING) :PARAM-NAMES '(\"url\") :RETURNS :STRING :BLOCKING T)");
		for (Backend backend : List.of(Backend.WASM_NO_GC, Backend.WASM_NO_GC_COMPONENT)) {
			assertThatThrownBy(() -> lowerApi(body, backend)).isInstanceOf(UnsupportedOperationException.class)
				.hasMessage("kv.wit:4: 'pull' is an async func, which --no-gc binds under :blocking t only, as a call"
						+ " that waits and answers its value (the scalar backend has no future value)");
		}
	}

	@Test
	void reportsAWitSyntaxErrorAgainstTheFile() {
		assertThatThrownBy(() -> lower("package example:app@0.1.0;\n\ninterface api {\n  oops:\n}\n", Backend.OTHER,
				new Directive(WIT, API, null, null, FieldStyle.CAMEL)))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageStartingWith("kv.wit: ")
			.hasMessageContaining("at line ")
			.hasCauseInstanceOf(am.ik.wit.WitParseException.class);
	}

}
