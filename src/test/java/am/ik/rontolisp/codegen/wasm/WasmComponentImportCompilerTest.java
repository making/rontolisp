package am.ik.rontolisp.codegen.wasm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.compiler.WitImportDirective;
import am.ik.rontolisp.reader.LispReader;
import am.ik.wasm.ComponentWriter;
import am.ik.wasm.Type;
import am.ik.wasm.WasmImports;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for the {@code --component} lowering of {@code rontolisp:wit-import}: the
 * directive becomes an internal {@code %component-import} form carrying the WIT text, the
 * WASM compiler turns each bound function into a canonical-ABI marshalling defun, and the
 * component gains an instance import it {@code canon lower}s. These run without wasmtime;
 * the end-to-end run against a real {@code wasi:keyvalue} host is
 * {@code examples/wit/keyvalue}.
 */
class WasmComponentImportCompilerTest {

	private static final String KV_WIT = """
			package wasi:keyvalue@0.2.0-draft;

			interface store {
			    variant error {
			        no-such-store,
			        access-denied,
			        other(string)
			    }
			    open: func(identifier: string) -> result<bucket, error>;
			    resource bucket {
			        get: func(key: string) -> result<option<list<u8>>, error>;
			        set: func(key: string, value: list<u8>) -> result<_, error>;
			    }
			}
			""";

	private static final String GL_WIT = """
			package local:webgl@0.1.0;

			interface gl {
			    clear: func(mask: s32);
			    shader-info-log: func(shader: s32) -> string;
			}
			""";

	// Two interfaces of ONE document where the second `use`s the first's RESOURCE -- the
	// shape wasi:http/types has (it does not define `input-stream`, it uses
	// wasi:io/streams'
	// one), reduced to what a unit test can hold.
	private static final String TOKENS_WIT = """
			package local:x@0.1.0;

			interface tokens {
			    resource token {
			        value: func() -> u32;
			    }
			}

			interface bag {
			    use tokens.{token};
			    take: func() -> token;
			}
			""";

	private static final String TOKENS_ID = "local:x/tokens@0.1.0";

	private static final String BAG_ID = "local:x/bag@0.1.0";

	// The prefix of an instance-type declaration that aliases a type IN from the
	// enclosing
	// component: alias (0x02) / sort type (0x03) / target outer (0x02). Its operands (the
	// scope count and the component type index) follow.
	private static final byte[] ALIAS_OUTER_TYPE = { 0x02, 0x03, 0x02 };

	private static WitImportDirective.Directive directive(String iface, String pkg) {
		return new WitImportDirective.Directive("kv.wit", iface, pkg, null, WitImportDirective.FieldStyle.CAMEL);
	}

	private static List<LispVal> lower(String wit, String iface, WitExportDirective.Backend backend) {
		return WitImportDirective.lower(directive(iface, "kv"), wit, "kv.wit", backend);
	}

	// The compile path as RontoLispCli assembles it: the WIT runtime (wit.lisp, which
	// defines the %wit-result envelope unwrapper the result wrappers call) is spliced in
	// when the program references it.
	private static byte[] compileComponent(String source) {
		return compileForms(LispReader.readAllFromString(source));
	}

	// The same path at the level whose core modules keep the names the wiring is written
	// with: every other level shortens them (ComponentCoreNames).
	private static byte[] compileNamedComponent(String source) {
		return compileForms(LispReader.readAllFromString(source), OptimizeLevel.NONE);
	}

	// The same path, from forms a directive lowered rather than from source text.
	private static byte[] compileForms(List<LispVal> forms) {
		return compileForms(forms, OptimizeLevel.DEFAULT);
	}

	private static byte[] compileForms(List<LispVal> forms, OptimizeLevel level) {
		return WasmLispCompiler.builder()
			.component(true)
			.optimize(level)
			.build()
			.compile(am.ik.rontolisp.eval.WitLibrary.process(forms));
	}

	// The same path in SERVE mode: the CLI splices serve.lisp's HTTP glue (ServeLibrary),
	// whose `handle` wrapper is lifted into wasi:http/incoming-handler -- no serve
	// adapter.
	private static byte[] compileServeComponent(String source) {
		List<LispVal> loaded = am.ik.rontolisp.eval.HttpLibrary.process(LispReader.readAllFromString(source),
				am.ik.rontolisp.compiler.WitExportDirective.Backend.WASM_COMPONENT, true);
		return WasmLispCompiler.builder()
			.component(true)
			.optimize(OptimizeLevel.NONE)
			.serve(true)
			.build()
			.compile(am.ik.rontolisp.eval.WitLibrary.process(am.ik.rontolisp.eval.UserMacroExpander.expand(loaded)));
	}

	private static boolean containsAscii(byte[] bytes, String needle) {
		return new String(bytes, StandardCharsets.ISO_8859_1).contains(needle);
	}

