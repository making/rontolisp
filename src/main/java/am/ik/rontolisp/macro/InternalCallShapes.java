package am.ik.rontolisp.macro;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.PackageRegistry;
import org.jspecify.annotations.Nullable;

/**
 * The argument counts of the implementation's internal {@code %} operators the
 * interpreter binds as Java functions ({@code (%remf-tail plist)},
 * {@code (rontolisp::%tcp-socket host)}): the expansions and the spliced libraries emit
 * them with a fixed shape, and a program reaches one only by its {@code ::} name.
 * {@code compiler.BuiltinCallArity} judges a direct call of one by this table exactly as
 * it judges a native built-in's ({@link NativeCallShapes}), so a count outside a row
 * evaluates the arguments and signals the interpreter's {@code program-error} on all four
 * backends: a lowering would otherwise index past the form or drop the surplus. The tail
 * discipline reads the names, as it reads that table's.
 *
 * <p>
 * Each row is the counts the INTERPRETER's implementation takes; where its body answers
 * any count (a stub whose caller's loop runs, {@code %string-split}), the count every
 * emitter passes and the compiled lowering reads. The report names the operator by its
 * member name, as the interpreter's implementation does ({@code %TCP-SOCKET expects 2
 * arguments, got 1}). Not listed: the ones the wrapper catalog shapes
 * ({@code %seq-string}), the generated {@code %check-keywords-} family and the internals
 * of a package of their own ({@code objc::}). The forms only the compilers know
 * ({@code %nlx-catch}) have no interpreter function and so no row
 * ({@code compiler.InternalOperatorCalls}). Kept in step with the implementations by
 * {@code LispEvaluatorTest} and {@code NativeCallArityCompileTest}.
 */
public final class InternalCallShapes {

	private static final Map<String, NativeCallShapes.Row> ROWS = buildRows();

	private InternalCallShapes() {
	}

	/**
	 * The row of an internal operator.
	 * @param name the operator's canonical name
	 * @return the row, or {@code null} when the name is no internal operator listed here
	 */
	public static NativeCallShapes.@Nullable Row of(String name) {
		return ROWS.get(name);
	}

	/**
	 * {@return every listed name}
	 */
	public static Set<String> names() {
		return ROWS.keySet();
	}

