package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.OpenAdmission;
import am.ik.rontolisp.macro.StreamElementType;
import org.jspecify.annotations.Nullable;

/**
 * Resolves the literal {@code open} arguments to a compile-time file mode shared by the
 * JVM and WASM compilers. The form is {@code (open path [direction [element-type]])}
 * where the direction must be the literal {@code :input} (default), {@code :output} or
 * {@code :append} keyword and the element type must be the literal
 * {@code '(unsigned-byte 8)} (binary) or {@code 'character} (text, default). The mode
 * encoding is {@code 0} = text input, {@code 1} = text output, {@code 2} = binary input,
 * {@code 3} = binary output, {@code 5} = text output APPENDING, {@code 7} = binary output
 * appending.
 *
 * <p>
 * {@code :append} is NOT a Common Lisp direction: it is the normalized spelling of
 * {@code :direction :output :if-exists :append}, produced here and by
 * {@code LispMacroExpander.expandWithOpenFile} so that every backend reads one literal
 * token instead of re-deriving the option pair. smart-buffer's disk-spill path is the
 * caller that made it real -- every chunk past the memory limit appends to the temporary
 * file.
 */
public final class OpenModes {

	/** Bit set in the mode when the stream is opened for output. */
	public static final int OUTPUT_BIT = 1;

	/** Bit set in the mode when the stream is binary ({@code '(unsigned-byte 8)}). */
	public static final int BINARY_BIT = 2;

	/**
	 * Bit set in the mode when an output stream APPENDS instead of truncating
	 * ({@code :if-exists :append}). Never set without {@link #OUTPUT_BIT}.
	 */
	public static final int APPEND_BIT = 4;

	/**
	 * Bit set in the mode when an output stream OVERWRITES instead of truncating
	 * ({@code :if-exists :overwrite}): the file is opened for writing at position 0 and
	 * whatever is not written over survives. Never set without {@link #OUTPUT_BIT}, and
	 * never together with {@link #APPEND_BIT}.
	 */
	public static final int OVERWRITE_BIT = 8;

	/**
	 * Bit set in the mode when the stream is BIDIRECTIONAL ({@code :direction :io}):
	 * reads and writes share one cursor, which {@code file-position} moves. Always set
	 * together with {@link #OUTPUT_BIT} -- an {@code :io} stream is an output stream that
	 * can also be read.
	 */
	public static final int IO_BIT = 16;

	/** The number of distinct modes, i.e. one past the largest {@link #staticMode}. */
	public static final int MODE_COUNT = 32;

	private OpenModes() {
	}

	/**
	 * Resolves one of the seven literal direction tokens the backends compile to its
	 * mode, WITHOUT the element type. The four beyond Common Lisp's own
	 * {@code :input}/{@code :output}/{@code :io} are normalized spellings of a direction
	 * plus an {@code :if-exists} value ({@link LispNames#APPEND_KEYWORD},
	 * {@link LispNames#OVERWRITE_KEYWORD}, {@link LispNames#IO_APPEND_KEYWORD},
	 * {@link LispNames#IO_OVERWRITE_KEYWORD}), so that every backend reads ONE token
	 * where the source wrote an option pair.
	 * @param direction the literal direction keyword name
	 * @return the mode, or {@code -1} when the token is not a direction
	 */
	public static int directionMode(String direction) {
		return switch (direction) {
			case LispNames.INPUT_KEYWORD -> 0;
			case LispNames.OUTPUT_KEYWORD -> OUTPUT_BIT;
			case LispNames.APPEND_KEYWORD -> OUTPUT_BIT | APPEND_BIT;
			case LispNames.OVERWRITE_KEYWORD -> OUTPUT_BIT | OVERWRITE_BIT;
			case LispNames.IO_KEYWORD -> OUTPUT_BIT | IO_BIT;
			case LispNames.IO_APPEND_KEYWORD -> OUTPUT_BIT | IO_BIT | APPEND_BIT;
			case LispNames.IO_OVERWRITE_KEYWORD -> OUTPUT_BIT | IO_BIT | OVERWRITE_BIT;
			default -> -1;
		};
	}

	/**
	 * Whether an {@code open} spells the internal positional shape ({@code (open path
	 * :input 'character)}), which the backends' mode resolution reads directly, rather
	 * than CL's options ({@code (open path :direction ...)}), which are a keyword tail
	 * ({@code macro/BuiltinKeywords}).
	 * @param args the call's arguments, the path first
	 * @return whether a direction token follows the path, or nothing does
	 */
	public static boolean isPositional(List<LispVal> args) {
		return args.size() == 1 || args.size() <= 3 && args.get(1) instanceof LispSymbol direction
				&& directionMode(direction.name()) >= 0;
	}