	private static boolean containsBytes(byte[] haystack, byte[] needle) {
		for (int i = 0; i + needle.length <= haystack.length; i++) {
			if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
				return true;
			}
		}
		return false;
	}

	// The WIT text as a Lisp string literal, the way it travels inside the internal
	// %component-import form (a `%`-heavy source, so it is concatenated rather than
	// String.format-ed).
	private static String witLiteral(String wit) {
		return "\"" + wit.replace("\n", "\\n").replace("\"", "\\\"") + "\"";
	}

	// The %component-import form of one interface, with its ("member" "lisp-name") pairs
	// (none = a type-only import: an interface imported purely for a type another one
	// uses).
	private static String importForm(String ifaceId, String wit, String... members) {
		return "(rontolisp::%component-import \"" + ifaceId + "\" " + witLiteral(wit) + " " + String.join(" ", members)
				+ ")\n";
	}

	private static WasmComponentImportCompiler.Import parseImport(String ifaceId, String wit, String... members) {
		return WasmComponentImportCompiler
			.parse((LispCons) LispReader.readAllFromString(importForm(ifaceId, wit, members)).get(0));
	}

	/** One top-level component section: its id and its payload. */
	private record Section(int id, byte[] payload) {
	}

	// The component's top-level sections, in order. Splitting them is what makes an
	// assertion about the emitted bytes precise: the same declaration bytes occur inside
	// the embedded core module and inside the fixed WASI import blob (which has `alias
	// outer` declarations of its own), so a search over the whole binary proves nothing.
	private static List<Section> sections(byte[] component) {
		List<Section> sections = new ArrayList<>();
		int pos = 8; // "\0asm" + version 0x0d / layer 0x01
		while (pos < component.length) {
			int id = component[pos++] & 0xff;
			int size = 0;
			int shift = 0;
			int b;
			do {
				b = component[pos++] & 0xff;
				size |= (b & 0x7f) << shift;
				shift += 7;
			}
			while ((b & 0x80) != 0);
			assertThat(pos + size).as("section %d overruns the component", id).isLessThanOrEqualTo(component.length);
			sections.add(new Section(id, Arrays.copyOfRange(component, pos, pos + size)));
			pos += size;
		}
		return sections;
	}

	// The section index of the component import of an interface (one entry per section:
	// appendUserImports writes them one interface at a time).
	private static int importSectionIndex(List<Section> sections, String ifaceId) {
		for (int i = 0; i < sections.size(); i++) {
			Section section = sections.get(i);
			if (section.id() == ComponentWriter.SEC_IMPORT && containsAscii(section.payload(), ifaceId)) {
				return i;
			}
		}
		throw new AssertionError("the component does not import '" + ifaceId + "'");
	}

	// The section index of an interface's instance TYPE: written immediately before the
	// import that references it.
	private static int instanceTypeSectionIndex(List<Section> sections, String ifaceId) {
		for (int i = importSectionIndex(sections, ifaceId) - 1; i >= 0; i--) {
			if (sections.get(i).id() == ComponentWriter.SEC_TYPE) {
				return i;
			}
		}
		throw new AssertionError("no instance type precedes the import of '" + ifaceId + "'");
	}

	// The program's own core module: the LAST of the component's embedded core modules
	// (the
	// memory module and the WASI adapter precede it in every blob variant).
	private static byte[] coreModule(List<Section> sections) {
		byte[] core = null;
		for (Section section : sections) {
			if (section.id() == ComponentWriter.SEC_CORE_MODULE) {
				core = section.payload();
			}
		}
		return Objects.requireNonNull(core, "the component embeds no core module");
	}

	// The bytes a core module's import section carries for a FUNC import of (module,
	// field): the two length-prefixed names, then importdesc 0x00. Both names are short,
	// so
	// each length is a one-byte LEB128. (The type index that follows is not checked here
	// --
	// theComponentImportingADropValidates is what cross-checks it against the canon
	// resource.drop, which is the only place the two sides can disagree.)
	private static byte[] coreFuncImport(String module, String field) {
		byte[] m = module.getBytes(StandardCharsets.UTF_8);
		byte[] f = field.getBytes(StandardCharsets.UTF_8);
		byte[] entry = new byte[m.length + f.length + 3];
		entry[0] = (byte) m.length;
		System.arraycopy(m, 0, entry, 1, m.length);
		entry[1 + m.length] = (byte) f.length;
		System.arraycopy(f, 0, entry, 2 + m.length, f.length);
		entry[entry.length - 1] = 0x00; // importdesc: func
		return entry;
	}

	// The component type index an instance import points at -- the trailing `0x05 <type>`
	// externdesc of the single entry its section carries. Every index here is a one-byte
	// LEB128 (a component has a few dozen types, not a few hundred).
	private static int importedInstanceTypeIndex(List<Section> sections, String ifaceId) {
		byte[] payload = sections.get(importSectionIndex(sections, ifaceId)).payload();
		assertThat(payload[payload.length - 2]).as("externdesc: instance").isEqualTo((byte) 0x05);
		return payload[payload.length - 1];
	}

	// The keyvalue program the component tests compile: one interface, two bound members
	// of which one is called, and (unlike the tokens/bag pair below) nothing used from
	// another interface.
	private static byte[] keyvalueComponent(OptimizeLevel level) {
		return compileForms(
				LispReader.readAllFromString("(defpackage kv (:use cl) (:shadow \"OPEN\") (:export \"OPEN\"))\n"
						+ importForm("wasi:keyvalue/store@0.2.0-draft", KV_WIT, "(\"open\" \"KV::%OPEN\")",
								"(\"bucket-get\" \"KV::%BUCKET-GET\")")
						+ "(defun kv:open (identifier) (rontolisp::%wit-result (kv::%open identifier)))\n"
						+ "(print (kv:open \"\"))\n"),
				level);
	}

	// A program over the tokens/bag pair, with the two %component-import forms written in
	// the given source order.
	private static byte[] tokensAndBagComponent(boolean providerFirst) {
		String tokens = importForm(TOKENS_ID, TOKENS_WIT, "(\"token-value\" \"TK:TOKEN-VALUE\")");
		String bag = importForm(BAG_ID, TOKENS_WIT, "(\"take\" \"BG:TAKE\")");
		return compileComponent("(defpackage tk (:use cl) (:export \"TOKEN-VALUE\"))\n"
				+ "(defpackage bg (:use cl) (:export \"TAKE\"))\n" + (providerFirst ? tokens + bag : bag + tokens)
				+ "(print (tk:token-value (bg:take)))\n");
	}

	// A program that binds the `token` resource's DROP -- the one binding WIT declares no
	// function for -- alongside one of its methods.
	private static byte[] tokensDropComponent(OptimizeLevel level) {
		return compileForms(
				LispReader.readAllFromString("(defpackage tk (:use cl) (:export \"TOKEN-VALUE\" \"TOKEN-DROP\"))\n"
						+ importForm(TOKENS_ID, TOKENS_WIT, "(\"token-value\" \"TK:TOKEN-VALUE\")",
								"(:drop \"token\" \"TK:TOKEN-DROP\")")
						+ "(print (tk:token-value 1))\n(tk:token-drop 1)\n"),
				level);
	}

	// The same program as the DIRECTIVE lowers it, with and without a call to the drop --
	// which is the only thing that decides whether one is bound at all.
	private static byte[] tokensComponentNaming(boolean drop) {
		// The package designator matches what WitImportDirective.parse yields for
		// `:package tk` under the reader's upcase premise -- the symbol reads as TK -- so
		// the
		// directive's own output lines up with the hand-written preDrops form (which
		// spells
		// the package TK too). Passing the lowercase "tk" here left the package name "tk"
		// in
		// the emitted string table while preDrops carried "TK", so the byte-identity pin
		// saw
		// a spurious difference.
		List<LispVal> forms = new ArrayList<>(WitImportDirective.lower(
				new WitImportDirective.Directive("x.wit", TOKENS_ID, "TK", null, WitImportDirective.FieldStyle.CAMEL),
				TOKENS_WIT, "x.wit", WitExportDirective.Backend.WASM_COMPONENT, java.util.Set.of("token-value"),
				drop ? java.util.Set.of("token-drop") : java.util.Set.of()));
		forms.addAll(LispReader.readAllFromString("(print (tk:token-value 1))" + (drop ? "\n(tk:token-drop 1)" : "")));
		return compileForms(forms, OptimizeLevel.NONE);
	}

	@Test
	void lowersToAComponentImportFormCarryingTheWitText() {
		List<LispVal> forms = lower(KV_WIT, "wasi:keyvalue/store@0.2.0-draft",
				WitExportDirective.Backend.WASM_COMPONENT);
		// (defpackage kv ...), the %component-import form, then the result wrappers.
		assertThat(forms.get(0).print()).startsWith("(DEFPACKAGE |kv|");
		String componentImport = forms.get(1).print();
		assertThat(componentImport).startsWith("(RONTOLISP::%COMPONENT-IMPORT \"wasi:keyvalue/store@0.2.0-draft\"");
		// The WIT text travels inside the form: the WASM compiler reads no files (the
		// browser playground has no filesystem).
		assertThat(componentImport).contains("interface store");
		// Every function of this interface returns a result, so each binds an internal
		// raw
		// name and a public wrapper that unwraps the envelope (and signals the error
		// arm).
		assertThat(componentImport).contains("(\"open\" \"kv::%open\")");
		assertThat(forms.stream().map(LispVal::print))
			.anyMatch(form -> form.startsWith("(DEFUN kv:|open| (|identifier|) (RONTOLISP::%WIT-RESULT (kv::|%open|"));
	}

	@Test
	void bindsOnlyTheMembersTheProgramCalls() {
		// The component path skips --optimize's core tree shaker, so an unused interface
		// function is pruned at the directive instead.
		List<LispVal> forms = WitImportDirective.lower(directive("wasi:keyvalue/store@0.2.0-draft", "kv"), KV_WIT,
				"kv.wit", WitExportDirective.Backend.WASM_COMPONENT, java.util.Set.of("open", "bucket-get"));
		String componentImport = forms.get(1).print();
		assertThat(componentImport).contains("(\"open\"").contains("(\"bucket-get\"");
		assertThat(componentImport).doesNotContain("bucket-set");
	}

	@Test
	void aFlatInterfaceNeedsNoResultWrapper() {
		List<LispVal> forms = lower(GL_WIT, "local:webgl/gl", WitExportDirective.Backend.WASM_COMPONENT);
		// No function here returns a result, so each binds its public name directly.
		assertThat(forms.get(1).print()).contains("(\"clear\" \"kv:clear\")")
			.contains("(\"shader-info-log\" \"kv:shader-info-log\")");
		assertThat(forms.stream().map(LispVal::print)).noneMatch(form -> form.contains("%WIT-RESULT"));
	}

	@Test
	void componentImportsTheInterfaceAndLowersItsFunctions() {
		byte[] component = keyvalueComponent(OptimizeLevel.NONE);
		// The component declares the interface as an instance import, and the core module
		// imports its canonical-ABI function names from it.
		assertThat(containsAscii(component, "wasi:keyvalue/store@0.2.0-draft")).isTrue();
		assertThat(containsAscii(component, "[method]bucket.get")).isTrue();
		assertThat(containsAscii(component, "open")).isTrue();
		// of a bound member the program never calls, a shaken component declares nothing
		byte[] shaken = keyvalueComponent(OptimizeLevel.DEFAULT);
		assertThat(containsAscii(shaken, "wasi:keyvalue/store@0.2.0-draft")).isTrue();
		assertThat(containsAscii(shaken, "[method]bucket.get")).isFalse();
		assertThat(containsAscii(shaken, "open")).isTrue();
	}

	// A keyvalue component binding the given members, with or without (:octets t).
	private static byte[] keyvalueMembers(boolean octets, String... members) {
		List<String> entries = new ArrayList<>();
		if (octets) {
			entries.add("(:octets t)");
		}
		StringBuilder calls = new StringBuilder();
		for (String member : members) {
			entries.add("(\"" + member + "\" \"KV::%" + member.toUpperCase(java.util.Locale.ROOT) + "\")");
			calls.append("(print (kv::%").append(member).append(" 1 \"k\"))\n");
		}
		return compileComponent("(defpackage kv (:use cl))\n"
				+ importForm("wasi:keyvalue/store@0.2.0-draft", KV_WIT, entries.toArray(String[]::new)) + calls);
	}

	@Test
	void anOctetsBindingLiftsAListOfOctetsThroughTheBytesHelperOnly() {
		// open lifts no list<u8>: (:octets t) changes no byte of it
		assertThat(compileComponent("(defpackage kv (:use cl))\n"
				+ importForm("wasi:keyvalue/store@0.2.0-draft", KV_WIT, "(:octets t)", "(\"open\" \"KV::%OPEN\")")
				+ "(print (kv::%open \"\"))\n"))
			.isEqualTo(compileComponent("(defpackage kv (:use cl))\n"
					+ importForm("wasi:keyvalue/store@0.2.0-draft", KV_WIT, "(\"open\" \"KV::%OPEN\")")
					+ "(print (kv::%open \"\"))\n"));
		// bucket-get's option<list<u8>> does: the module gains _bytes_from_mem
		assertThat(keyvalueMembers(true, "bucket-get")).isNotEqualTo(keyvalueMembers(false, "bucket-get"));
		assertThat(parseImport("wasi:keyvalue/store@0.2.0-draft", KV_WIT, "(:octets t)",
				"(\"bucket-get\" \"KV::%BUCKET-GET\")", "(\"open\" \"KV::%OPEN\")")
			.decls()
			.stream()
			.map(WasmComponentImportCompiler.Decl::liftsOctets)).containsExactly(true, false);
	}

	@Test
	void twoBindingsOfOneMemberDeclareItOnce() {
		// mergeByIface keeps both bindings' wrappers (each may lift differently), and the
		// component instance declares the member once: a second `open` export failed
		// the component's validation
		WasmComponentImportCompiler.Import text = parseImport("wasi:keyvalue/store@0.2.0-draft", KV_WIT,
				"(\"open\" \"KV::%OPEN\")", "(:drop \"bucket\" \"KV::BUCKET-DROP\")");
		WasmComponentImportCompiler.Import octets = parseImport("wasi:keyvalue/store@0.2.0-draft", KV_WIT,
				"(:octets t)", "(\"open\" \"KVO::%OPEN\")", "(:drop \"bucket\" \"KVO::BUCKET-DROP\")");
		WasmComponentImportCompiler.Import merged = WasmComponentImportCompiler.mergeByIface(List.of(text, octets))
			.get(0);
		assertThat(merged.decls()).hasSize(2);
		assertThat(merged.distinctDecls()).containsExactly(text.decls().get(0));
		assertThat(merged.distinctDrops()).hasSize(1);
		WitComponentTypeEncoder.OuterResources none = (owner, resource) -> 0;
		assertThat(WitComponentTypeEncoder.encode(merged, none, new java.util.LinkedHashSet<>()).bytes())
			.isEqualTo(WitComponentTypeEncoder.encode(text, none, new java.util.LinkedHashSet<>()).bytes());
		// an async func one binding waits on and another starts would be lowered twice,
		// two functions of one name in the instance type
		String pull = "package local:x@0.1.0;\n\ninterface s {\n    pull: async func() -> u32;\n}\n";
		WasmComponentImportCompiler.Import waiting = parseImport("local:x/s@0.1.0", pull, "(\"pull\" \"S::PULL\")");
		WasmComponentImportCompiler.Import started = parseImport("local:x/s@0.1.0", pull,
				"(:async-start \"pull\" \"T::PULL-START\" \"T::PULL-WAIT\")");
		assertThatThrownBy(() -> WasmComponentImportCompiler.mergeByIface(List.of(waiting, started)))
			.hasMessage("rontolisp:wit-import binds the async func 'pull' of local:x/s@0.1.0 both as a call that "
					+ "waits (:blocking t) and as one that does not, which a component lowers once");
	}

	@Test
	void anImportFreeComponentIsUnchanged() {
		// The wiring emits nothing without an import, so no index shifts: the guard that
		// keeps every existing component byte-identical.
		byte[] plain = compileComponent("(print (+ 1 2))");
		assertThat(containsAscii(plain, "wasi:keyvalue")).isFalse();
		// An interface whose bound functions nothing the core module keeps calls is no
		// import either: java.lisp's System.exit under a Java program's main that
		// cannot throw.
		String gl = "(defpackage gl (:use cl))\n";
		assertThat(compileComponent(gl + importForm("local:webgl/gl@0.1.0", GL_WIT, "(\"clear\" \"GL::CLEAR\")")
				+ "(defun never () (gl::clear 0))\n(print (+ 1 2))"))
			.isEqualTo(compileComponent(gl + "(defun never () nil)\n(print (+ 1 2))"));
		// Not one section, not one type index: without this, adding the import machinery
		// to
		// the builder would have moved every hardcoded index the fixed WASI blobs are
		// wired
		// with, and every component ever emitted would have changed shape.
		ComponentWriter writer = new ComponentWriter();
		byte[] preamble = writer.toByteArray();
		WasmComponentBuilder.Appended appended = WasmComponentBuilder.appendUserImports(writer, List.of(), 0, 0, 0, 0,
				new WasmComponentBuilder.AnswerRealloc());
		assertThat(writer.toByteArray()).isEqualTo(preamble);
		assertThat(appended).isEqualTo(WasmComponentBuilder.Appended.NONE);
	}

	@Test
	void anInterfaceThatUsesNoForeignTypeProjectsNothing() {
		// The cross-interface projection is INERT for an interface that uses nothing from
		// another: it costs no alias and no extra component type, so the type cursor the
		// fixed WASI wiring downstream is compiled against shifts by the import count
		// alone
		// -- which is what keeps every component emitted before the projection existed
		// byte-identical.
		WasmComponentImportCompiler.Import kv = parseImport("wasi:keyvalue/store@0.2.0-draft", KV_WIT,
				"(\"open\" \"KV::%OPEN\")", "(\"bucket-get\" \"KV::%BUCKET-GET\")");
		assertThat(WitComponentTypeEncoder.foreignResourcesOf(kv)).isEmpty();
		assertThat(WasmComponentBuilder
			.appendUserImports(new ComponentWriter(), List.of(kv), 0, 0, 0, 0, new WasmComponentBuilder.AnswerRealloc())
			.types()).isEqualTo(1);
		// Its `bucket` is its own, so the instance type DECLARES the resource rather than
		// aliasing one in from the enclosing component.
		List<Section> sections = sections(keyvalueComponent(OptimizeLevel.DEFAULT));
		byte[] instanceType = sections.get(instanceTypeSectionIndex(sections, "wasi:keyvalue/store@0.2.0-draft"))
			.payload();
		assertThat(instanceType).containsSequence(ComponentWriter.instanceDeclExportResource("bucket"));
		assertThat(containsBytes(instanceType, ALIAS_OUTER_TYPE)).isFalse();
	}

	@Test
	void followsATypeAliasWhoseTargetIsItselfAName() {
		// `type headers = fields` -- the shape every wasi:http-flavored interface writes.
		// WitTypeMapper classifies a type STRUCTURALLY, so only the resolver can follow
		// an
		// alias to a named definition; the directive must do that before asking for the
		// representation.
		String aliasWit = """
				package local:x@0.1.0;

				interface s {
				    resource fields {
				        constructor();
				    }
				    type headers = fields;
				    send: func(h: headers) -> u32;
				}
				""";
		assertThat(lower(aliasWit, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT).get(1).print())
			.contains("(\"send\" \"kv:send\")");
		// Preview 1 wants the same alias resolved down to its flat designator.
		assertThat(lower(aliasWit, "local:x/s", WitExportDirective.Backend.WASM_GC).stream().map(LispVal::print))
			.anyMatch(form -> form.contains("WASM-IMPORT") && form.contains("send") && form.contains(":INT"));
	}

	// wasi:filesystem@0.3.0 as wasmtime serves it, trimmed: every case of the host's
	// error-code, a function the runtime binds (create-directory-at), one only a program
	// does (sync) -- and one WASI 0.3.0 does not have (chmod).
	static final String WASI_FS_WIT = """
			package wasi:filesystem@0.3.0;

			interface types {
			    variant error-code {
			        access, already, bad-descriptor, busy, deadlock, quota, exist, file-too-large,
			        illegal-byte-sequence, in-progress, interrupted, invalid, io, is-directory, loop,
			        too-many-links, message-size, name-too-long, no-device, no-entry, no-lock,
			        insufficient-memory, insufficient-space, not-directory, not-empty, not-recoverable,
			        unsupported, no-tty, no-such-device, overflow, not-permitted, pipe, read-only,
			        invalid-seek, text-file-busy, cross-device, other(option<string>),
			    }
			    resource descriptor {
			        create-directory-at: async func(path: string) -> result<_, error-code>;
			        sync: async func() -> result<_, error-code>;
			        chmod: async func(mode: u32) -> result<_, error-code>;
			    }
			}

			interface preopens {
			    use types.{descriptor};
			    get-directories: func() -> list<tuple<descriptor, string>>;
			}
			""";

	@Test
	void anInterfaceOfTheWasiSurfaceIsBoundFromItAsItDeclaresIt() {
		// The base component imports wasi:filesystem for its own file I/O, and a
		// component cannot import an interface twice: a program's binding of it is
		// lowered from that import, which declares every function of the interface
		// (`sync` too, which no runtime path binds). So one instance serves the
		// runtime's `open` and the program, and a descriptor is the host's one type.
		byte[] component = compileForms(filesystemBinding(WASI_FS_WIT, "descriptor-sync", "(fs:descriptor-sync dir)"));
		for (String iface : List.of("wasi:filesystem/types@0.3.0", "wasi:filesystem/preopens@0.3.0")) {
			assertThat(sections(component).stream()
				.filter(section -> section.id() == ComponentWriter.SEC_IMPORT
						&& containsAscii(section.payload(), iface)))
				.as(iface)
				.hasSize(1);
		}
		// What that import does not declare, or declares otherwise, the host would not
		// answer as the binding reads it: refused in words.
		assertThatThrownBy(
				() -> compileForms(filesystemBinding(WASI_FS_WIT, "descriptor-chmod", "(fs:descriptor-chmod dir 420)")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("cannot bind '[method]descriptor.chmod'")
			.hasMessageContaining("own WASI surface, and that import declares only [");
		assertThatThrownBy(() -> compileForms(filesystemBinding(WASI_FS_WIT.replace("cross-device, ", ""),
				"descriptor-create-directory-at", "(fs:descriptor-create-directory-at dir \"notes\")")))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("cannot bind '[method]descriptor.create-directory-at'")
			.hasMessageContaining("where its result is ...cross-device(_), other(option<string>)}>, not the WIT's "
					+ "...other(option<string>)}>");
	}

	// A program binding one member of wasi:filesystem/types (blocking, as the Java front
	// end's bindings do) on the preopened directory, and releasing it, beside a file the
	// runtime's own `open` writes.
	static List<LispVal> filesystemBinding(String wit, String member, String call) {
		List<LispVal> forms = new ArrayList<>();
		forms.addAll(WitImportDirective.lower(
				new WitImportDirective.Directive("fs.wit", "wasi:filesystem/types@0.3.0", "FS", null,
						WitImportDirective.FieldStyle.CAMEL, null, false, false, true, List.of()),
				wit, "fs.wit", WitExportDirective.Backend.WASM_COMPONENT, java.util.Set.of(member),
				java.util.Set.of("descriptor-drop")));
		forms.addAll(WitImportDirective.lower(
				new WitImportDirective.Directive("fs.wit", "wasi:filesystem/preopens@0.3.0", "PRE", null,
						WitImportDirective.FieldStyle.CAMEL, null, false, false, true, List.of()),
				wit, "fs.wit", WitExportDirective.Backend.WASM_COMPONENT, java.util.Set.of("get-directories"),
				java.util.Set.of()));
		forms.addAll(LispReader.readAllFromString("(let ((dir (first (first (pre:get-directories)))))\n  (print " + call
				+ ")\n  (fs:descriptor-drop dir))\n"
				+ "(with-open-file (out \"notes/a.txt\" :direction :output) (write-string \"a\" out))\n"));
		return forms;
	}

	@Test
	void aStreamOrFutureHandleMarshalsAsABareI32AtTheBoundary() {
		// A stream<u8>/future<...> crosses the boundary as its bare i32 end handle (the
		// resource-handle convention): a function returning one compiles, and the core
		// module imports it with the flat (result i32) signature. Reading/writing
		// through the handle is the async built-ins' job, not this lowering's.
		String streamWit = """
				package local:x@0.1.0;

				interface s {
				    read: func() -> stream<u8>;
				    feed: func(body: stream<u8>);
				}
				""";
		// READ is shadowed: exporting the inherited name would re-export cl's READ.
		String program = "(defpackage sx (:use cl) (:shadow \"READ\") (:export \"READ\" \"FEED\"))\n"
				+ importForm("local:x/s", streamWit, "(\"read\" \"SX:READ\")", "(\"feed\" \"SX:FEED\")")
				+ "(sx:feed (sx:read))\n";
		byte[] component = compileNamedComponent(program);
		assertThat(containsAscii(component, "local:x/s")).isTrue();
		List<Section> sections = sections(component);
		byte[] core = coreModule(sections);
		assertThat(containsBytes(core, coreFuncImport("local:x/s", "read"))).isTrue();
		assertThat(containsBytes(core, coreFuncImport("local:x/s", "feed"))).isTrue();
	}

	@Test
	void encodesAStreamU8AndAFutureResultInTheInstanceTypeByDerivedIndex() {
		// The instance type describes the imported interface's signature to the host. A
		// stream<u8> inlines its u8 element (like the base adapter's own stream<u8>) and
		// a
		// future<result<_, error-code>> is a defined future over a defined result -- both
		// component-type indices DERIVED from the WIT, not hardcoded. A future of a
		// primitive inlines it, as a stream does: a primitive has no type index.
		String wit = """
				package local:x@0.3.0;

				interface streaming {
				    enum error-code { failed }
				    read-body: func(body: stream<u8>) -> future<result<_, error-code>>;
				    ready: func() -> future<u32>;
				}
				""";
		WasmComponentImportCompiler.Import imported = parseImport("local:x/streaming@0.3.0", wit,
				"(\"read-body\" \"SX:READ-BODY\")", "(\"ready\" \"SX:READY\")");
		byte[] instanceType = WitComponentTypeEncoder.encode(imported, (ownerId, resource) -> {
			throw new AssertionError("no foreign resource expected: " + ownerId + "#" + resource);
		}, new java.util.LinkedHashSet<>()).bytes();
		// stream<u8> inlines its u8 element -- the exact bytes the base adapter's
		// stream<u8>
		// uses.
		assertThat(containsBytes(instanceType, ComponentWriter.definedStream(ComponentWriter.VT_U8))).isTrue();
		// The completion's error-code crosses as a keyword enum declaration; its presence
		// confirms the future<result<...>> payload chain was walked and encoded.
		assertThat(containsBytes(instanceType, ComponentWriter.definedEnumOf(List.of("failed")))).isTrue();
		assertThat(containsBytes(instanceType, new byte[] { 0x65, 0x01, (byte) ComponentWriter.VT_U32 })).isTrue();
	}

	// A probe interface over every parameter shape the canonical ABI flattens: a variant
	// with a payload-less and a string-payload case, an enum, a record, a tuple, an
	// option,
	// and a result whose arms carry a record and a string.
	private static final String RICH_PARAM_WIT = """
			package local:x@0.1.0;

			interface s {
			    variant method {
			        get,
			        post,
			        other(string)
			    }
			    enum color {
			        red,
			        green
			    }
			    record point {
			        x: s32,
			        y: s32,
			    }
			    resource thing {
			        constructor();
			        set-method: func(m: method) -> result<_, string>;
			        paint: func(c: color);
			        move-to: func(p: point);
			        span: func(t: tuple<s32, string>);
			        nudge: func(p: option<point>);
			        send: func(r: result<point, string>);
			    }
			}
			""";

	@Test
	void richParametersCrossTheComponentBoundary() {
		// Parameters flatten, so every shape the canonical ABI flattens crosses: a
		// variant
		// (payload-less or payload-bearing), an enum, a record, a tuple, an option, a
		// result.
		List<LispVal> forms = lower(RICH_PARAM_WIT, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(forms.get(1).print()).contains("(\"thing-paint\" \"kv:thing-paint\")")
			.contains("(\"thing-move-to\" \"kv:thing-move-to\")")
			.contains("(\"thing-span\" \"kv:thing-span\")")
			.contains("(\"thing-nudge\" \"kv:thing-nudge\")")
			.contains("(\"thing-send\" \"kv:thing-send\")")
			// set-method returns a result, so it keeps the raw name + wrapper split.
			.contains("(\"thing-set-method\" \"kv::%thing-set-method\")");
	}

	@Test
	void lowersRichParametersThroughTheCanonicalAbi() {
		String witLiteral = "\"" + RICH_PARAM_WIT.replace("\n", "\\n").replace("\"", "\\\"") + "\"";
		byte[] component = compileComponent(
				"(defpackage kv (:use cl) (:export \"THING-NEW\" \"THING-SET-METHOD\" \"THING-PAINT\" "
						+ "\"THING-MOVE-TO\" \"THING-SPAN\" \"THING-NUDGE\" \"THING-SEND\"))\n"
						+ "(rontolisp::%component-import \"local:x/s\" " + witLiteral
						+ " (\"thing-new\" \"KV:THING-NEW\") (\"thing-set-method\" \"KV::%THING-SET-METHOD\")"
						+ " (\"thing-paint\" \"KV:THING-PAINT\") (\"thing-move-to\" \"KV:THING-MOVE-TO\")"
						+ " (\"thing-span\" \"KV:THING-SPAN\") (\"thing-nudge\" \"KV:THING-NUDGE\")"
						+ " (\"thing-send\" \"KV:THING-SEND\"))\n"
						+ "(defun kv:thing-set-method (self m) (rontolisp::%wit-result (kv::%thing-set-method self m)))\n"
						+ "(let ((th (kv:thing-new)))\n" + "  (kv:thing-set-method th :get)\n"
						+ "  (kv:thing-set-method th '(:other . \"PATCH\"))\n" + "  (kv:thing-paint th :red)\n"
						+ "  (kv:thing-move-to th '(:x 1 :y 2))\n" + "  (kv:thing-span th '(1 \"A\"))\n"
						+ "  (kv:thing-nudge th nil)\n" + "  (kv:thing-send th '(:ok :x 1 :y 2))\n"
						+ "  (kv:thing-send th '(:error . \"BOOM\")))\n");
		assertThat(containsAscii(component, "local:x/s")).isTrue();
		assertThat(containsAscii(component, "[method]thing.set-method")).isTrue();
		assertThat(containsAscii(component, "[method]thing.send")).isTrue();
	}

	// The shape that broke the first cut of this: `wasi:http`'s `error-code` -- 39 cases,
	// payloads that are records of options of strings -- inside a `result` ARGUMENT. It
	// is
	// the ONE call that sends a serve-mode response, so it is the whole point of the
	// work.
	private static final String DEEP_VARIANT_WIT = """
			package local:x@0.1.0;

			interface s {
			    record dns-error-payload {
			        rcode: option<string>,
			        info-code: option<u16>,
			    }
			    record field-size-payload {
			        field-name: option<string>,
			        field-size: option<u32>,
			    }
			    variant error-code {
			        dns-timeout,
			        dns-error(dns-error-payload),
			        http-request-body-size(option<u64>),
			        http-request-header-size(option<field-size-payload>),
			        http-response-trailer-size(field-size-payload),
			        internal-error(option<string>),
			    }
			    resource response-outparam {
			        set: static func(param: response-outparam, response: result<u32, error-code>);
			    }
			}
			""";

	@Test
	void lowersAParameterThatNestsThroughResultVariantOptionAndRecord() {
		// The scratch a wrapper needs is a property of how deeply its parameter types
		// NEST,
		// so the local pools are measured, not fixed: this one reaches
		// result -> variant -> option -> record -> option<string>, five levels, and a
		// fixed
		// pool sized for anything shallower simply runs out.
		String witLiteral = "\"" + DEEP_VARIANT_WIT.replace("\n", "\\n").replace("\"", "\\\"") + "\"";
		byte[] component = compileComponent("(defpackage kv (:use cl) (:export \"RESPONSE-OUTPARAM-SET\"))\n"
				+ "(rontolisp::%component-import \"local:x/s\" " + witLiteral
				+ " (\"response-outparam-set\" \"KV:RESPONSE-OUTPARAM-SET\"))\n"
				+ "(kv:response-outparam-set 1 '(:ok . 200))\n"
				+ "(kv:response-outparam-set 1 '(:error :dns-error :rcode \"NXDOMAIN\" :info-code 3))\n"
				+ "(kv:response-outparam-set 1 '(:error :http-request-header-size :field-name \"x\" :field-size 9))\n");
		assertThat(containsAscii(component, "[static]response-outparam.set")).isTrue();
	}

	@Test
	void rejectsAnEmptyRecordNamingTheWitLine() {
		// The component model has no empty record type, so this would otherwise surface
		// as
		// an unreadable component rather than a compile error.
		String emptyRecordWit = """
				package local:x@0.1.0;

				interface s {
				    record nothing {
				    }
				    take: func(n: nothing);
				}
				""";
		assertThatThrownBy(() -> lower(emptyRecordWit, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("kv.wit:6")
			.hasMessageContaining("declares no fields");
	}

	@Test
	@EnabledIf("am.ik.rontolisp.codegen.wasm.WitOracleE2eTest#wasmToolsIsAvailable")
	void aListParameterStagesACanonicalArrayThatValidates(@TempDir Path tempDir) throws Exception {
		// A list<T> parameter is staged as a canonical array, each element stored through
		// the memory lowering -- a scalar, a record, a list inside a list, a list inside
		// a variant payload, and one in a spilled async call's argument area. Flags
		// cross as the bits of a list of keywords, flat and in memory at each of their
		// three widths. The wrapper bodies are worth what a real validator says of
		// them; the round trip against a host is WasmLispCompilerIntegrationTest's.
		String listParamWit = """
				package local:x@0.1.0;

				interface s {
				    record point { x: s32, y: s32 }
				    flags perm { read, write }
				    flags days { mon, tue, wed, thu, fri, sat, sun, off, any }
				    flags bits { b0, b1, b2, b3, b4, b5, b6, b7, b8, b9, b10, b11, b12, b13, b14, b15, b16 }
				    record modes { p: perm, d: days, b: bits }
				    chmod: func(p: perm) -> perm;
				    spread: func(m: modes, all: list<days>) -> modes;
				    plot: func(xs: list<s32>, pts: list<point>);
				    grid: func(rows: list<list<u32>>, tag: option<list<string>>);
				    send: async func(a: u32, b: u32, c: u32, d: u32, names: list<string>);
				}
				""";
		Path file = tempDir.resolve("list-param.wasm");
		Files.write(file, compileForms(lower(listParamWit, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT)));
		Process process = new ProcessBuilder("wasm-tools", "validate", "--features", "all", file.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as(output).isZero();
	}

	@Test
	void rejectsAnOptionNestedInsideAnOptionParameter() {
		// Both `none` and `some(none)` would be nil: the shape has no rontolisp value.
		String nestedOptionWit = """
				package local:x@0.1.0;

				interface s {
				    maybe: func(v: option<option<s32>>);
				}
				""";
		assertThatThrownBy(() -> lower(nestedOptionWit, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("kv.wit:4")
			.hasMessageContaining("nests an option directly inside an option");
	}

	@Test
	void richResultsCrossTheComponentBoundary() {
		// The lift side is recursive, so a record / variant / list / option result binds
		// where the same type would be refused as a parameter.
		String richWit = """
				package local:x@0.1.0;

				interface s {
				    record point {
				        x: s32,
				        y: s32,
				    }
				    enum color {
				        red,
				        green,
				    }
				    where-is: func(name: string) -> option<point>;
				    palette: func() -> list<color>;
				}
				""";
		List<LispVal> forms = lower(richWit, "local:x/s", WitExportDirective.Backend.WASM_COMPONENT);
		assertThat(forms.get(1).print()).contains("(\"where-is\" \"kv:where-is\")")
			.contains("(\"palette\" \"kv:palette\")");
	}

	// The interface whose RESULTS are inspected by raw tag: an enum, a variant (a
	// payload-less and a payload-bearing case) and a nested result (a list<result>, whose
	// inner envelope is not unwrapped -- only a top-level result is). Under the reader's
	// upcase premise a user writes (eq (kv:get-color) :red) / (:ok . v), which reads
	// upcased, so the lift MUST spell the case names / the (:ok . v) envelope UPCASED or
	// every such comparison silently misses (the wasi:http `method`
	// variant is the real-host instance of the same lift, pinned end-to-end by
	// ServeMethodCaseComponentE2eTest).
	private static final String RAW_TAG_RESULT_WIT = """
			package local:x@0.1.0;

			interface s {
			    enum color {
			        red,
			        green,
			    }
			    variant shape {
			        circle,
			        labeled(string),
			    }
			    get-color: func() -> color;
			    classify: func(n: s32) -> shape;
			    probe: func() -> list<result<s32, string>>;
			}
			""";

	@Test
	void liftsAVariantEnumAndResultTagUpcasedSoRawInspectionMatchesUserData() {
		String witLiteral = "\"" + RAW_TAG_RESULT_WIT.replace("\n", "\\n").replace("\"", "\\\"") + "\"";
		byte[] component = compileComponent("(defpackage kv (:use cl) (:export \"GET-COLOR\" \"CLASSIFY\" \"PROBE\"))\n"
				+ "(rontolisp::%component-import \"local:x/s\" " + witLiteral
				+ " (\"get-color\" \"KV:GET-COLOR\") (\"classify\" \"KV:CLASSIFY\") (\"probe\" \"KV:PROBE\"))\n"
				+ "(print (kv:get-color))\n(print (kv:classify 5))\n(print (kv:probe))\n");
		// The enum / variant case names and the (:ok . v) / (:error . e) envelope heads
		// all
		// lift UPCASED -- the keyword a user compares against reads upcased too, so this
		// is
		// what makes the raw-tag comparison hit.
		assertThat(containsAscii(component, ":RED")).as("enum case lifts upcased").isTrue();
		assertThat(containsAscii(component, ":GREEN")).isTrue();
		assertThat(containsAscii(component, ":CIRCLE")).as("variant case lifts upcased").isTrue();
		assertThat(containsAscii(component, ":LABELED")).isTrue();
		assertThat(containsAscii(component, ":OK")).as("result envelope head lifts upcased").isTrue();
		assertThat(containsAscii(component, ":ERROR")).isTrue();
		// None of these are lowered here (no function TAKES them as a parameter), so the
		// only emitter is the lift: a regression to a lowercase lift would drop the upper
		// spelling AND surface the lower one, so the enum/variant lowercase forms must be
		// absent.
		assertThat(containsAscii(component, ":red")).as("no lowercase enum lift remains").isFalse();
		assertThat(containsAscii(component, ":circle")).as("no lowercase variant lift remains").isFalse();
		assertThat(containsAscii(component, ":labeled")).isFalse();
	}

	@Test
	void aServedComponentImportsTheInterfaceAlongsideItsFixedWasiHttpSurface() {
		// A rontolisp:http-handler component wraps the preview1 bridge and the serve core
		// (http.lisp's HTTP glue, whose wasi:http imports are lowered from the block), so
		// its index bookkeeping is its own -- but an ADDITIONAL user import rides the
		// same appendUserImports wiring as the other variants, and the fixed
		// wasi:http/handler export survives it.
		String witLiteral = "\"" + KV_WIT.replace("\n", "\\n").replace("\"", "\\\"") + "\"";
		byte[] component = compileServeComponent("(defpackage kv (:use cl) (:export \"OPEN\"))\n"
				+ "(rontolisp::%component-import \"wasi:keyvalue/store@0.2.0-draft\" " + witLiteral
				+ " (\"open\" \"KV::%OPEN\") (\"bucket-get\" \"KV::%BUCKET-GET\"))\n"
				+ "(defun kv:open (identifier) (rontolisp::%wit-result (kv::%open identifier)))\n"
				+ "(defun handle (env) (list 200 nil (list (kv:open \"\"))))\n" + "(rontolisp:http-handler 'handle)\n");
		assertThat(containsAscii(component, "wasi:keyvalue/store@0.2.0-draft")).isTrue();
		assertThat(containsAscii(component, "[method]bucket.get")).isTrue();
		assertThat(containsAscii(component, "wasi:http/handler@0.3.0")).isTrue();
	}

	@Test
	void aUsedResourceIsTheDefiningInterfacesOwnType() {
		// A component-model resource is NOMINAL, so `bag`'s `token` must BE the `token`
		// of
		// `tokens`: the component projects it out of tokens' imported instance and bag's
		// instance type points AT that projection. Declaring a second `(sub resource)` of
		// the same name inside bag -- which is what a structural walk through the `use`
		// clause produces -- mints an unrelated type instead: the host's real `bag`
		// instance
		// has no such export to satisfy, and a handle minted by one interface would index
		// the other's table.
		List<Section> sections = sections(tokensAndBagComponent(true));
		// The provider is imported FIRST: the projection can only name an instance that
		// already exists.
		assertThat(importSectionIndex(sections, TOKENS_ID)).isLessThan(importSectionIndex(sections, BAG_ID));
		int tokensType = importedInstanceTypeIndex(sections, TOKENS_ID);
		int bagType = importedInstanceTypeIndex(sections, BAG_ID);
		// The three component types the pair costs: tokens' instance type, the `token`
		// projected out of its instance, then bag's instance type.
		assertThat(bagType).isEqualTo(tokensType + 2);
		// The projection: one alias of the type export "token" out of tokens' instance,
		// written right before bag's instance type. The instance index is the only
		// operand
		// left free here -- it counts the blob variant's own fixed WASI imports.
		Section projection = sections.get(instanceTypeSectionIndex(sections, BAG_ID) - 1);
		assertThat(projection.id()).isEqualTo(ComponentWriter.SEC_ALIAS);
		int tokensInstance = projection.payload()[3];
		assertThat(projection.payload())
			.isEqualTo(ComponentWriter.vec(List.of(ComponentWriter.aliasInstanceType(tokensInstance, "token"))));
		byte[] tokensInstanceType = sections.get(instanceTypeSectionIndex(sections, TOKENS_ID)).payload();
		byte[] bagInstanceType = sections.get(instanceTypeSectionIndex(sections, BAG_ID)).payload();
		// tokens DEFINES the resource; bag ALIASES the projected type in (and re-exports
		// it
		// under the name its `use` clause gives it) instead of declaring a second one.
		assertThat(tokensInstanceType).containsSequence(ComponentWriter.instanceDeclExportResource("token"));
		assertThat(bagInstanceType).containsSequence(ComponentWriter.instanceDeclAliasOuterType(1, tokensType + 1));
		assertThat(containsBytes(bagInstanceType, ComponentWriter.instanceDeclExportResource("token"))).isFalse();
	}

	@Test
	@EnabledIf("am.ik.rontolisp.codegen.wasm.WitOracleE2eTest#wasmToolsIsAvailable")
	void theCrossInterfaceComponentValidates(@TempDir Path tempDir) throws Exception {
		// Resource identity across two instance imports is the component model's rule,
		// not
		// ours, so the byte-level pins above are only worth what a real validator says of
		// them. Runs where a wasm-tools binary is on PATH (like WitOracleE2eTest).
		Path file = tempDir.resolve("tokens-bag.wasm");
		Files.write(file, tokensAndBagComponent(true));
		Process process = new ProcessBuilder("wasm-tools", "validate", "--features", "all", file.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as(output).isZero();
	}

	@Test
	void theProviderIsImportedFirstWhicheverOrderTheDirectivesAreWrittenIn() {
		// Source order is the user's business; the wiring's order is not negotiable (a
		// dependent's instance type aliases a type out of an instance that must already
		// exist). WasmComponentImportCompiler.inDependencyOrder sorts the imports ONCE,
		// where they are collected, so the component types, the synthesized core
		// instances,
		// the core module's import fields and its instantiation arguments cannot disagree
		// about it -- and the two spellings emit the very same component.
		assertThat(tokensAndBagComponent(false)).isEqualTo(tokensAndBagComponent(true));
	}

	@Test
	void anInterfaceMayBeImportedForItsTypesAlone() {
		// wasi:io/error exists in a fetch component purely to own the `error` resource
		// that
		// wasi:io/streams' `stream-error` carries: nothing calls its one function.
		// Rejecting
		// an import whose functions the program never calls would make that component
		// unbuildable, so the component path defers the judgement to appendUserImports --
		// the only place that sees every import and can tell a type provider from a
		// mistake.
		List<LispVal> forms = WitImportDirective.lower(directive(TOKENS_ID, "tk"), TOKENS_WIT, "kv.wit",
				WitExportDirective.Backend.WASM_COMPONENT, java.util.Set.of());
		assertThat(forms.get(1).print()).startsWith("(RONTOLISP::%COMPONENT-IMPORT \"" + TOKENS_ID + "\"")
			.doesNotContain("token-value");
		// On every other backend an interface is a set of callable functions and nothing
		// else, so an unused one stays a mistake worth naming.
		assertThatThrownBy(() -> WitImportDirective.lower(directive(TOKENS_ID, "tk"), TOKENS_WIT, "kv.wit",
				WitExportDirective.Backend.WASM_GC, java.util.Set.of()))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("the program calls none of its functions");
		// And the component really imports it, with a resource-only instance type: an
		// instance can only be projected from for a name it EXPORTS, so the resource has
		// to
		// be declared even though no signature of this interface mentions it.
		byte[] component = compileComponent(
				"(defpackage bg (:use cl) (:export \"TAKE\"))\n" + importForm(TOKENS_ID, TOKENS_WIT)
						+ importForm(BAG_ID, TOKENS_WIT, "(\"take\" \"BG:TAKE\")") + "(print (bg:take))\n");
		List<Section> sections = sections(component);
		assertThat(sections.get(instanceTypeSectionIndex(sections, TOKENS_ID)).payload()).isEqualTo(ComponentWriter.vec(
				List.of(ComponentWriter.instanceTypeOf(List.of(ComponentWriter.instanceDeclExportResource("token"))))));
	}

	@Test
	void rejectsAnInterfaceImportNothingUses() {
		// The type-only exemption above is not a blanket one: an interface the program
		// neither calls nor uses a type of is dead weight the component would still have
		// to
		// be given at instantiation.
		assertThatThrownBy(() -> compileComponent(importForm("local:webgl/gl@0.1.0", GL_WIT) + "(print 1)\n"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("local:webgl/gl@0.1.0")
			.hasMessageContaining(
					"the program calls none of its functions, and no other imported interface uses its types");
	}

	@Test
	void rejectsAUsedResourceWhoseOwningInterfaceIsNotImported() {
		// Nothing downstream would say so in words: the encoder would have no component
		// type
		// index to alias `token` in from, and a structural re-declaration is exactly the
		// wrong answer (see aUsedResourceIsTheDefiningInterfacesOwnType). So the error
		// names
		// the interface to add.
		assertThatThrownBy(() -> compileComponent("(defpackage bg (:use cl) (:export \"TAKE\"))\n"
				+ importForm(BAG_ID, TOKENS_WIT, "(\"take\" \"BG:TAKE\")") + "(print (bg:take))\n"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("cannot bind the resource 'token', which it uses from '" + TOKENS_ID + "'")
			.hasMessageContaining("(rontolisp:wit-import ... :interface \"" + TOKENS_ID + "\")");
	}

	@Test
	void dropsAResourceThroughCanonResourceDropAndAnOrdinaryCoreImport() {
		// A drop is not a WIT function, so there is no instance function to alias and
		// nothing to `canon lower`: the outer side is a SECOND emission kind -- project
		// the
		// resource type out of the instance that owns it, then `canon resource.drop` it,
		// which produces a CORE function with no component function behind it. The core
		// side, by contrast, is an ordinary host import, so the placeholder-ordinal /
		// WasmImportInjector machinery is reused unchanged. The two sides meet BY NAME
		// through the synthesized core instance, so their orders are independent.
		List<Section> sections = sections(tokensDropComponent(OptimizeLevel.NONE));
		int imported = importSectionIndex(sections, TOKENS_ID);
		int tokensType = importedInstanceTypeIndex(sections, TOKENS_ID);
		// Right after the one import, in this order: the bound functions' aliases, their
		// canon lowers, then the drop's alias and its canon, then the core instance.
		Section alias = sections.get(imported + 3);
		Section canon = sections.get(imported + 4);
		Section coreInstance = sections.get(imported + 5);
		assertThat(alias.id()).isEqualTo(ComponentWriter.SEC_ALIAS);
		// The instance index is the only operand left free here -- it counts the blob
		// variant's own fixed WASI imports.
		int instance = alias.payload()[3];
		assertThat(alias.payload())
			.isEqualTo(ComponentWriter.vec(List.of(ComponentWriter.aliasInstanceType(instance, "token"))));
		// `canon resource.drop` names a TYPE, and it is the one that projection produced:
		// the index right after the instance type the import points at.
		assertThat(canon.id()).isEqualTo(ComponentWriter.SEC_CANON);
		assertThat(canon.payload())
			.isEqualTo(ComponentWriter.vec(List.of(ComponentWriter.canonResourceDrop(tokensType + 1))));
		assertThat(coreInstance.id()).isEqualTo(ComponentWriter.SEC_CORE_INSTANCE);
		assertThat(containsAscii(coreInstance.payload(), "[resource-drop]token")).isTrue();
		// The core module imports it like any other host function: module = the canonical
		// interface id, field = "[resource-drop]token", type (func (param i32)) -- the
		// i31
		// handle, unboxed.
		assertThat(containsBytes(coreModule(sections), coreFuncImport(TOKENS_ID, "[resource-drop]token"))).isTrue();
		assertThat(WasmComponentImportCompiler.dropParamTypes()).containsExactly(Type.I32);
	}

	@Test
	void aDropCostsACoreFunctionAndNoComponentFunction() {
		// THE trap. `canon resource.drop` produces a core function directly, so a drop
		// adds
		// to the CORE function index space and not to the component one -- and the single
		// number the user imports used to cost becomes two. canonLift's operand and
		// appendFuncExports' core cursor must count the drops;
		// componentInstanceFromFunc's
		// must not. Get it backwards and you get a component that VALIDATES while lifting
		// the wrong core function.
		WasmComponentImportCompiler.Import tokens = parseImport(TOKENS_ID, TOKENS_WIT,
				"(\"token-value\" \"TK:TOKEN-VALUE\")", "(:drop \"token\" \"TK:TOKEN-DROP\")");
		assertThat(tokens.decls()).hasSize(1);
		assertThat(tokens.drops()).hasSize(1);
		WasmComponentBuilder.Appended appended = WasmComponentBuilder.appendUserImports(new ComponentWriter(),
				List.of(tokens), 0, 0, 0, 0, new WasmComponentBuilder.AnswerRealloc());
		assertThat(appended.componentFuncs()).isEqualTo(1);
		assertThat(appended.coreFuncs()).isEqualTo(2);
		// The TYPE space grows too: the instance type, plus the `token` the drop's canon
		// names.
		assertThat(appended.types()).isEqualTo(2);
	}

	@Test
	@EnabledIf("am.ik.rontolisp.codegen.wasm.WitOracleE2eTest#wasmToolsIsAvailable")
	void theComponentImportingADropValidates(@TempDir Path tempDir) throws Exception {
		// The counter split above is only worth what a real validator says of it: a
		// mis-split lift yields a component that fails to validate -- or, worse, one that
		// validates while lifting the wrong function. This is also what cross-checks the
		// core import's (func (param i32)) against the type `canon resource.drop` gives
		// its
		// core function. Runs where a wasm-tools binary is on PATH (like
		// WitOracleE2eTest).
		Path file = tempDir.resolve("token-drop.wasm");
		Files.write(file, tokensDropComponent(OptimizeLevel.DEFAULT));
		Process process = new ProcessBuilder("wasm-tools", "validate", "--features", "all", file.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as(output).isZero();
	}

	@Test
	void aProgramThatNamesNoDropCompilesToTheBytesItAlwaysDid() {
		// The whole byte-identity property rests on ONE rule: a drop binds only when the
		// program names it. So the same source, compiled without the `-drop` call, must
		// reach the backend with no drop member at all -- and come out as the very bytes
		// a
		// component built before drops existed did, which is what the hand-written import
		// form (the shape the directive emitted then) stands in for here.
		byte[] preDrops = compileNamedComponent("(defpackage tk (:use cl) (:export \"TOKEN-VALUE\"))\n"
				+ importForm(TOKENS_ID, TOKENS_WIT, "(\"token-value\" \"TK:TOKEN-VALUE\")")
				+ "(print (tk:token-value 1))\n");
		assertThat(tokensComponentNaming(false)).isEqualTo(preDrops);
		assertThat(containsAscii(preDrops, "resource-drop")).isFalse();
		// And naming it really does move the bytes -- otherwise the pin above would hold
		// for a feature that does nothing.
		assertThat(tokensComponentNaming(true)).isNotEqualTo(preDrops);
	}

	// A miniature of the wasi:http@0.3 async surface: a byte-stream body, a trailers
	// future whose payload chain reaches the interface's OWN `fields` resource (through
	// option + result + an alias), and a payload-less-ok transmission future. The async
	// type ALIASES are what anchor the built-in names.
	private static final String ASYNC_HTTP_ID = "local:h/types@0.3.0";

	private static final String ASYNC_HTTP_WIT = """
			package local:h@0.3.0;

			interface types {
			    resource fields {
			        get: func(name: string) -> string;
			    }
			    type trailers = fields;
			    enum error-code { failed, internal-error }
			    type body-stream = stream<u8>;
			    type trailers-future = future<result<option<trailers>, error-code>>;
			    type transmit-future = future<result<_, error-code>>;
			    consume: func(f: fields) -> tuple<stream<u8>, future<result<option<trailers>, error-code>>>;
			}
			""";

	private static byte[] asyncHttpComponent(OptimizeLevel level) {
		return compileForms(LispReader.readAllFromString(ASYNC_HTTP_PROGRAM), level);
	}

	private static final String ASYNC_HTTP_PROGRAM = "(defpackage h (:use cl) (:export fields-get consume body-stream-new body-stream-read"
			+ " body-stream-write body-stream-drop-readable body-stream-drop-writable body-stream-cancel-read"
			+ " trailers-future-read trailers-future-write transmit-future-new transmit-future-read))\n"
			+ importForm(ASYNC_HTTP_ID, ASYNC_HTTP_WIT, "(\"fields-get\" \"H:FIELDS-GET\")",
					"(\"consume\" \"H:CONSUME\")", "(:async \"body-stream\" \"new\" \"H:BODY-STREAM-NEW\")",
					"(:async \"body-stream\" \"read\" \"H:BODY-STREAM-READ\")",
					"(:async \"body-stream\" \"write\" \"H:BODY-STREAM-WRITE\")",
					"(:async \"body-stream\" \"drop-readable\" \"H:BODY-STREAM-DROP-READABLE\")",
					"(:async \"body-stream\" \"drop-writable\" \"H:BODY-STREAM-DROP-WRITABLE\")",
					"(:async \"body-stream\" \"cancel-read\" \"H:BODY-STREAM-CANCEL-READ\")",
					"(:async \"trailers-future\" \"read\" \"H:TRAILERS-FUTURE-READ\")",
					"(:async \"trailers-future\" \"write\" \"H:TRAILERS-FUTURE-WRITE\")",
					"(:async \"transmit-future\" \"new\" \"H:TRANSMIT-FUTURE-NEW\")",
					"(:async \"transmit-future\" \"read\" \"H:TRANSMIT-FUTURE-READ\")")
			+ "(let ((ends (h:body-stream-new)))\n" + "  (h:body-stream-write (cdr ends) \"HI\")\n"
			+ "  (h:body-stream-drop-writable (cdr ends))\n" + "  (print (h:body-stream-read (car ends)))\n"
			+ "  (print (h:body-stream-cancel-read (car ends)))\n" + "  (h:body-stream-drop-readable (car ends)))\n"
			+ "(let ((pair (h:consume 1)))\n" + "  (h:trailers-future-write 2 (cons :ok nil))\n"
			+ "  (print (h:trailers-future-read (car (cdr pair)))))\n"
			+ "(print (h:transmit-future-read (car (h:transmit-future-new))))\n";

	@Test
	void asyncBuiltInsCompileAsCoreImportsTypedByDerivedComponentTypes() {
		// The full async surface -- new / read / write / drop-readable / drop-writable
		// over a stream<u8> and two future types -- compiles through the general
		// wit-import path. Each built-in is a CORE import (module = the interface id,
		// field = "[async-<op>]<alias>") satisfied by the interface's synthesized core
		// instance, and its canon is typed by a component-level type DERIVED from the
		// WIT (the stream<u8> declaration is byte-identical to the hand-assembled base
		// adapter's own).
		byte[] component = asyncHttpComponent(OptimizeLevel.NONE);
		byte[] core = coreModule(sections(component));
		for (String field : new String[] { "[async-new]body-stream", "[async-read]body-stream",
				"[async-write]body-stream", "[async-drop-readable]body-stream", "[async-drop-writable]body-stream",
				"[async-read]trailers-future", "[async-write]trailers-future", "[async-new]transmit-future",
				"[async-read]transmit-future" }) {
			assertThat(containsBytes(core, coreFuncImport(ASYNC_HTTP_ID, field))).as(field).isTrue();
			assertThat(containsAscii(component, field)).as(field).isTrue();
		}
		// A stream's cancel-read binds too, but outside asyncMode a read parks until it
		// completes and never stays in flight, so the wrapper answers nil without the
		// built-in: the core module imports what it does without the call (the asyncMode
		// withdrawal runs in
		// WasmLispCompilerIntegrationTest#componentTcpReadDeadlineListenProbeAndWithdrawnReads).
		String uncancelled = ASYNC_HTTP_PROGRAM.replace("(h:body-stream-cancel-read (car ends))", "nil");
		assertThat(uncancelled).isNotEqualTo(ASYNC_HTTP_PROGRAM);
		assertThat(WasmImports.of(coreModule(sections(asyncHttpComponent(OptimizeLevel.DEFAULT)))))
			.hasSameSizeAs(WasmImports.of(coreModule(sections(compileComponent(uncancelled)))));
		assertThat(containsBytes(component, ComponentWriter.definedStream(ComponentWriter.VT_U8))).isTrue();
		// The trailers future's payload chain re-declares the error-code enum
		// structurally at component level (value types are structural; only the fields
		// RESOURCE is projected out of the instance, being nominal).
		assertThat(containsBytes(component, ComponentWriter.definedEnumOf(List.of("failed", "internal-error"))))
			.isTrue();
	}

	@Test
	void anAsyncPayloadResourceForcesTheInstanceTypeExport() {
		// Bind NOTHING but the trailers-future built-ins: the payload's own<fields>
		// projection can only link against a name the instance type exports, so the
		// async machinery must force the `fields` declaration exactly as a drop does --
		// a bound function reaching it is not required.
		byte[] component = compileNamedComponent("(defpackage h (:use cl) (:export \"TRAILERS-FUTURE-READ\"))\n"
				+ importForm(ASYNC_HTTP_ID, ASYNC_HTTP_WIT,
						"(:async \"trailers-future\" \"read\" \"H:TRAILERS-FUTURE-READ\")")
				+ "(print (h:trailers-future-read 1))\n");
		List<Section> sections = sections(component);
		byte[] instanceType = sections.get(instanceTypeSectionIndex(sections, ASYNC_HTTP_ID)).payload();
		assertThat(instanceType).containsSequence(ComponentWriter.instanceDeclExportResource("fields"));
		assertThat(containsAscii(component, "[async-read]trailers-future")).isTrue();
	}

	@Test
	@EnabledIf("am.ik.rontolisp.codegen.wasm.WitOracleE2eTest#wasmToolsIsAvailable")
	void theComponentWithAsyncBuiltInsValidates(@TempDir Path tempDir) throws Exception {
		// The index arithmetic (async canons are core funcs with no component function,
		// async types are a data-dependent slice of the type space) is only worth what a
		// real validator says of it. This is the golden gate: the derived
		// stream/future types, the projected resource, the canon encodings and every
		// shifted downstream index must all hold together for the component to validate.
		Path file = tempDir.resolve("async-http.wasm");
		Files.write(file, asyncHttpComponent(OptimizeLevel.DEFAULT));
		Process process = new ProcessBuilder("wasm-tools", "validate", "--features", "all", file.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as(output).isZero();
	}

	@Test
	void aResourceThatIsOnlyDroppedIsStillDeclaredInTheInstanceType() {
		// The type encoder declares a resource LAZILY -- only when a bound function's
		// signature reaches one -- and a program may bind nothing of an interface but a
		// drop. The drop has to force the declaration: `canon resource.drop` projects the
		// resource out of this instance, and an instance can only be projected from for a
		// name it EXPORTS. It also makes such an import legal at all, since an interface
		// whose functions the program never calls is otherwise dead weight.
		byte[] component = compileNamedComponent("(defpackage tk (:use cl) (:export \"TOKEN-DROP\"))\n"
				+ importForm(TOKENS_ID, TOKENS_WIT, "(:drop \"token\" \"TK:TOKEN-DROP\")") + "(tk:token-drop 1)\n");
		List<Section> sections = sections(component);
		assertThat(sections.get(instanceTypeSectionIndex(sections, TOKENS_ID)).payload()).isEqualTo(ComponentWriter.vec(
				List.of(ComponentWriter.instanceTypeOf(List.of(ComponentWriter.instanceDeclExportResource("token"))))));
		assertThat(containsAscii(component, "[resource-drop]token")).isTrue();
	}

}
