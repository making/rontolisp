package am.ik.rontolisp.eval;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * Namestring-level pathname operations for the CL {@code make-pathname} and
 * {@code uiop:merge-pathnames*} runtime primitives. A rontolisp pathname VALUE is an
 * instance carrying its namestring ({@code LispLayout.PATHNAME}); the computation here is
 * all on the namestring, so these helpers unwrap a pathname argument up front and work on
 * strings from there: a "directory" is the prefix through the last {@code /}, the
 * "name.type" is what follows ({@link Components}).
 *
 * <p>
 * Design constraint: match the specific patterns real Quicklisp libraries emit for
 * load-time data-file path resolution (uax-15's {@code precomputed-tables.lisp} is the
 * seed case), not the full CL pathname protocol. See {@code .kb/asdf.md} for the wider
 * ASDF-subset story.
 */
public final class PathnameOps {

	private PathnameOps() {
	}

	/**
	 * The namestring a pathname DESIGNATOR carries: a string is its own namestring, a
	 * pathname value unwraps to its slot, a file stream to the namestring it was opened
	 * with ({@link LispLayout#STREAM_PATH_CELL}), anything else is null (the caller's
	 * error).
	 * @param value the Lisp value
	 * @return the namestring, or null when the value designates no pathname
	 */
	@Nullable public static String designatorNamestring(LispVal value) {
		if (value instanceof LispString str) {
			return str.value();
		}
		if (value instanceof LispInstance inst && inst.layout().kind() == LispLayout.Kind.PATHNAME
				&& inst.slot(0) instanceof LispString ns) {
			return ns.value();
		}
		if (value instanceof LispInstance inst && inst.hasTag(LispLayout.STREAM_TAG)
				&& inst.slot(LispLayout.STREAM_PATH_CELL) instanceof LispString ns) {
			return ns.value();
		}
		return null;
	}

	/**
	 * A fresh pathname VALUE over the given namestring.
	 * @param namestring the namestring
	 * @return the pathname instance
	 */
	public static LispInstance pathnameValue(String namestring) {
		return new LispInstance(LispLayout.PATHNAME, new LispVal[] { new LispString(namestring) });
	}

	/**
	 * Coerces a Lisp value to a namestring. A {@code LispString} passes through, a
	 * pathname value unwraps, a keyword or a symbol {@code nil} is the empty string ("no
	 * name / no type" in the make-pathname API); anything else is a hard error.
	 * @param context the operator name for the error message
	 * @param value the Lisp value
	 * @return the namestring
	 */
	public static String namestring(String context, LispVal value) {
		String designated = designatorNamestring(value);
		if (designated != null) {
			return designated;
		}
		if (value instanceof LispNil || (value instanceof LispSymbol sym && "NIL".equals(sym.name()))) {
			return "";
		}
		throw new LispEvalException(context + ": expected a pathname designator, got " + value.print());
	}

	/**
	 * Merges {@code specified} onto {@code defaults}, following the CL {@code
	 * merge-pathnames} rule: the {@code specified} directory/name/type override
	 * {@code defaults}'s where present, and each one absent is filled from
	 * {@code defaults} on its own. A relative {@code specified} directory is appended to
	 * {@code defaults}'s directory.
	 * @param specified the primary namestring
	 * @param defaults the defaults namestring
	 * @return the merged namestring
	 */
	public static String mergePathnames(String specified, String defaults) {
		Components p = components(specified);
		Components d = components(defaults);
		String directory = p.directory().startsWith("/") ? p.directory() : d.directory() + p.directory();
		return new Components(directory, p.name() == null ? d.name() : p.name(), p.type() == null ? d.type() : p.type())
			.namestring();
	}

