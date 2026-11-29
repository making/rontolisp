package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.compiler.WitImportDirective;
import am.ik.rontolisp.compiler.WitSource;

import org.jspecify.annotations.Nullable;

/**
 * Expands a top-level
 * {@code (rontolisp:wit-import "kv.wit" :interface "..." :package kv)} directive on the
 * compile path: the WIT interface is read and the directive is replaced by the forms that
 * bind it -- {@code rontolisp:wasm-import} directives on Preview 1 WASM, and ordinary
 * {@code defun}s dispatching through the interface's provider on the interpreter and the
 * JVM. The sibling of {@link WitExportInliner}, on the import side.
 *
 * <p>
 * Unlike the export inliner it runs <strong>early</strong> -- straight after {@code load}
 * inlining and <em>before</em> {@link UserMacroExpander}. It has to: the names it binds
 * live in a package the WIT names ({@code :package kv}), so the
 * {@code (defpackage kv ...)} it synthesizes must exist before any pass resolves
 * {@code kv:get} in the user's source, and {@code UserMacroExpander} resolves every
 * top-level form through its own {@code PackageResolver}. It also needs nothing that
 * macro expansion produces (a {@code wit-import} is checked against a WIT file, not
 * against the program), which is exactly the opposite of {@link WitExportInliner}, whose
 * contract check must see every {@code defun}.
 *
 * <p>
 * The WIT is read through a {@link SourceLoader} ({@link WitFiles}: a file, or a package
 * directory), the same indirection {@code load} uses, so a front-end with no filesystem
 * works: the browser playground backs it with its map of uploaded files.
 *
 * <p>
 * {@code rontolisp:wit-provide} is meaningful only where a provider is dispatched -- the
 * interpreter and the JVM. On the WASM backends the host supplies the imports, so a
 * top-level provider binding is dropped here rather than failing to compile, and one
 * source runs on every backend.
 */
public final class WitImportInliner {

	private WitImportInliner() {
	}

	/**
	 * Returns whether the program contains a top-level {@code rontolisp:wit-import}
	 * directive.
	 * @param program the top-level forms
	 * @return {@code true} if the program binds a WIT interface
	 */
	public static boolean usesWitImport(List<LispVal> program) {
		return program.stream().anyMatch(WitImportDirective::isDirective);
	}

	/**
	 * Returns a copy of {@code program} with every {@code rontolisp:wit-import} directive
	 * replaced by the forms that bind its interface for the given backend.
	 * @param program the top-level forms (after {@code load} inlining, before user-macro
	 * expansion)
	 * @param baseDir the directory of the source file (relative WIT paths resolve against
	 * it), or {@code null} for the working directory
	 * @param backend the backend being compiled for
	 * @param loader reads the WIT text for a resolved path
	 * ({@link SourceLoader#fileSystem()} on the compile path; the playground's
	 * uploaded-file map in the browser)
	 * @return the rewritten program, or {@code program} itself when it binds no interface
	 */
	public static List<LispVal> inline(List<LispVal> program, @Nullable String baseDir,
			WitExportDirective.Backend backend, SourceLoader loader) {
		return inline(program, baseDir, backend, loader, true);
	}

	/**
	 * Like {@link #inline(List, String, WitExportDirective.Backend, SourceLoader)}, with
	 * control over member pruning on the {@code --component} backend: there
	 * {@code --optimize}'s core tree shaker is skipped by design, so a {@code wit-import}
	 * binds only the interface functions the program references (a textual reachability
	 * judgment, the {@code LibraryDefunPruner} convention) unless pruning is disabled
	 * ({@code --no-prune} / {@code --dynamic}). The other backends always bind every
	 * function (Preview 1 byte-identity; the tree shaker handles it).
	 * @param program the top-level forms
	 * @param baseDir the directory of the source file, or {@code null}
	 * @param backend the backend being compiled for
	 * @param loader reads the WIT text for a resolved path
	 * @param pruneMembers whether a component build binds only the referenced members
	 * @return the rewritten program, or {@code program} itself when it binds no interface
	 */
	public static List<LispVal> inline(List<LispVal> program, @Nullable String baseDir,
			WitExportDirective.Backend backend, SourceLoader loader, boolean pruneMembers) {
		return inline(program, baseDir, backend, loader, pruneMembers, false);
	}

