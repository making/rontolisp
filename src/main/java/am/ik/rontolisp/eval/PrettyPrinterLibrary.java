package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The pretty printer's layout ({@code pretty-printer.lisp}): a logical block's
 * conditional newlines, indentations and tabs, decided from the margins when the
 * outermost block ends ({@code .kb/pretty-printer.md}). One Lisp implementation runs on
 * every backend.
 *
 * <p>
 * The compile path splices the whole file in front of a program that can reach it: one
 * naming a definition of it (the prelude's {@code pprint-newline} family does), spelling
 * {@code pprint-logical-block}, whose expansion the compilers build later, or holding a
 * string literal that spells a pretty-printing {@code format} directive, which the
 * renderer's real pretty arms lay out ({@link FormatRenderer#spellsPrettyDirective}). Any
 * other program is returned unchanged. The interpreter evaluates the same forms on the
 * first resolution of one of its names.
 */
public final class PrettyPrinterLibrary {

	@Nullable private static volatile List<LispVal> forms;

	@Nullable private static volatile Set<String> names;

	private PrettyPrinterLibrary() {
	}

	/**
	 * Returns the parsed definitions. Parsed once and cached.
	 * @return the library forms
	 */
	public static List<LispVal> forms() {
		List<LispVal> cached = forms;
		if (cached == null) {
			synchronized (PrettyPrinterLibrary.class) {
				cached = forms;
				if (cached == null) {
					cached = List.copyOf(LispReader.readAllFromString(readSource(), Features.INTERPRETER));
					forms = cached;
				}
			}
		}
		return cached;
	}

	/**
	 * Whether the library defines the function: the interpreter's test before loading it
	 * for an unresolved name.
	 * @param name the function name being resolved
	 * @return true when {@link #forms()} defines it
	 */
	public static boolean definesFunction(String name) {
		Set<String> cached = names;
		if (cached == null) {
			synchronized (PrettyPrinterLibrary.class) {
				cached = names;
				if (cached == null) {
					Set<String> collected = new HashSet<>();
					for (LispVal form : forms()) {
						if (form instanceof LispCons defun && defun.cdr() instanceof LispCons rest
								&& rest.car() instanceof LispSymbol defined) {
							collected.add(defined.name());
						}
					}
					cached = Set.copyOf(collected);
					names = cached;
				}
			}
		}
		return cached.contains(name);
	}

	private static String readSource() {
		try (InputStream in = PrettyPrinterLibrary.class.getResourceAsStream("pretty-printer.lisp")) {
			if (in == null) {
				throw new IllegalStateException("pretty-printer.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * Splices the library in front of a program that can reach it; returns the program
	 * unchanged otherwise.
	 * @param program the top-level forms, after the prelude splice
	 * @return the program, with the library spliced when it needs it
	 */
	public static List<LispVal> process(List<LispVal> program) {
		if (!reaches(program)) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(forms());
		out.addAll(program);
		return out;
	}

	/**
	 * Whether the program can reach the library: it names one of its definitions or
	 * {@code pprint-logical-block}, or a string literal spells a pretty-printing format
	 * directive. Quoted data counts too: a false positive costs the program definitions
	 * it never calls, a miss a call to an undefined function.
	 * @param program the top-level forms
	 * @return whether the library must be spliced
	 */
	public static boolean reaches(List<LispVal> program) {
		for (LispVal form : program) {
			if (names(form)) {
				return true;
			}
		}
		return FormatRenderer.spellsPrettyDirective(program);
	}

	private static boolean names(LispVal form) {
		while (form instanceof LispCons cons) {
			if (names(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		if (form instanceof LispSymbol symbol) {
			String member = member(symbol.name());
			return member.startsWith(LispNames.PP_PREFIX) && definesFunction(member)
					|| LispNames.PPRINT_LOGICAL_BLOCK.equals(member);
		}
		return false;
	}

	private static String member(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified == null ? name : qualified.member();
	}

}