	/**
	 * The operator a wrong-count report names for a listed internal operator: the member
	 * name of a package-qualified one, the name itself otherwise.
	 * @param name the operator's canonical name
	 * @return the operator, or {@code null} when the name is not listed
	 */
	public static @Nullable String operator(String name) {
		if (!ROWS.containsKey(name)) {
			return null;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		return qn == null ? name : qn.member();
	}

	private static Map<String, NativeCallShapes.Row> buildRows() {
		Map<String, NativeCallShapes.Row> rows = new HashMap<>();
		for (String name : new String[] { LispNames.ASDF_SEARCH_PATH_INTERNAL, LispNames.ASDF_SYSTEM_NAMES_INTERNAL,
				LispNames.HOST_ARGV, LispNames.HOST_ENVIRON, LispNames.HOST_GETCWD,
				LispNames.MAKE_STRING_OUTPUT_STREAM_INTERNAL, LispNames.NANO_TIME, LispNames.PRINT_CASED_OPEN_INTERNAL,
				LispNames.PRINT_PACKAGE_RAW_P_INTERNAL, LispNames.TARGET_MACHINE_TYPE, LispNames.UNIX_NANO_TIME }) {
			add(rows, name, 0, 0);
		}
		for (String name : new String[] { LispNames.CONDITION_VARIABLE_NEW_INTERNAL, LispNames.HOST_LOCAL_INTERNAL,
				LispNames.HTTP_SERVER_REPLY, LispNames.HTTP_SERVER_TAKE, LispNames.RANDOM_BYTE_INTERNAL,
				LispNames.RANDOM_LONG_INTERNAL }) {
			add(rows, internal(name), 0, 0);
		}
		add(rows, LispNames.DOCUMENTATION_LOOKUP_INTERNAL, 2, 2);
		add(rows, LispNames.DOCUMENTATION_STORE_INTERNAL, 3, 3);
		add(rows, LispNames.DOCUMENTATION_INIT_INTERNAL, 1, 1);
		add(rows, LispNames.READ_LINE_PAIR_INTERNAL, 0, 1);
		add(rows, internal(LispNames.MAKE_VIRTUAL_THREAD_INTERNAL), 1, 3);
		add(rows, LispNames.OBJ_TAG, 1, 2);
		add(rows, LispNames.PEEK_CHAR_INTERNAL, 0, 3);
		add(rows, LispNames.QUIET_VALUES_INTERNAL, 0, NativeCallShapes.UNBOUNDED);
		for (String name : new String[] { LispNames.ARRAYP_INTERNAL, LispNames.ARRAY_DEFAULT_ELEMENT,
				LispNames.ARRAY_DISP_OFFSET, LispNames.ARRAY_DISP_TARGET, LispNames.ASDF_CLEAR_SYSTEM_INTERNAL,
				LispNames.ASDF_INFER_SYSTEM_INTERNAL, LispNames.ASDF_LOAD_ASD_INTERNAL,
				LispNames.ASDF_LOCATE_SYSTEM_INTERNAL, LispNames.ASDF_NOTE_FOUND_SYSTEM_INTERNAL,
				LispNames.ASDF_SYSTEM_RECORD_INTERNAL, LispNames.ASDF_TEST_OP_EDGES_INTERNAL,
				LispNames.CHANGE_CLASS_SOURCE_TAG, LispNames.CLASS_DEFAULT_INITARGS_INTERNAL,
				LispNames.CLASS_DESIGNATOR_INTERNAL, LispNames.CLASS_DIRECT_SUBCLASSES_INTERNAL,
				LispNames.CONTROL_TEXT_INTERNAL, LispNames.DATUM_TEXT_INTERNAL, LispNames.DELETE_FILE_INTERNAL,
				LispNames.DOUBLE_TEXT, LispNames.ERROR_INTERNAL, LispNames.FENV_FUNCTION_INTERNAL,
				LispNames.HOME_SPELLING_INTERNAL, LispNames.HOST_EXIT, LispNames.HOST_GETENV, LispNames.IDENTITY_HASH,
				LispNames.IEEE754_DOUBLE_BITS, LispNames.IEEE754_DOUBLE_FROM_BITS, LispNames.IEEE754_SINGLE_BITS,
				LispNames.IEEE754_SINGLE_FROM_BITS, LispNames.LIST_DIRECTORY, LispNames.LOCAL_TIME_OFFSET,
				LispNames.MAKE_DIRECTORIES, LispNames.MAKE_STRING_INPUT_STREAM_INTERNAL, LispNames.NORMALIZE_STRING,
				LispNames.OBJ_BARE_NAME, LispNames.OBJ_P, LispNames.OBJ_PRINT_FRAME, LispNames.OBJ_SLOTS,
				LispNames.OBJ_TYPE, LispNames.OPEN_STREAM_P_RAW_INTERNAL, LispNames.PACKAGE_LOCAL_NICKNAMES_INTERNAL,
				LispNames.PACKAGE_SPELLING_NORMALIZE_INTERNAL, LispNames.PRIN1_PIECE_INTERNAL,
				LispNames.PRIN1_TO_STRING_RAW, LispNames.PRINC_PIECE_INTERNAL, LispNames.PRINC_TO_STRING_RAW,
				LispNames.PRINT_CASED_CLOSE_INTERNAL, LispNames.PRINT_CASED_FOLD_LEAF_INTERNAL,
				LispNames.PRINT_CASED_RADIXED_LEAF_INTERNAL, LispNames.PRINT_CASED_RAW_LEAF_INTERNAL,
				LispNames.PRINT_CASED_TEXT_LEAF_INTERNAL, LispNames.PRINT_OBJECT_DEFAULT_INTERNAL,
				LispNames.PROBE_FILE_INTERNAL, LispNames.READ_EVAL, LispNames.READ_EVAL_TEMPLATE,
				LispNames.READ_LINK_INTERNAL, LispNames.SETF_FUNCTION_SYMBOL_INTERNAL,
				LispNames.SIMPLE_ARRAY_P_INTERNAL, LispNames.SINGLE_FLOAT_INTERNAL, LispNames.SINGLE_FLOAT_P_INTERNAL,
				LispNames.SINGLE_TEXT, LispNames.SLEEP_MS, LispNames.SLOT_VALUES_INTERNAL,
				LispNames.STRING_DIMENSION_INTERNAL, LispNames.STRING_STREAM_CONTENTS_INTERNAL,
				LispNames.STRING_STREAM_PIECE, LispNames.STR_FRESH, LispNames.REVERSED_CHARS_TO_STRING_INTERNAL,
				LispNames.SUPPLIED_P_INTERNAL, LispNames.SYMBOL_NAME_RAW, LispNames.SYMBOL_PRINT_PREFIX_INTERNAL,
				LispNames.TERMINAL_P_INTERNAL, LispNames.TEXT_CONTROL_INTERNAL,
				LispNames.UNDEFINED_SETF_FUNCTION_INTERNAL, LispNames.STRING_HASH }) {
			add(rows, name, 1, 1);
		}
		for (String name : new String[] { LispNames.ASYNC_RUN, LispNames.COPY_EQUAL_TABLE_INTERNAL,
				LispNames.DOUBLE_SPELLED_INTERNAL, LispNames.DOUBLE_SPELLED_P_INTERNAL,
				LispNames.FUNCTION_LAMBDA_LIST_INTERNAL, LispNames.FUTURE_FORCE_INTERNAL,
				LispNames.FUTURE_SETTLED_INTERNAL, LispNames.HOST_LOOKUP_INTERNAL, LispNames.HOST_NAME_OF_INTERNAL,
				LispNames.HTTP_SERVER_ADDRESS, LispNames.HTTP_SERVER_FIELDS, LispNames.HTTP_SERVER_JOIN,
				LispNames.HTTP_SERVER_PORT, LispNames.INFLATE_CHECK_VALUE_INTERNAL, LispNames.INFLATE_FINISH_INTERNAL,
				LispNames.INFLATE_MESSAGE_INTERNAL, LispNames.INFLATE_NEW_INTERNAL, LispNames.INFLATE_PHASE_INTERNAL,
				LispNames.INFLATE_REMAINING_INTERNAL, LispNames.OCTETS_TO_STRING_INTERNAL,
				LispNames.OCTETS_TO_STRING_PACKED_INTERNAL, LispNames.PRIN1_KEEPING_FLOAT_SPELLING_INTERNAL,
				LispNames.OVERFLOW_CONDITION_P_INTERNAL, LispNames.OWN_STANDARD_P_INTERNAL,
				LispNames.PROCESS_ALIVE_P_INTERNAL, LispNames.PROCESS_PID_INTERNAL, LispNames.PROCESS_WAIT_INTERNAL,
				LispNames.SWANK_STOP, LispNames.THREAD_NAME_INTERNAL }) {
			add(rows, internal(name), 1, 1);
		}
		for (String name : new String[] { LispNames.ARRAY_JAVA_COMPONENT, LispNames.FIND_SYMBOL_STATUS,
				LispNames.WARN_INTERNAL }) {
			add(rows, name, 1, 2);
		}
		for (String name : new String[] { LispNames.HTTP_SERVER_STOP, LispNames.MACROEXPAND_ALL_INTERNAL }) {
			add(rows, internal(name), 1, 2);
		}
		for (String name : new String[] { LispNames.MOP_MAKE_INSTANCE, LispNames.OBJ_IS, LispNames.OBJ_NEW,
				LispNames.OBJ_WHICH, LispNames.READ_FROM_STRING_END, LispNames.STRING_DOWNCASE_PIECE,
				LispNames.STRING_UPCASE_PIECE }) {
			add(rows, name, 1, NativeCallShapes.UNBOUNDED);
		}
		for (String name : new String[] { LispNames.ARITY_MISSING_MESSAGE_INTERNAL, LispNames.ARRAY_ADOPT_ELEMENT_TYPE,
				LispNames.ARRAY_ALIKE, LispNames.ARRAY_BECOME, LispNames.ARRAY_TYPE_P_INTERNAL,
				LispNames.ASDF_CHECK_IMAGE_BUILD_INTERNAL, LispNames.ASDF_LOAD_COMPONENT_INTERNAL,
				LispNames.ASDF_SEARCH_PATH_LOCATE_INTERNAL, LispNames.CHANGE_CLASS_ADDED_SLOTS,
				LispNames.CHECK_COUNT_INTERNAL, LispNames.CHECK_LIST_INTERNAL, LispNames.CHECK_SEQUENCE_INTERNAL,
				LispNames.CHECK_STRING_INTERNAL, LispNames.CHECK_SYMBOL_INTERNAL, LispNames.ELT_CELL,
				LispNames.ELT_INDEX, LispNames.FILE_ACCESS_INTERNAL, LispNames.FILE_SET_MODE_INTERNAL,
				LispNames.FILE_SPACE_INTERNAL, LispNames.FILE_STAT_INTERNAL, LispNames.LOCAL_NICKNAME_REMOVE_INTERNAL,
				LispNames.MAKE_CONDITION_RUNTIME, LispNames.MAKE_HARD_LINK_INTERNAL, LispNames.MAKE_LINK_INTERNAL,
				LispNames.MASK_SIGNED_FIELD, LispNames.NO_SUCH_PACKAGE_INTERNAL, LispNames.OBJ_BECOME,
				LispNames.OBJ_SLOT_INDEX, LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL,
				LispNames.PRINT_CASED_INSTANCE_CHECK_INTERNAL, LispNames.PRINT_CASED_QUALIFIER_INTERNAL,
				LispNames.PRINT_CASED_TYPE_NAME_INTERNAL, LispNames.REGISTER_CLASS_METAOBJECT, LispNames.REMF_TAIL,
				LispNames.RENAME_FILE_INTERNAL, LispNames.SET_COMPILER_MACRO_FUNCTION, LispNames.SET_FILL_POINTER,
				LispNames.SET_FIND_CLASS, LispNames.SET_SYMBOL_FUNCTION_INTERNAL, LispNames.SHORTEST_DECIMAL,
				LispNames.SHORTEST_GENERAL, LispNames.SHORTEST_SCIENTIFIC, LispNames.SLOT_BOUNDP_RUNTIME,
				LispNames.SLOT_HELD_P_INTERNAL, LispNames.SLOT_VALUE_RUNTIME, LispNames.STRING_CODE,
				LispNames.STRING_CONCAT, LispNames.STRING_JOIN, LispNames.STRING_ORDER, LispNames.SUBTYPEP_VALID,
				MethodCombinations.QUALIFIERS_MATCH }) {
			add(rows, name, 2, 2);
		}
		for (String name : new String[] { LispNames.CONDITION_NOTIFY_INTERNAL, LispNames.HTTP_SERVER_FINISH,
				LispNames.HTTP_SERVER_HOLD, LispNames.HTTP_SERVER_WRITE, LispNames.PROCESS_TERMINATE_INTERNAL,
				LispNames.STREAM_NEW_INTERNAL, LispNames.SWANK_LISTEN, LispNames.SWANK_SERVE,
				LispNames.TCP_SHUTDOWN_INTERNAL, LispNames.TCP_SOCKET_INTERNAL }) {
			add(rows, internal(name), 2, 2);
		}
		add(rows, LispNames.STRICT_MATH_INTERNAL, 2, 3);
		add(rows, LispNames.CHECK_CHARACTER_INTERNAL, 2, 3);
		add(rows, LispNames.ASET, 2, NativeCallShapes.UNBOUNDED);
		for (String name : new String[] { LispNames.ASDF_RUN_RECORDED_TEST_OP_INTERNAL, LispNames.CHANGE_CLASS_RUNTIME,
				LispNames.CHECK_BOUNDS_INTERNAL, LispNames.CHECK_STREAM_INTERNAL, LispNames.DO_SYMBOLS_LIST_INTERNAL,
				LispNames.DUMP_IMAGE_PRIMITIVE, LispNames.FILE_MAKE_INTERNAL, LispNames.FILE_UNIX_INTERNAL,
				LispNames.LIST_AS_SEQUENCE_INTERNAL, LispNames.LOCAL_NICKNAME_ADD_INTERNAL, LispNames.MOP_FILL_SLOTS,
				LispNames.OPERAND_TYPE_ERROR_INTERNAL, LispNames.CHECK_STRING_SLOT_INTERNAL, LispNames.PUTHASH,
				LispNames.ROW_MAJOR_ASET, LispNames.SLOT_VALUE_SET_RUNTIME, LispNames.STRING_SPLIT,
				LispNames.SUBSTRING_INTERNAL, LispNames.SYMBOL_PRINT_BARE_P_INTERNAL }) {
			add(rows, name, 3, 3);
		}
		for (String name : new String[] { LispNames.CONDITION_WAIT_INTERNAL, LispNames.CONS_CAS_CAR_INTERNAL,
				LispNames.CONS_CAS_CDR_INTERNAL, LispNames.INFLATE_UPDATE_INTERNAL,
				LispNames.OCTETS_TO_STRING_REPLACING_INTERNAL, LispNames.PROCESS_STREAM_INTERNAL,
				LispNames.QUANTIZED_QUANT_INTERNAL, LispNames.QUANTIZED_SCALE_INTERNAL,
				LispNames.TCP_OPTION_INTERNAL }) {
			add(rows, internal(name), 3, 3);
		}
		add(rows, LispNames.ARITY_SURPLUS_MESSAGE_INTERNAL, 3, 4);
		add(rows, rontolisp(LispNames.TLS_LISTEN_P12), 3, 4);
		paired(rows, internal(LispNames.HTTP_SERVER_START), 3, 5);
		for (String name : new String[] { LispNames.FILE_SET_OWNER_INTERNAL, LispNames.FILE_SET_TIMES_INTERNAL,
				LispNames.FIXED_DECIMAL, LispNames.READ_SEQUENCE_CHARS, LispNames.READ_SEQUENCE_PACKED,
				LispNames.SORT_BY_KEYS, LispNames.STRING_COUNT, LispNames.WRITE_SEQUENCE_PACKED }) {
			add(rows, name, 4, 4);
		}
		for (String name : new String[] { LispNames.HTTP_SERVER_HEAD, LispNames.INFLATE_DICTIONARY_INTERNAL,
				LispNames.INFLATE_INPUT_INTERNAL, LispNames.INFLATE_INTO_INTERNAL,
				LispNames.TCP_CONNECT_SOCKET_INTERNAL }) {
			add(rows, internal(name), 4, 4);
		}
		for (String name : new String[] { LispNames.HOST_STUB_CLASS_INTERNAL, LispNames.TCP_READ_SOME_INTERNAL }) {
			add(rows, internal(name), 5, 5);
		}
		add(rows, LispNames.STRING_SEARCH, 6, 6);
		add(rows, internal(LispNames.LAUNCH_PROGRAM_INTERNAL), 6, 6);
		// One operand past the plain call: a defstruct accessor's FAILURE form, evaluated
		// only when the object is no instance, and the quoted head of the place a string
		// store reports under.
		add(rows, LispNames.OBJ_REF, 2, 3);
		add(rows, LispNames.OBJ_SET, 3, 4);
		add(rows, LispNames.SCHAR_SET, 3, 4);
		// The operator a value of no designator type reports under, the compile paths'
		// coercions pass.
		add(rows, LispNames.STRING_RAW, 1, 2);
		return Map.copyOf(rows);
	}

	private static void add(Map<String, NativeCallShapes.Row> rows, String name, int min, int max) {
		put(rows, new NativeCallShapes.Row(name, min, max, false));
	}

	// The minimum, or the minimum plus one keyword/value pair.
	private static void paired(Map<String, NativeCallShapes.Row> rows, String name, int min, int max) {
		put(rows, new NativeCallShapes.Row(name, min, max, true));
	}

	private static void put(Map<String, NativeCallShapes.Row> rows, NativeCallShapes.Row row) {
		if (rows.put(row.name(), row) != null) {
			throw new IllegalStateException(row.name() + " is listed twice");
		}
	}

	// A rontolisp:: internal, bound under its internal spelling.
	private static String internal(String member) {
		return PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member);
	}

	// A rontolisp: external.
	private static String rontolisp(String member) {
		return PackageRegistry.qualify(LispNames.RONTOLISP_PKG, member);
	}

}
