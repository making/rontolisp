package am.ik.rontolisp.codegen.jvm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.jvm.ConstantPool;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.UncaughtReport;

import org.jspecify.annotations.Nullable;

/**
 * Where each stretch of a compiled program came from: the table behind the location lines
 * the uncaught-condition report prints under its report line ({@link JvmUncaughtHandler},
 * {@code .kb/error-handling.md}).
 *
 * <p>
 * <b>A site is a form's file and line, plus the function whose body holds it.</b> Every
 * method carries a {@code LineNumberTable}, and the number it maps an instruction to is a
 * SITE id rather than a line: one method can hold the forms of several files (a top-level
 * chunk spans the files the program loads; a macro can hand back a form read from its own
 * file) while a class names one {@code SourceFile}, and a line alone would not say which
 * function a frame is in. The report reads the id back through
 * {@link StackTraceElement#getLineNumber()} and decodes it from the tables this class
 * builds, which the class carries as string constants ({@link #tableChunks},
 * {@link #nameChunks}). Nothing runs until a condition escapes: a program that never
 * signals pays the table bytes and nothing else.
 *
 * <p>
 * <b>Only positions the compile path recorded, from a NAMED file.</b> A form's position
 * is {@link SourceProvenance#locate}'s -- the reader records every list it reads -- so a
 * {@code -e} program, library source spliced from the jar and forms a macro built have
 * none, exactly the forms the interpreter does not locate either ({@code LocatedCons}). A
 * compile with nothing located produces an empty table, and then the class carries no
 * line numbers, no table and no report code: the bytes it always had.
 *
 * <p>
 * <b>A site names its file by its simple name</b> ({@link UncaughtReport#fileName}), as a
 * JDK stack trace names a class's {@code SourceFile}: the class holds no directory of the
 * machine that compiled it.
 *
 * <p>
 * <b>A site's function is the one its form is WRITTEN in</b> -- a lambda's forms belong
 * to the function around the lambda, whatever calls it -- and only a function whose body
 * was read from a named file ({@link #sourced}) owns sites: the rule the interpreter's
 * report applies, so the answer is the same on both however a tail call or an inlining
 * moved the frames.
 */
final class JvmSourceSites {

	/**
	 * The {@code LineNumberTable} number of code outside any site. Not 0, which the
	 * emitters use for "no site" internally: {@code java.lang.classfile} reads a line 0
	 * entry as no entry at all and drops it, so the code after it would report the site
	 * before. No site takes this id ({@link #MAX_SITES}), so the report's bound check
	 * decodes it as none.
	 */
	static final int NO_SITE = 0xFFFF;

	/**
	 * The most sites one compilation can number: a {@code LineNumberTable} carries its
	 * number in a u2, and 0 and {@link #NO_SITE} mean "no site". Past it a form gets no
	 * site, so a report from it names the enclosing one -- a degraded answer, never a
	 * wrong one.
	 */
	static final int MAX_SITES = NO_SITE - 1;

	/** The largest line a site can carry: the table holds it in one {@code char}. */
	private static final int MAX_LINE = 0xFFFF;

	/** What separates the names in {@link #nameChunks}: no file or symbol name has it. */
	static final char NAME_SEPARATOR = '\0';

	/**
	 * One site: indexes into {@link #names} (0: none) and a line.
	 *
	 * @param file the form's file
	 * @param line the form's 1-based line
	 * @param owner the program function the form is written in -- a lambda's forms are
	 * the function's around it -- or 0 for none (the top level, an async body)
	 */
	private record Site(int file, int line, int owner) {
	}

	/** File and function names, numbered from 1 in first-use order. */
	private final Map<String, Integer> names = new LinkedHashMap<>();

	private final Map<Site, Integer> ids = new HashMap<>();

	/** The sites in id order: site {@code k} is at index {@code k - 1}. */
	private final List<Site> sites = new ArrayList<>();