	/**
	 * Builds a namestring from a CL {@code make-pathname} argument list. Supported
	 * keywords: {@code :directory} (a list starting with {@code :relative} or
	 * {@code :absolute}, followed by name components), {@code :name} (a string or
	 * {@code nil}), {@code :type} (a string or {@code nil}), {@code :defaults} (the
	 * namestring each UNSUPPLIED component is taken from), {@code :case} when it is
	 * {@code :local}, plus the tolerated no-ops {@code :host}, {@code :device},
	 * {@code :version} (accepted and dropped).
	 *
	 * <p>
	 * {@code :defaults} defaults COMPONENT-WISE and is NOT a merge: a supplied component
	 * REPLACES the defaults' one (so {@code :directory (:relative "m")} with
	 * {@code :defaults "d/a.sql"} is {@code "m/b.sql"}, not {@code "d/m/b.sql"}), and an
	 * explicitly supplied {@code nil} means "no component" rather than "take the
	 * default". That is what CL specifies and what SBCL answers; the first cut merged the
	 * whole composed namestring instead, which silently dropped the defaults' TYPE
	 * whenever only {@code :name} was supplied -- mito's migration down-file path
	 * ({@code (make-pathname :name "...down" :defaults up-file)}) is the caller that
	 * surfaced it.
	 * @param args the keyword-value pairs after {@code make-pathname}
	 * @return the composed namestring
	 */
	public static String makePathname(List<LispVal> args) {
		if ((args.size() & 1) != 0) {
			throw new LispEvalException(LispNames.MAKE_PATHNAME + " expects :option value pairs");
		}
		@Nullable LispVal directoryArg = null;
		@Nullable LispVal nameArg = null;
		@Nullable LispVal typeArg = null;
		@Nullable LispVal defaultsArg = null;
		// Walked from the last pair, so the first of a repeated keyword is the one kept.
		for (int i = args.size() - 2; i >= 0; i -= 2) {
			if (!(args.get(i) instanceof LispSymbol key) || !key.isKeyword()) {
				throw new LispEvalException(LispNames.MAKE_PATHNAME + " expects :option value pairs");
			}
			switch (key.name()) {
				case ":DIRECTORY" -> directoryArg = args.get(i + 1);
				case ":NAME" -> nameArg = args.get(i + 1);
				case ":TYPE" -> typeArg = args.get(i + 1);
				case ":DEFAULTS" -> defaultsArg = args.get(i + 1);
				case ":CASE" -> {
					if (!(args.get(i + 1) instanceof LispSymbol value) || !":LOCAL".equals(value.name())) {
						throw new LispEvalException(LispNames.MAKE_PATHNAME + ": :case is not :local");
					}
				}
				case ":HOST", ":DEVICE", ":VERSION" -> {
					// Tolerated no-ops (the components rontolisp's string paths do not
					// model): accepted so a portability layer's make-pathname call still
					// works.
				}
				default -> throw new LispEvalException(LispNames.MAKE_PATHNAME + ": unsupported option " + key.name());
			}
		}
		Components defaults = components(defaultsArg == null ? "" : namestring(LispNames.MAKE_PATHNAME, defaultsArg));
		return new Components(directoryArg == null ? defaults.directory() : formatDirectory(directoryArg),
				nameArg == null ? defaults.name() : componentString(nameArg),
				typeArg == null ? defaults.type() : componentString(typeArg))
			.namestring();
	}

	/**
	 * The three components of a namestring, which {@code make-pathname} and
	 * {@code merge-pathnames} default independently. {@code directory} carries its
	 * trailing {@code /}; {@code name} and {@code type} are null when absent, while an
	 * empty type is the one {@code "a."} ends in.
	 *
	 * @param directory the directory prefix through the last {@code /}
	 * @param name the file name without its type
	 * @param type the file type (extension) without its dot
	 */
	record Components(String directory, @Nullable String name, @Nullable String type) {

		/**
		 * What stands where the name would be in the namestring of a type with no name:
		 * the character no file name can hold, so no file and no other pathname is
		 * spelled this way.
		 */
		private static final String NO_NAME = "\0";

		/**
		 * The namestring these components make, which {@link #components} takes apart
		 * again.
		 * @return the namestring
		 */
		String namestring() {
			if (this.type == null) {
				return this.name == null ? this.directory : this.directory + this.name;
			}
			return this.directory + (this.name == null ? NO_NAME : this.name) + "." + this.type;
		}

	}

