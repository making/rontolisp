package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import org.jspecify.annotations.Nullable;

/**
 * A parsed {@code (rontolisp:wasm-import 'name :from "module" :as "field" :params '(...)
 * :returns ...)} directive, shared by the backends.
 *
 * <p>
 * The directive declares a host function imported into the compiled WASM module and
 * callable from Lisp like a top-level {@code defun}. This class only parses the generic
 * surface (name, import module/field, raw type designator keywords); the WASM backend
 * validates the designators against its supported boundary types, and the JVM backend
 * uses the name and arity to synthesize a stub that signals an error when called.
 *
 * @param name the Lisp-visible function name
 * @param module the WASM import module name ({@code :from}, default {@code "env"})
 * @param field the WASM import field name ({@code :as}, default the Lisp name)
 * @param paramTypes the raw parameter type designator keywords, in order
 * @param paramNames the component-model parameter names, one per parameter
 * ({@code :param-names}, default {@code p0}, {@code p1}, ...): the labels the imported
 * function's type carries when the module is wrapped as a component
 * ({@code --no-gc --component}), and therefore the names a WIT world must agree on.
 * Meaningless on a core module (a core import's parameters have no names) and on the JVM
 * @param returnType the raw return type designator keyword, or {@code null} when omitted
 * / declared void
 * @param async whether the host function may SUSPEND ({@code :async t}): the call then
 * returns a future that {@code rontolisp:await} resolves, and the build states the host
 * obligations the suspension creates. The word deliberately matches the export side's
 * {@code :async} (WIT spells both directions {@code async func}); the directive itself
 * carries the direction
 * @param blocking whether the host function is one that may WAIT ({@code :blocking t}, a
 * WIT {@code async func}) and the call waits with it, answering its value: the type of
 * the imported function when the module is wrapped as a component
 * ({@code --no-gc --component}), which lowers it synchronously. A core module's import is
 * a plain function either way, so the option changes nothing there
 * @param paramHandles the resource handle each parameter is ({@code :param-handles}, one
 * entry per parameter, {@code null} for a parameter that is none): the type the imported
 * function's parameter has when the module is wrapped as a component
 * ({@code --no-gc --component}), whose instance type then declares the resource. Empty
 * when the option is omitted; read by that wrap alone, as {@code paramNames} is
 * @param returnsHandle the resource whose owned handle the function answers
 * ({@code :returns-handle}), or {@code null}; read by the same wrap alone
 */