	/**
	 * The forms of the lambdas inside a body {@link #sourced} found nothing in, which it
	 * is asked of again where each lambda compiles. A function cut into pieces holds them
	 * one inside the other ({@code compiler/AstOutliner}): each piece's body is walked to
	 * the last.
	 */
	private final Set<LispVal> unsourced = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * The name the report calls a compiled defun by
	 * ({@link UncaughtReport#functionName}): the program's own spelling, where a lowering
	 * renamed the function.
	 * @param defunName the defun's name as compiled
	 * @return the name to report, or {@code null} for code written in no function
	 */
	static @Nullable String reportedName(String defunName) {
		return UncaughtReport.functionName(defunName);
	}

	/**
	 * Whether a function body holds a form read from a named file -- what makes it the
	 * program's own code, and so a function the report may name.
	 * @param body the body forms
	 * @return true when one of them, at any depth, has a recorded position in a file
	 */
	boolean sourced(List<LispVal> body) {
		List<LispVal> inner = new ArrayList<>();
		for (LispVal form : body) {
			if (!this.unsourced.contains(form) && LispTrees.anyCons(form, cell -> {
				if (cell.car() instanceof LispSymbol head && LispNames.LAMBDA.equals(head.name())
						&& cell.isProperList()) {
					inner.addAll(cell.toList());
				}
				return SourceProvenance.locatedInFile(cell);
			})) {
				return true;
			}
		}
		this.unsourced.addAll(inner);
		return false;
	}

	/**
	 * The owner code of a function, for {@link #site}.
	 * @param function the name the report calls it by, or {@code null} for code written
	 * in none
	 * @return the code; 0 for {@code null}
	 */
	int owner(@Nullable String function) {
		return function == null ? 0 : this.nameIndex(function);
	}

	/**
	 * The site of a form, numbering it on first use.
	 * @param form the form being compiled
	 * @param owner the owner code of the function whose method it is compiled into
	 * @return its id, or 0 when the form has no position in a named file (or the table is
	 * full)
	 */
	int site(LispCons form, int owner) {
		SourceLocation location = SourceProvenance.locate(form);
		if (location == null) {
			return 0;
		}
		String file = location.file();
		if (file == null || location.line() > MAX_LINE) {
			return 0;
		}
		return this.id(new Site(this.nameIndex(UncaughtReport.fileName(file)), location.line(), owner));
	}

	/**
	 * @return whether no site was numbered -- the compile located nothing, and the class
	 * must come out as it would have without this table
	 */
	boolean isEmpty() {
		return this.sites.isEmpty();
	}

	/**
	 * The site table as the report reads it: three chars per site, in id order -- the
	 * file's name index, the line, and the function's name index (0 for none) -- cut into
	 * pieces that each fit one constant.
	 * @return the pieces, to be concatenated in order
	 */
	List<String> tableChunks() {
		StringBuilder table = new StringBuilder(this.sites.size() * 3);
		for (Site site : this.sites) {
			table.append((char) site.file()).append((char) site.line()).append((char) site.owner());
		}
		return ConstantPool.utf8Pieces(table);
	}

	/**
	 * Every name the table indexes, each preceded by {@link #NAME_SEPARATOR}, so that
	 * splitting the concatenation at the separator puts name {@code k} at index
	 * {@code k}.
	 * @return the pieces, to be concatenated in order
	 */
	List<String> nameChunks() {
		StringBuilder joined = new StringBuilder();
		for (String name : this.names.keySet()) {
			joined.append(NAME_SEPARATOR).append(name);
		}
		return ConstantPool.utf8Pieces(joined);
	}

	private int nameIndex(String name) {
		// A separator inside a name would shift every name after it; no file path or
		// symbol a reader produces holds one, but a report must not depend on that.
		String safe = name.replace(NAME_SEPARATOR, '?');
		Integer index = this.names.get(safe);
		if (index == null) {
			index = this.names.size() + 1;
			this.names.put(safe, index);
		}
		return index;
	}

	private int id(Site site) {
		Integer id = this.ids.get(site);
		if (id != null) {
			return id;
		}
		if (this.sites.size() >= MAX_SITES || site.file() > Character.MAX_VALUE || site.owner() > Character.MAX_VALUE) {
			return 0;
		}
		this.sites.add(site);
		this.ids.put(site, this.sites.size());
		return this.sites.size();
	}

}