	/**
	 * Splits a namestring into its directory / name / type components, following CL's
	 * rule that the LAST dot separates the type and a dot at position 0 does not (so
	 * {@code "d/a.b.c"} is name {@code "a.b"} type {@code "c"} and {@code "d/.a"} is name
	 * {@code ".a"} with no type). Checked against SBCL's {@code pathname-name} /
	 * {@code pathname-type} by {@code LispPreludeLibraryTest}.
	 * @param namestring the namestring
	 * @return its components
	 */
	static Components components(String namestring) {
		int file = namestring.lastIndexOf('/') + 1;
		int dot = namestring.lastIndexOf('.');
		boolean typed = dot > file;
		String name = namestring.substring(file, typed ? dot : namestring.length());
		return new Components(namestring.substring(0, file), name.equals(typed ? Components.NO_NAME : "") ? null : name,
				typed ? namestring.substring(dot + 1) : null);
	}

	@Nullable private static String componentString(LispVal value) {
		if (value instanceof LispNil || (value instanceof LispSymbol sym && "NIL".equals(sym.name()))) {
			return null;
		}
		if (value instanceof LispString str) {
			return str.value();
		}
		if (value instanceof LispSymbol sym) {
			// :wild is CL's name for the * component, not a component spelled "WILD",
			// and :unspecific its name for none.
			return switch (sym.name()) {
				case ":WILD" -> "*";
				case ":UNSPECIFIC" -> null;
				default -> sym.isKeyword() ? sym.name().substring(1) : sym.name();
			};
		}
		throw new LispEvalException(
				LispNames.MAKE_PATHNAME + ": :name and :type must be a string or nil, got " + value.print());
	}

	private static String formatDirectory(@Nullable LispVal directoryArg) {
		if (directoryArg == null || directoryArg instanceof LispNil
				|| (directoryArg instanceof LispSymbol sym && "NIL".equals(sym.name()))) {
			return "";
		}
		if (directoryArg instanceof LispString str) {
			// A bare string directory (uiop convention): return as-is, adding the
			// trailing / if missing so downstream merges keep the directory intact.
			String s = str.value();
			return s.isEmpty() || s.endsWith("/") ? s : s + "/";
		}
		if (directoryArg instanceof LispSymbol sym && ":WILD".equals(sym.name())) {
			return "/**/";
		}
		if (!(directoryArg instanceof LispCons list) || !list.isProperList()) {
			throw new LispEvalException(
					LispNames.MAKE_PATHNAME + ": :directory must be a list or string, got " + directoryArg.print());
		}
		List<LispVal> parts = list.toList();
		boolean absolute;
		int start = 0;
		if (parts.isEmpty()) {
			return "";
		}
		if (parts.get(0) instanceof LispSymbol head && head.isKeyword()) {
			absolute = ":ABSOLUTE".equals(head.name());
			if (!absolute && !":RELATIVE".equals(head.name())) {
				throw new LispEvalException(LispNames.MAKE_PATHNAME
						+ ": :directory head must be :relative or :absolute, got " + head.name());
			}
			start = 1;
		}
		else {
			// A bare list of components is treated as relative.
			absolute = false;
		}
		StringBuilder sb = new StringBuilder(absolute ? "/" : "");
		for (int i = start; i < parts.size(); i++) {
			LispVal component = parts.get(i);
			if (component instanceof LispString str) {
				sb.append(str.value()).append('/');
			}
			else if (component instanceof LispSymbol sym && sym.isKeyword()) {
				switch (sym.name()) {
					case ":UP", ":BACK" -> sb.append("../");
					case ":WILD" -> sb.append("*/");
					case ":WILD-INFERIORS" -> sb.append("**/");
					default -> throw new LispEvalException(
							LispNames.MAKE_PATHNAME + ": unsupported :directory component " + sym.name());
				}
			}
			else {
				throw new LispEvalException(
						LispNames.MAKE_PATHNAME + ": :directory component must be a string, got " + component.print());
			}
		}
		return sb.toString();
	}

}