public record WasmImportDirective(String name, String module, String field, List<String> paramTypes,
		List<String> paramNames, @Nullable String returnType, boolean async, boolean blocking,
		List<@Nullable Handle> paramHandles, @Nullable String returnsHandle) {

	/**
	 * A handle of a resource of the imported instance, as a parameter's type: owned
	 * ({@code (:own "r")}) or borrowed ({@code (:borrow "r")}).
	 *
	 * @param resource the resource's name in the instance
	 * @param borrowed whether the handle is borrowed
	 */
	public record Handle(String resource, boolean borrowed) {

		/**
		 * {@return the form the option spells it by}
		 */
		public String spelling() {
			return "(" + (this.borrowed ? ":BORROW" : ":OWN") + " \"" + this.resource + "\")";
		}

	}

	/** The default import module name when {@code :from} is omitted. */
	public static final String DEFAULT_MODULE = "env";

	/**
	 * The arity of the Lisp-visible function this directive declares. Normally the
	 * declared parameter count; a {@code :returns :bytes} import adds ONE trailing
	 * parameter — the {@code (unsigned-byte 8)} vector the caller passes as the receive
	 * buffer (the caller-passes-the-buffer {@code read(2)} shape; the call answers the
	 * value's full byte length). Every backend derives the stub / wrapper arity from
	 * this, so the same source loads with one arity everywhere.
	 * @return the Lisp-side parameter count
	 */
	public int lispParamCount() {
		return this.paramTypes.size() + (":BYTES".equals(this.returnType) ? 1 : 0);
	}

	/**
	 * Returns whether the given form is a {@code (rontolisp:wasm-import ...)} directive.
	 * @param form the top-level form
	 * @return {@code true} if it is a rontolisp:wasm-import directive
	 */
	public static boolean isImportForm(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol sym) {
			var qn = sym.qualifiedName();
			return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && LispNames.WASM_IMPORT.equals(qn.member());
		}
		return false;
	}

	/**
	 * Parses a directive form (in the canonical post-resolution shape
	 * {@code (rontolisp:wasm-import (quote name) :from "module" :as "field" :params
	 * (quote (...)) :returns :type)}).
	 * @param form the directive form
	 * @return the parsed directive
	 * @throws UnsupportedOperationException if the directive is malformed
	 */
	public static WasmImportDirective parse(LispCons form) {
		List<LispVal> items = form.toList();
		if (items.size() < 2) {
			throw new UnsupportedOperationException("Malformed rontolisp:wasm-import: " + form.print());
		}
		String name = quotedSymbolName(items.get(1), form);
		String module = DEFAULT_MODULE;
		@Nullable String field = null;
		@Nullable List<String> params = null;
		@Nullable List<String> paramNames = null;
		@Nullable String returns = null;
		boolean async = false;
		boolean blocking = false;
		@Nullable List<@Nullable Handle> handles = null;
		@Nullable String returnsHandle = null;
		int i = 2;
		while (i < items.size()) {
			String keyword = keywordName(items.get(i), form);
			if (i + 1 >= items.size()) {
				throw new UnsupportedOperationException("Missing value for " + keyword + " in " + form.print());
			}
			LispVal value = items.get(i + 1);
			switch (keyword) {
				case ":FROM" -> module = stringValue(value, keyword, form);
				case ":AS" -> field = stringValue(value, keyword, form);
				case ":PARAMS" -> params = quotedKeywordList(value, form);
				case ":PARAM-NAMES" -> paramNames = quotedNameList(value, form);
				case ":RETURNS" -> returns = returnKeyword(value, form);
				case ":ASYNC" -> async = booleanValue(value, keyword, form);
				case ":BLOCKING" -> blocking = booleanValue(value, keyword, form);
				case ":PARAM-HANDLES" -> handles = quotedHandleList(value, form);
				case ":RETURNS-HANDLE" -> returnsHandle = stringValue(value, keyword, form);
				default -> throw new UnsupportedOperationException(
						"Unknown rontolisp:wasm-import option " + keyword + " in " + form.print());
			}
			i += 2;
		}
		List<String> types = params == null ? List.of() : params;
		if (paramNames != null && paramNames.size() != types.size()) {
			throw new UnsupportedOperationException("rontolisp:wasm-import :param-names has " + paramNames.size()
					+ " name(s) but :params declares " + types.size() + " parameter(s) in " + form.print());
		}
		if (handles != null && handles.size() != types.size()) {
			throw new UnsupportedOperationException("rontolisp:wasm-import :param-handles has " + handles.size()
					+ " entr(ies) but :params declares " + types.size() + " parameter(s) in " + form.print());
		}
		if (async && blocking) {
			throw new UnsupportedOperationException("rontolisp:wasm-import :async t answers a future and :blocking t"
					+ " the value itself, so a function is declared one or the other in " + form.print());
		}
		return new WasmImportDirective(name, module, field == null ? unqualifiedMember(name) : field, types,
				paramNames == null ? defaultParamNames(types.size()) : paramNames, returns, async, blocking,
				handles == null ? List.of() : java.util.Collections.unmodifiableList(handles), returnsHandle);
	}

	// A :param-handles value: a quoted list of one entry per parameter, nil or
	// (:own "r") / (:borrow "r").
	private static List<@Nullable Handle> quotedHandleList(LispVal value, LispCons form) {
		if (value instanceof LispNil) {
			return new ArrayList<>();
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest
				&& (rest.car() instanceof LispCons || rest.car() instanceof LispNil)) {
			List<@Nullable Handle> result = new ArrayList<>();
			if (rest.car() instanceof LispCons list) {
				for (LispVal element : list.toList()) {
					result.add(switch (element) {
						case LispNil ignored -> null;
						case LispCons entry when entry.car() instanceof LispSymbol kind
								&& (":OWN".equals(kind.name()) || ":BORROW".equals(kind.name()))
								&& entry.cdr() instanceof LispCons tail && tail.car() instanceof LispString resource
								&& tail.cdr() instanceof LispNil ->
							new Handle(resource.value(), ":BORROW".equals(kind.name()));
						default -> throw new UnsupportedOperationException("rontolisp:wasm-import :param-handles "
								+ "expects nil, (:own \"resource\") or (:borrow \"resource\") per parameter in "
								+ form.print() + ", got: " + element.print());
					});
				}
			}
			return result;
		}
		throw new UnsupportedOperationException(
				"rontolisp:wasm-import :param-handles expects a quoted list in " + form.print());
	}

	// p0, p1, ... -- the same default labels the export side gives a component function
	// type, so a program that names neither side gets one convention.
	private static List<String> defaultParamNames(int count) {
		List<String> names = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			names.add("p" + i);
		}
		return List.copyOf(names);
	}

	// A :param-names value is a quoted list of names (symbols or strings). A symbol is
	// taken as its bare member name lowercased, like the default field; whether each name
	// is a valid component-model label is the component wrap's question, since a core
	// module never reads them.
	private static List<String> quotedNameList(LispVal value, LispCons form) {
		if (value instanceof LispNil) {
			return List.of();
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest) {
			List<String> result = new ArrayList<>();
			if (rest.car() instanceof LispCons list) {
				for (LispVal element : list.toList()) {
					result.add(switch (element) {
						case LispString str -> str.value();
						case LispSymbol sym when !sym.isKeyword() -> unqualifiedMember(sym.name());
						default -> throw new UnsupportedOperationException(
								"rontolisp:wasm-import :param-names expects symbols or strings in " + form.print()
										+ ", got: " + element.print());
					});
				}
			}
			else if (!(rest.car() instanceof LispNil)) {
				throw new UnsupportedOperationException(
						"rontolisp:wasm-import :param-names expects a list in " + form.print());
			}
			return List.copyOf(result);
		}
		throw new UnsupportedOperationException(
				"rontolisp:wasm-import :param-names expects a quoted list in " + form.print());
	}

	// The host-facing default field is the symbol's bare member name, lowercased: the
	// reader upcases Lisp symbols while host import fields are conventionally
	// lowercase, so the derivation maps DRAW back to "draw" (a package qualifier --
	// pkg:name from a directive inside a user package -- is Lisp-side spelling only).
	private static String unqualifiedMember(String name) {
		var qn = PackageRegistry.splitQualified(name);
		return (qn == null ? name : qn.member()).toLowerCase(java.util.Locale.ROOT);
	}

	private static String quotedSymbolName(LispVal value, LispCons form) {
		// (quote name) -> name
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		if (value instanceof LispSymbol sym && !sym.isKeyword()) {
			return sym.name();
		}
		throw new UnsupportedOperationException(
				"rontolisp:wasm-import expects a quoted function name in " + form.print() + ", got: " + value.print());
	}

	private static String keywordName(LispVal value, LispCons form) {
		if (value instanceof LispSymbol sym && sym.isKeyword()) {
			return sym.name();
		}
		throw new UnsupportedOperationException(
				"Expected a keyword option in " + form.print() + ", got: " + value.print());
	}

	// A :from / :as value is a string literal (or, leniently, a quoted symbol).
	private static String stringValue(LispVal value, String keyword, LispCons form) {
		if (value instanceof LispString str) {
			return str.value();
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		throw new UnsupportedOperationException("rontolisp:wasm-import " + keyword + " expects a string in "
				+ form.print() + ", got: " + value.print());
	}

	// A boolean option's value is the literal t or nil -- the option is a compile-time
	// fact about the host boundary, so a computed value has nothing it could mean here.
	private static boolean booleanValue(LispVal value, String keyword, LispCons form) {
		return booleanValue(value, "rontolisp:wasm-import", keyword, form);
	}

	/**
	 * A boolean directive option's value: the literal {@code t} or {@code nil}.
	 * @param value the option's value as written
	 * @param directive the directive's name, for the message
	 * @param keyword the option, for the message
	 * @param form the directive form, for the message
	 * @return the flag
	 * @throws UnsupportedOperationException when the value is neither
	 */
	static boolean booleanValue(LispVal value, String directive, String keyword, LispCons form) {
		if (value instanceof LispNil) {
			return false;
		}
		if (value instanceof am.ik.rontolisp.LispTrue) {
			return true;
		}
		if (value instanceof LispSymbol sym) {
			if ("T".equals(sym.name())) {
				return true;
			}
			if ("NIL".equals(sym.name())) {
				return false;
			}
		}
		throw new UnsupportedOperationException(
				directive + " " + keyword + " expects t or nil in " + form.print() + ", got: " + value.print());
	}

	// (quote (:t1 :t2 ...)) -> [":t1", ":t2", ...]; bare nil -> no parameters.
	private static List<String> quotedKeywordList(LispVal value, LispCons form) {
		if (value instanceof LispNil) {
			return List.of();
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest) {
			List<String> result = new ArrayList<>();
			if (rest.car() instanceof LispCons list) {
				for (LispVal element : list.toList()) {
					if (element instanceof LispSymbol sym && sym.isKeyword()) {
						result.add(sym.name());
					}
					else {
						throw new UnsupportedOperationException("rontolisp:wasm-import :params expects keyword "
								+ "type designators in " + form.print() + ", got: " + element.print());
					}
				}
			}
			else if (!(rest.car() instanceof LispNil)) {
				throw new UnsupportedOperationException(
						"rontolisp:wasm-import :params expects a list in " + form.print());
			}
			return result;
		}
		throw new UnsupportedOperationException(
				"rontolisp:wasm-import :params expects a quoted list in " + form.print());
	}

	// nil, '() and :void all declare a void result (returned as nil to Lisp).
	private static @Nullable String returnKeyword(LispVal value, LispCons form) {
		if (value instanceof LispNil) {
			return null;
		}
		if (value instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispNil) {
			return null;
		}
		if (value instanceof LispSymbol sym && sym.isKeyword()) {
			String name = sym.name();
			return ":VOID".equals(name) ? null : name;
		}
		throw new UnsupportedOperationException("rontolisp:wasm-import :returns expects a keyword type designator in "
				+ form.print() + ", got: " + value.print());
	}

	/**
	 * The drop of a resource of an imported interface on the scalar backend's component:
	 * {@code (rontolisp:wasm-import 'name :from "iface" :as "[resource-drop]r" :params
	 * '(:U32) :param-names '("self") :returns :void)}. One builder for the binding's
	 * {@code <resource>-drop} and the drop a {@code rontolisp:wit-export} releases a
	 * borrowed handle by, so the two are the same import.
	 * @param name the Lisp name
	 * @param module the interface's canonical id
	 * @param resource the resource's name
	 * @return the form
	 */
	public static LispVal resourceDropForm(String name, String module, String resource) {
		List<LispVal> out = List.of(
				new LispSymbol(PackageRegistry.qualify(LispNames.RONTOLISP_PKG, LispNames.WASM_IMPORT)),
				quoted(new LispSymbol(name)), new LispSymbol(":FROM"), new LispString(module), new LispSymbol(":AS"),
				new LispString("[resource-drop]" + resource), new LispSymbol(":PARAMS"),
				quoted(listOf(List.of(new LispSymbol(":U32")))), new LispSymbol(":PARAM-NAMES"),
				quoted(listOf(List.of(new LispString("self")))), new LispSymbol(":RETURNS"), new LispSymbol(":VOID"));
		return listOf(out);
	}

	private static LispVal quoted(LispVal value) {
		return new LispCons(ReaderSymbols.QUOTE, new LispCons(value, LispNil.INSTANCE));
	}

	private static LispVal listOf(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

}
