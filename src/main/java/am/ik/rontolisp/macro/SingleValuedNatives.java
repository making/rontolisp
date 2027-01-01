package am.ik.rontolisp.macro;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.PackageRegistry;

/**
 * The operators outside the {@code cl} package's functions that a compiled backend lowers
 * where they are called, so that no function tail settles the {@code %mv-spill} channel
 * behind them, and whose call answers exactly one value: what the tail discipline
 * ({@link LispMacroExpander#settleMvTail}) needs to know to clear the channel after one.
 * The natives with a call shape ({@link NativeCallShapes}, {@link InternalCallShapes})
 * are here by their row, the rest by name. An operator missing here only passes along
 * what an argument published; a listed one that answers several values would lose them,
 * so {@link LispMacroExpander#passesMultipleValues} is asked first. Pinned against the
 * interpreter's registry by {@code LispPreludeLibraryTest}.
 */
final class SingleValuedNatives {

	/** The prefix of the generated keyword checkers ({@link BuiltinKeywords}). */
	private static final String KEYWORD_CHECKER_PREFIX = "%CHECK-KEYWORDS-";

	private static final Set<String> NAMES = names();

	private SingleValuedNatives() {
	}

	/**
	 * Whether a call of the operator answers one value for being one of these natives.
	 * @param name the operator's canonical name
	 * @return {@code true} for a native that answers one value
	 */
	static boolean contains(String name) {
		if (NAMES.contains(name) || name.startsWith(KEYWORD_CHECKER_PREFIX)) {
			return true;
		}
		// Every function of the two host bridges is a native: java:call, ffi:peek.
		return name.startsWith(LispNames.JAVA_PKG + ":") || name.startsWith(LispNames.FFI_PKG + ":");
	}

	private static Set<String> names() {
		Set<String> names = new HashSet<>(NativeCallShapes.names());
		names.addAll(InternalCallShapes.names());
		names.addAll(List.of(LispNames.SEQ_STRING, LispNames.SEQ_INT_VECTOR, LispNames.SEQ_INT_VECTOR_CONCAT,
				LispNames.SEQ_FLOAT_VECTOR));
		for (String member : List.of(LispNames.BFLOAT16_BITS, LispNames.BITS_BFLOAT16, LispNames.BITS_FLOAT16,
				LispNames.FLOAT16_BITS, LispNames.WIDEN_FLOAT_BITS, LispNames.NARROW_FLOAT_BITS, LispNames.QUANTIZE,
				LispNames.DEQUANTIZE, LispNames.MAKE_QUANTIZED_MATRIX, LispNames.QUANTIZED_MATRIX_P,
				LispNames.QUANTIZED_ROWS, LispNames.HTTP_HANDLER, LispNames.JVM_EXPORT, LispNames.WASM_EXPORT,
				LispNames.WASM_IMPORT)) {
			names.add(PackageRegistry.qualify(LispNames.RONTOLISP_PKG, member));
		}
		names.addAll(LispNames.OBJC_PRIMITIVES);
		names.add(PackageRegistry.qualify(LispNames.OBJC_PKG, LispNames.OBJC_ON_MAIN));
		names.add(PackageRegistry.qualify(LispNames.QL_PKG, LispNames.QUICKLOAD));
		names.add(PackageRegistry.qualify(LispNames.QL_PKG, LispNames.UPDATE_DIST));
		names.add(PackageRegistry.qualify(LispNames.QL_DIST_PKG, LispNames.INSTALL_DIST));
		names.add(PackageRegistry.qualify(LispNames.ASDF_PKG, LispNames.LOAD_SYSTEM));
		// What only the compiled backends know and library source calls.
		names.add(LispNames.DECIMAL_PIECE_INTERNAL);
		names.add(LispNames.IDENTITY_SLOT);
		for (String member : List.of(LispNames.CLOSE_RAW_INTERNAL, LispNames.FORCE_OUTPUT_RAW_INTERNAL,
				LispNames.FRESH_LINE_RAW_INTERNAL, LispNames.LISTEN_RAW_INTERNAL, LispNames.OPEN_STREAM_P_RAW_INTERNAL,
				LispNames.PEEK_CHAR_RAW_INTERNAL, LispNames.READ_BYTE_RAW_INTERNAL, LispNames.READ_CHAR_RAW_INTERNAL,
				LispNames.READ_SEQUENCE_RAW_INTERNAL, LispNames.STREAM_HANDLE_P_INTERNAL,
				LispNames.WRITE_BYTE_RAW_INTERNAL, LispNames.WRITE_LINE_RAW_INTERNAL,
				LispNames.WRITE_SEQUENCE_RAW_INTERNAL, LispNames.WRITE_STRING_RAW_INTERNAL)) {
			names.add(PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member));
		}
		return Set.copyOf(names);
	}

}