	/**
	 * Like
	 * {@link #inline(List, String, WitExportDirective.Backend, SourceLoader, boolean)},
	 * for a target that may import an interface through the canonical ABI on a core
	 * module: a {@code --no-wasi} wasm-GC module, whose host is the JavaScript glue
	 * ({@link WitImportDirective.CanonicalCore}). There an interface the flat set does
	 * not carry binds only the members the program names, as on a component, unless
	 * pruning is disabled.
	 * @param program the top-level forms
	 * @param baseDir the directory of the source file, or {@code null}
	 * @param backend the backend being compiled for
	 * @param loader reads the WIT text for a resolved path
	 * @param pruneMembers whether a component build binds only the referenced members
	 * @param canonicalCore whether the target is such a core module
	 * @return the rewritten program, or {@code program} itself when it binds no interface
	 */
	public static List<LispVal> inline(List<LispVal> program, @Nullable String baseDir,
			WitExportDirective.Backend backend, SourceLoader loader, boolean pruneMembers, boolean canonicalCore) {
		boolean wasm = backend == WitExportDirective.Backend.WASM_GC
				|| backend == WitExportDirective.Backend.WASM_COMPONENT || backend.isNoGc();
		if (!usesWitImport(program) && !(wasm && bindsProvider(program))) {
			return program;
		}
		Set<String> referenced = referencedNames(program);
		Set<String> componentFilter = backend == WitExportDirective.Backend.WASM_COMPONENT && pruneMembers ? referenced
				: null;
		// A resource `drop` is bound only when the program NAMES it, on every backend --
		// a
		// drop is not a WIT function, so it is outside the "Preview 1 binds every
		// function"
		// convention, and this is what keeps every pre-drop artifact byte-identical.
		// --no-prune / --dynamic bind them all, like everything else there.
		Set<String> dropFilter = pruneMembers ? referenced : null;
		WitImportDirective.CanonicalCore canonical = canonicalCore
				? new WitImportDirective.CanonicalCore(pruneMembers ? referenced : null) : null;
		List<WitImportDirective.Directive> directives = new ArrayList<>();
		List<WitSource> sources = new ArrayList<>();
		List<Set<String>> memberFilters = new ArrayList<>();
		for (LispVal form : program) {
			if (WitImportDirective.isDirective(form)) {
				WitImportDirective.Directive directive = WitImportDirective.parse((LispCons) form);
				directives.add(directive);
				sources.add(read(loader, SourceLoader.resolve(baseDir, directive.path())));
				// A front end's :names table lists its whole tier, so a core
				// module binds the members the program names, like a component:
				// one its import cannot carry fails the build only where it is
				// called. A Common Lisp directive still binds every function (the
				// hand-written block's bytes).
				memberFilters.add(directive.names() != null && wasm && pruneMembers ? referenced : componentFilter);
			}
		}
		if (canonical != null && backend == WitExportDirective.Backend.WASM_GC) {
			// One lowering per resource: an interface sharing one with an interface the
			// canonical ABI takes is taken too.
			directives = WitImportDirective.canonicalBySharing(directives, sources, memberFilters);
		}
		List<LispVal> result = new ArrayList<>(program.size());
		int at = 0;
		for (LispVal form : program) {
			if (WitImportDirective.isDirective(form)) {
				result.addAll(WitImportDirective.lower(directives.get(at), sources.get(at), backend,
						memberFilters.get(at), dropFilter, canonical));
				at++;
			}
			else if (wasm && isProviderBinding(form)) {
				// The host is the provider on the WASM backends; a binding is inert
				// there,
				// not an error, so a program written against one WIT runs unchanged.
				continue;
			}
			else {
				result.add(form);
			}
		}
		return result;
	}

	// Every symbol name the program mentions anywhere (conservatively: quoted data
	// included), plus the member part of each qualified spelling, so a directive can ask
	// "does the program reference this interface function" by its bare member name.
	private static Set<String> referencedNames(List<LispVal> program) {
		Set<String> names = new HashSet<>();
		for (LispVal form : program) {
			if (!WitImportDirective.isDirective(form)) {
				collectNames(form, names);
			}
		}
		return names;
	}

	private static void collectNames(LispVal form, Set<String> names) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					names.add(sym.name());
					// The reader upcases user spellings while WIT member names are
					// lower-kebab: record the lowercase twin too, so the member filter
					// keeps every referenced binding.
					names.add(sym.name().toLowerCase(java.util.Locale.ROOT));
					PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(sym.name());
					if (qn != null) {
						names.add(qn.member());
						names.add(qn.member().toLowerCase(java.util.Locale.ROOT));
					}
				}
				case LispCons cons -> {
					collectNames(cons.car(), names);
					form = cons.cdr();
					continue;
				}
				default -> {
				}
			}
			return;
		}
	}

	private static WitSource read(SourceLoader loader, String path) {
		try {
			return WitFiles.read(loader, path);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("rontolisp:wit-import: cannot read WIT file " + path, ex);
		}
	}

	private static boolean bindsProvider(List<LispVal> program) {
		return program.stream().anyMatch(WitImportInliner::isProviderBinding);
	}

	private static boolean isProviderBinding(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol sym) {
			PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(sym.name());
			return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && LispNames.WIT_PROVIDE.equals(qn.member());
		}
		return false;
	}

}