	/**
	 * Lowers an {@code open} carrying a COMPUTED option value onto the runtime dispatch
	 * over the literal shapes ({@code LispMacroExpander.lowerRuntimeOpenOptions}), which
	 * is what lets a portable wrapper pass {@code :element-type} / {@code :direction}
	 * down as an argument. A computed option KEY is read by the function
	 * ({@code BuiltinFunctionWrappers}' {@code open}, which {@link OpenAdmission} tells
	 * the program needs). Returns null when every option key and value is literal -- then
	 * {@link #normalizeKeywordForm} plus {@link #staticMode} pick the mode at compile
	 * time.
	 * @param cons the open form, its literal tail judged and reduced to the options
	 * {@code open} reads ({@link BuiltinCallArity}, {@code IgnoredArgument})
	 * @param admission the computed option values the program can pass
	 * @return the lowered expression, or null when the form folds statically
	 */
	public static @Nullable LispVal lowerRuntimeOptions(LispCons cons, OpenAdmission admission) {
		return lowerRuntimeOptions(cons, admission, false);
	}

	/**
	 * {@link #lowerRuntimeOptions(LispCons, OpenAdmission)} for a program whose open can
	 * take a stream: the filespec is unwrapped from a file stream's recorded path
	 * ({@link LispMacroExpander#unwrappingStreamPathOnce}) before the dispatch, so the
	 * existence guard's probe and the leaves read the namestring.
	 * @param cons the open form
	 * @param admission the computed option values the program can pass
	 * @param streamPath whether a stream can reach an {@code open} as its filespec
	 * @return the lowered expression, or null when the form folds statically
	 */
	public static @Nullable LispVal lowerRuntimeOptions(LispCons cons, OpenAdmission admission, boolean streamPath) {
		List<LispVal> parts = cons.toList();
		if (isPositional(parts.subList(1, parts.size()))) {
			return null;
		}
		List<LispVal> options = parts.subList(2, parts.size());
		if (LispMacroExpander.hasComputedOpenOptionKey(options)) {
			return LispMacroExpander.callOfFunctionValue(cons);
		}
		if (!LispMacroExpander.hasRuntimeOpenOption(options) && !LispMacroExpander.needsOpenExistenceGuard(options)) {
			return null;
		}
		LispVal path = streamPath ? LispMacroExpander.unwrappingStreamPathOnce(parts.get(1)) : parts.get(1);
		return LispMacroExpander.lowerRuntimeOpenOptions(LispNames.OPEN, path, options, admission);
	}

	/**
	 * Normalizes the CL keyword-argument {@code open} shape ({@code (open path :direction
	 * :input :element-type 'character ...)}) into the positional form the backends
	 * compile. {@code :external-format} (UTF-8 is the native format), {@code :if-exists}
	 * and {@code :if-does-not-exist} (the create/supersede defaults already match) are
	 * accepted and dropped. A form already in positional shape passes through unchanged.
	 * @param cons the open form, as {@link #lowerRuntimeOptions} left it
	 * @return the positional open form
	 */
	public static LispCons normalizeKeywordForm(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (isPositional(parts.subList(1, parts.size()))) {
			return cons;
		}
		LispVal direction = new LispSymbol(LispNames.INPUT_KEYWORD);
		LispVal elementType = null;
		boolean append = false;
		// The direction is read FIRST: :if-exists is consulted only on an output open,
		// and it may be written before the :direction that decides that.
		boolean outputDirection = false;
		for (int i = 2; i + 1 < parts.size(); i += 2) {
			if (parts.get(i) instanceof LispSymbol key && ":DIRECTION".equals(key.name())
					&& parts.get(i + 1) instanceof LispSymbol dir) {
				outputDirection = LispNames.OUTPUT_KEYWORD.equals(dir.name());
			}
		}
		for (int i = 2; i < parts.size(); i += 2) {
			String key = ((LispSymbol) parts.get(i)).name();
			switch (key) {
				case ":DIRECTION" -> direction = parts.get(i + 1);
				case ":ELEMENT-TYPE" -> elementType = parts.get(i + 1);
				default -> {
					if (outputDirection && LispMacroExpander.isAppendIfExists(key, parts.get(i + 1))) {
						append = true;
					}
					else if (!LispMacroExpander.ignorableOpenOptionValue(key, parts.get(i + 1), outputDirection)) {
						throw new UnsupportedOperationException(
								"open: " + key + " supports only the native default value");
					}
				}
			}
		}
		if (append) {
			// :if-exists :append implies output; a source that spelled :direction :input
			// alongside it is contradictory, and CL ignores :if-exists on an input
			// stream -- so the append only takes effect on an output direction.
			if (direction instanceof LispSymbol dir && LispNames.OUTPUT_KEYWORD.equals(dir.name())) {
				direction = new LispSymbol(LispNames.APPEND_KEYWORD);
			}
		}
		List<LispVal> positional = new java.util.ArrayList<>(List.of(parts.get(0), parts.get(1), direction));
		if (elementType != null) {
			positional.add(elementType);
		}
		LispVal rebuilt = LispNil.INSTANCE;
		for (int i = positional.size() - 1; i >= 0; i--) {
			rebuilt = new LispCons(positional.get(i), rebuilt);
		}
		return (LispCons) rebuilt;
	}

	/**
	 * Resolves the literal direction and element-type arguments to the file mode.
	 * @param parts the open form parts
	 * @return the file mode (0 = text input, 1 = text output, 2 = binary input, 3 =
	 * binary output)
	 */
	public static int staticMode(List<LispVal> parts) {
		if (parts.size() < 3) {
			return 0;
		}
		int mode = parts.get(2) instanceof LispSymbol dir ? directionMode(dir.name()) : -1;
		if (mode < 0) {
			throw new UnsupportedOperationException("open requires a literal :input, :output or :append direction");
		}
		if (parts.size() > 3) {
			if (isBinaryElementType(unquote(parts.get(3)))) {
				mode |= BINARY_BIT;
			}
		}
		return mode;
	}

	/**
	 * A mode's DIRECTION as the bit set {@code input-stream-p} / {@code output-stream-p}
	 * read: 1 input, 2 output, 3 both ({@code :io}, and the {@code :overwrite} open that
	 * shares its stream kind).
	 * @param mode the file mode
	 * @return the direction bits
	 */
	public static int direction(int mode) {
		return (mode & IO_BIT) != 0 ? 3 : (mode & OUTPUT_BIT) != 0 ? 2 : 1;
	}

	private static final String DEFAULT_ELEMENT_TYPE = ":DEFAULT";

	/**
	 * What a stream a literal positional {@code open} leaf opens can do
	 * ({@link LispLayout.Abilities}): {@code :default} moves both elements, as wasm's
	 * descriptor does; the JVM's reader then refuses the bytes itself.
	 * @param parts the positional open form parts
	 * @return the ability bits
	 */
	public static int abilities(List<LispVal> parts) {
		int direction = direction(staticMode(parts));
		if (parts.size() > 3 && unquote(parts.get(3)) instanceof LispSymbol type
				&& DEFAULT_ELEMENT_TYPE.equals(type.name())) {
			return direction | LispLayout.Abilities.CHARACTER | LispLayout.Abilities.BINARY;
		}
		StreamElementType type = staticElementType(parts);
		return direction
				| (type == null || type.isCharacter() ? LispLayout.Abilities.CHARACTER : LispLayout.Abilities.BINARY);
	}

	/**
	 * Strips a literal {@code (quote x)} wrapper, leaving the type specifier form.
	 * @param val the element-type argument as it appears in the source
	 * @return the quoted form, or the value itself when not a quote form
	 */
	private static LispVal unquote(LispVal val) {
		if (val instanceof LispCons cons) {
			List<LispVal> list = cons.toList();
			if (list.size() == 2 && list.get(0) instanceof LispSymbol sym && LispNames.QUOTE.equals(sym.name())) {
				return list.get(1);
			}
		}
		return val;
	}

	/**
	 * Classifies an element type specifier ({@link StreamElementType#of}): a character
	 * type is text, an integer type binary -- the backend's descriptor moves OCTETS
	 * whatever the width, and a wide element is composed above it
	 * ({@code .kb/read-load-streams.md}, "Element types wider and narrower than one
	 * octet"). Anything else is rejected.
	 * @param spec the unquoted type specifier
	 * @return true for a binary element type
	 */
	public static boolean isBinaryElementType(LispVal spec) {
		StreamElementType type = StreamElementType.of(spec);
		if (type == null) {
			throw new UnsupportedOperationException(
					"open requires a literal character or bounded integer element type, got " + spec.print());
		}
		return !type.isCharacter();
	}

	/**
	 * The element type a literal positional {@code open} leaf names, or null when it
	 * names none (a character stream).
	 * @param parts the positional open form parts
	 * @return the classification of the third argument, or null
	 */
	public static @Nullable StreamElementType staticElementType(List<LispVal> parts) {
		return parts.size() > 3 ? StreamElementType.of(unquote(parts.get(3))) : null;
	}

}
