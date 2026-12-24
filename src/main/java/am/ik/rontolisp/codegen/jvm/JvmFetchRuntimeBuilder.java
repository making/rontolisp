package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.ArrayList;
import java.util.List;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.compiler.FetchResponseShape;
import am.ik.rontolisp.runtime.RontoFetch;

/**
 * Builds the JVM bytecode for the {@code rontolisp:fetch} built-in, emitted as a
 * {@code private static} method into the generated standalone {@code .class}.
 * {@code _fetch(Object url, Object options)} reads the options and hands the request to
 * {@link RontoFetch#start}, which <em>starts</em> it (JavaScript {@code fetch}-style) and
 * answers a future settling ONCE to the response plist -- so every await answers the same
 * plist -- or failing when the request cannot be built or sent: every failure but the
 * method surfaces at the await.
 *
 * <p>
 * The optional {@code options} argument is a property list; {@code :method} (default
 * {@code "GET"}; one of GET/HEAD/POST/PUT/DELETE/OPTIONS/PATCH, matched
 * case-insensitively and sent in canonical upper case -- anything else throws AT THE
 * CALL), {@code :headers} (a request-header alist), {@code :body} (a request body, a
 * string or octets) and the two timeouts, {@code :connect-timeout} and
 * {@code :first-byte-timeout} (milliseconds), are recognized; the transport takes the
 * last three as written and refuses, at the call, what they cannot be. What a value is in
 * the program's own array representation is resolved here: a mutable character vector
 * rendered through {@code _strv}, a vector that only remembers {@code (unsigned-byte 8)}
 * packed ({@code _fetchOctets}). {@link FetchResponseShape#defaultUserAgent()} is baked
 * in at codegen time and set by the transport when the caller's fields name no
 * user-agent. The transport class travels with the compiled output
 * ({@link #RUNTIME_CLASS_FILES}).
 */
final class JvmFetchRuntimeBuilder {

	/** The emitted {@code _fetch} method name. */
	static final String METHOD_NAME = "_fetch";

	/** The {@code _fetch} method descriptor. */
	static final String METHOD_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	/**
	 * {@code _fetchOctets(Object v) -> Object}: a vector of element type
	 * {@code (unsigned-byte 8)} that is a general array -- one with a fill pointer, an
	 * adjustable or a displaced one -- as the {@code byte[]} of its active elements; any
	 * other value as it is.
	 */
	static final String OCTETS_NAME = "_fetchOctets";

	static final String OCTETS_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	/**
	 * {@code _fetchString(Object v, String message) -> String}: a string value (a
	 * quote-framed runtime string, or a mutable character vector rendered through
	 * {@code _strv}) as its inner text; anything else throws {@code RuntimeException}
	 * with {@code message}. One helper serves the URL, the method and each header's name
	 * and value, so each refusal is checked in one place.
	 */
	static final String STRING_NAME = "_fetchString";

	static final String STRING_DESC = "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/String;";

	/** The transport class {@code _fetch} calls, in internal form. */
	static final String TRANSPORT_CLASS = "am/ik/rontolisp/runtime/RontoFetch";

	/** {@link RontoFetch#start}'s descriptor. */
	static final String TRANSPORT_START_DESC = "(Ljava/lang/String;Ljava/lang/String;Ljava/util/List;"
			+ "Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	/**
	 * The runtime class files a program that fetches carries beside it: the transport,
	 * the subscriber pumping a reply's body into its stream as it arrives, and the future
	 * the transport answers.
	 */
	static final List<String> RUNTIME_CLASS_FILES = List.of(TRANSPORT_CLASS + ".class",
			TRANSPORT_CLASS + "$BodyPump.class", JvmAsyncRuntimeBuilder.FUTURE_CLASS + ".class");

	private JvmFetchRuntimeBuilder() {
	}

	/** A ready-to-emit method body. */
	record FetchMethod(Utf8Entry name, Utf8Entry desc, MethodCode code) {
	}

	/**
	 * Builds the {@code _fetch} and {@code _fetchOctets} method bodies ({@code _await}
	 * lives in the async runtime) and the constant-pool entries they reference. A program
	 * that fetches holds octet vectors, its replies' bodies, so its class always has the
	 * array runtime they call.
	 * @param cp the constant pool
	 * @param thisClass the generated program class
	 * @param objectArrayClass {@code [Ljava/lang/Object;}
	 * @param stringClass {@code java/lang/String}
	 * @param stringLength {@code String.length()}
	 * @param stringSubstring {@code String.substring(II)}
	 * @return the method bodies
	 */
	static List<FetchMethod> build(ConstantPool cp, ClassEntry thisClass, ClassEntry objectArrayClass,
			ClassEntry stringClass, MethodRefEntry stringLength, MethodRefEntry stringSubstring) {
		// The transport builds the response plist in its own key order; the shape every
		// backend derives from the http-plist WIT record must still be that order, or the
		// compile fails here rather than a key going missing at run time.
		List<String> keywords = FetchResponseShape.responseFields()
			.stream()
			.map(FetchResponseShape.Field::keyword)
			.toList();
		if (!keywords.equals(RontoFetch.RESPONSE_KEYWORDS)) {
			throw new IllegalStateException("The JVM fetch transport builds the response plist "
					+ RontoFetch.RESPONSE_KEYWORDS + ", but the response shape is " + keywords);
		}
		// --- the transport (runtime/RontoFetch, which travels with the class) ---
		ClassEntry fetchClass = cp.classEntry(TRANSPORT_CLASS);
		MethodRefEntry fetchStart = cp.methodRef(fetchClass, "start", TRANSPORT_START_DESC);
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		MethodRefEntry arrayListInit = cp.methodRef(arrayListClass, "<init>", "()V");
		MethodRefEntry arrayListAdd = cp.methodRef(arrayListClass, "add", "(Ljava/lang/Object;)Z");

		MethodRefEntry stringEqualsIgnoreCase = cp.methodRef(stringClass, "equalsIgnoreCase", "(Ljava/lang/String;)Z");

		MethodRefEntry strvRef = cp.methodRef(thisClass, JvmArrayRuntimeBuilder.STRV, JvmArrayRuntimeBuilder.STRV_DESC);
		MethodRefEntry octetsRef = cp.methodRef(thisClass, OCTETS_NAME, OCTETS_DESC);
		ClassEntry runtimeExceptionClass = cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry runtimeExceptionInit = cp.methodRef(runtimeExceptionClass, "<init>", "(Ljava/lang/String;)V");

		StringEntry userAgentValue = cp.stringEntry(FetchResponseShape.defaultUserAgent());

		StringEntry methodKey = cp.stringEntry(":method");
		StringEntry headersKey = cp.stringEntry(":headers");
		StringEntry bodyKey = cp.stringEntry(":body");
		StringEntry connectTimeoutKey = cp.stringEntry(":connect-timeout");
		StringEntry firstByteTimeoutKey = cp.stringEntry(":first-byte-timeout");
		MethodRefEntry fetchStringRef = cp.methodRef(thisClass, STRING_NAME, STRING_DESC);
		MethodRefEntry unsupportedMethodRef = cp.methodRef(fetchClass, "unsupportedMethod",
				"(Ljava/lang/String;)Ljava/lang/RuntimeException;");
		StringEntry urlMsg = cp.stringEntry(RontoFetch.URL_REFUSAL);
		StringEntry optionsMsg = cp.stringEntry(RontoFetch.OPTIONS_REFUSAL);
		StringEntry methodMsg = cp.stringEntry(RontoFetch.METHOD_REFUSAL);
		StringEntry headersMsg = cp.stringEntry(RontoFetch.HEADERS_REFUSAL);
		// The supported HTTP methods, in canonical (upper-case) form. The request is sent
		// with the canonical spelling regardless of the case the caller used.
		String[] methods = { "GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "PATCH" };
		StringEntry[] methodConsts = new StringEntry[methods.length];
		for (int i = 0; i < methods.length; i++) {
			methodConsts[i] = cp.stringEntry(methods[i]);
		}

		// Local slots: 0 url, 1 options, 3 cursor, 4 options value cell, 9 request
		// headers, 10 method value, 11 plist cursor, 15 request-body value, 16 canonical
		// method (String), 17 method scratch (unquoted String),
		// 19 flattened request fields (ArrayList), 20 the current field pair,
		// 21 the connect timeout, 22 the first-byte timeout (each as written: the
		// transport refuses what is no positive integer, at this call).
		MethodCode a = new MethodCode();

		// --- the URL into slot 0: a string, refused at the call otherwise ---
		a.aload(0);
		a.ldc(urlMsg);
		a.invokestatic(fetchStringRef);
		a.astore(0);

		// --- the options (slot 1): nil or a proper property list of even length ---
		a.aload(1);
		a.astore(3);
		MethodCode.Label optionsLoop = a.newLabel();
		MethodCode.Label optionsEnd = a.newLabel();
		MethodCode.Label optionsBad = a.newLabel();
		a.labelBinding(optionsLoop);
		a.aload(3);
		a.ifnull(optionsEnd);
		a.aload(3);
		a.instanceOf(objectArrayClass);
		a.ifeq(optionsBad);
		a.aload(3);
		a.checkcast(objectArrayClass);
		a.iconst_1();
		a.aaload();
		a.astore(4);
		a.aload(4);
		a.instanceOf(objectArrayClass);
		a.ifeq(optionsBad);
		a.aload(4);
		a.checkcast(objectArrayClass);
		a.iconst_1();
		a.aaload();
		a.astore(3);
		a.goto_(optionsLoop);
		a.labelBinding(optionsBad);
		a.new_(runtimeExceptionClass);
		a.dup();
		a.ldc(optionsMsg);
		a.invokespecial(runtimeExceptionInit);
		a.athrow();
		a.labelBinding(optionsEnd);

		// --- options parsing: method (10), request headers (9), request body (15) ---
		// Keyword-argument matching is case-insensitive (the reader upcases source
		// keywords to :METHOD/:HEADERS/:BODY).
		emitPlistGet(a, methodKey, 11, 10, objectArrayClass, stringClass, stringEqualsIgnoreCase);
		emitPlistGet(a, headersKey, 11, 9, objectArrayClass, stringClass, stringEqualsIgnoreCase);
		emitPlistGet(a, bodyKey, 11, 15, objectArrayClass, stringClass, stringEqualsIgnoreCase);
		emitPlistGet(a, connectTimeoutKey, 11, 21, objectArrayClass, stringClass, stringEqualsIgnoreCase);
		emitPlistGet(a, firstByteTimeoutKey, 11, 22, objectArrayClass, stringClass, stringEqualsIgnoreCase);

		// --- resolve the canonical method into slot 16: nil defaults to GET, otherwise
		// it
		// must be a string matching one of the supported methods (case-insensitively).
		// ---
		MethodCode.Label methodDone = a.newLabel();
		a.aload(10);
		MethodCode.Label methodGiven = a.newLabel();
		a.ifnonnull(methodGiven);
		a.ldc(methodConsts[0]); // "GET"
		a.astore(16);
		a.goto_(methodDone);
		a.labelBinding(methodGiven);
		a.aload(10);
		a.ldc(methodMsg);
		a.invokestatic(fetchStringRef); // [methodStr]
		a.astore(17);
		for (StringEntry m : methodConsts) {
			MethodCode.Label next = a.newLabel();
			a.aload(17);
			a.ldc(m);
			a.invokevirtual(stringEqualsIgnoreCase); // [bool]
			a.ifeq(next);
			a.ldc(m);
			a.astore(16);
			a.goto_(methodDone);
			a.labelBinding(next);
		}
		// none matched: throw RontoFetch.unsupportedMethod(method)
		a.aload(17);
		a.invokestatic(unsupportedMethodRef);
		a.athrow();
		a.labelBinding(methodDone);

		// --- the request-header alist (slot 9) flattened into name, value, ... (slot 19)
		a.new_(arrayListClass);
		a.dup();
		a.invokespecial(arrayListInit);
		a.astore(19);
		a.aload(9);
		a.astore(3); // cursor = request headers
		MethodCode.Label hLoop = a.newLabel();
		MethodCode.Label hEnd = a.newLabel();
		MethodCode.Label hBad = a.newLabel();
		a.labelBinding(hLoop);
		a.aload(3);
		a.ifnull(hEnd); // while cursor != null
		// cursor must be a cons; pair = ((Object[]) cursor)[0] must be a cons too
		a.aload(3);
		a.instanceOf(objectArrayClass);
		a.ifeq(hBad);
		a.aload(3);
		a.checkcast(objectArrayClass);
		a.loadConstant(0);
		a.aaload();
		a.astore(20);
		a.aload(20);
		a.instanceOf(objectArrayClass);
		a.ifeq(hBad);
		for (int part = 0; part < 2; part++) {
			a.aload(19);
			a.aload(20);
			a.checkcast(objectArrayClass);
			a.loadConstant(part);
			a.aaload();
			a.ldc(headersMsg);
			a.invokestatic(fetchStringRef); // [list, text]
			a.invokevirtual(arrayListAdd);
			a.pop();
		}
		// cursor = ((Object[]) cursor)[1]
		a.aload(3);
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.astore(3);
		a.goto_(hLoop);
		a.labelBinding(hBad);
		a.new_(runtimeExceptionClass);
		a.dup();
		a.ldc(headersMsg);
		a.invokespecial(runtimeExceptionInit);
		a.athrow();
		a.labelBinding(hEnd);

		// return RontoFetch.start(url, method, headers, body, defaultUserAgent,
		// connectTimeout, firstByteTimeout): the request starts NOW, and what comes back
		// is the future of the response plist. The body goes as the value it is, in the
		// two shapes the transport reads: a string rendered, octets packed.
		a.aload(0); // the URL, stripped by _fetchString
		a.aload(16);
		a.aload(19);
		a.aload(15);
		a.invokestatic(strvRef);
		a.invokestatic(octetsRef);
		a.ldc(userAgentValue);
		a.aload(21);
		a.aload(22);
		a.invokestatic(fetchStart);
		a.areturn();

		return List.of(new FetchMethod(cp.utf8Entry(METHOD_NAME), cp.utf8Entry(METHOD_DESC), a),
				new FetchMethod(cp.utf8Entry(OCTETS_NAME), cp.utf8Entry(OCTETS_DESC),
						buildOctets(cp, thisClass, objectArrayClass)),
				new FetchMethod(cp.utf8Entry(STRING_NAME), cp.utf8Entry(STRING_DESC),
						buildString(cp, stringClass, stringLength, stringSubstring, strvRef)));
	}

	// _fetchString(v, message): a string value as its inner text. A quote-framed
	// runtime String or a mutable character vector rendered through _strv; anything else
	// throws RuntimeException(message). Locals: 0 = v, 1 = message, 2 = normalized v.
	private static MethodCode buildString(ConstantPool cp, ClassEntry stringClass, MethodRefEntry stringLength,
			MethodRefEntry stringSubstring, MethodRefEntry strvRef) {
		ClassEntry runtimeExceptionClass = cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry runtimeExceptionInit = cp.methodRef(runtimeExceptionClass, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry stringCharAt = cp.methodRef(stringClass, "charAt", "(I)C");
		MethodCode s = new MethodCode();
		MethodCode.Label fail = s.newLabel();
		s.aload(0);
		s.invokestatic(strvRef);
		s.astore(2);
		s.aload(2);
		s.instanceOf(stringClass);
		s.ifeq(fail);
		s.aload(2);
		s.checkcast(stringClass);
		s.invokevirtual(stringLength);
		s.iconst_2();
		s.if_icmplt(fail);
		s.aload(2);
		s.checkcast(stringClass);
		s.iconst_0();
		s.invokevirtual(stringCharAt);
		s.loadConstant(34);
		s.if_icmpne(fail);
		s.aload(2);
		s.checkcast(stringClass);
		s.iconst_1();
		s.aload(2);
		s.checkcast(stringClass);
		s.invokevirtual(stringLength);
		s.iconst_1();
		s.isub();
		s.invokevirtual(stringSubstring);
		s.areturn();
		s.labelBinding(fail);
		s.new_(runtimeExceptionClass);
		s.dup();
		s.aload(1);
		s.invokespecial(runtimeExceptionInit);
		s.athrow();
		return s;
	}

	// _fetchOctets(v): an ArrayList with an Object[] header of rank 1 whose %array-alike
	// is a byte[] -- the element type, through a displaced chain -- fills that byte[]
	// with its elements up to the fill pointer. Locals: 0 = v, 1 = header, 2 = n,
	// 3 = the octets, 4 = i.
	private static MethodCode buildOctets(ConstantPool cp, ClassEntry thisClass, ClassEntry objectArrayClass) {
		ClassEntry arrayListClass = cp.classEntry("java/util/ArrayList");
		ClassEntry byteArrayClass = cp.classEntry("[B");
		ClassEntry longClass = cp.classEntry("java/lang/Long");
		ClassEntry numberClass = cp.classEntry("java/lang/Number");
		MethodRefEntry alIsEmpty = cp.methodRef(arrayListClass, "isEmpty", "()Z");
		MethodRefEntry alGet = cp.methodRef(arrayListClass, "get", "(I)Ljava/lang/Object;");
		MethodRefEntry longIntValue = cp.methodRef(longClass, "intValue", "()I");
		MethodRefEntry longValueOf = cp.methodRef(longClass, "valueOf", "(J)Ljava/lang/Long;");
		MethodRefEntry numberByteValue = cp.methodRef(numberClass, "byteValue", "()B");
		MethodRefEntry alike = cp.methodRef(thisClass, JvmArrayRuntimeBuilder.ALIKE, JvmArrayRuntimeBuilder.ALIKE_DESC);
		MethodRefEntry rmGet = cp.methodRef(thisClass, JvmArrayRuntimeBuilder.RM_GET,
				JvmArrayRuntimeBuilder.RM_GET_DESC);
		MethodCode a = new MethodCode();
		MethodCode.Label asItIs = a.newLabel();
		a.aload(0).instanceOf(arrayListClass).ifeq(asItIs);
		a.aload(0).checkcast(arrayListClass).invokevirtual(alIsEmpty).ifne(asItIs);
		a.aload(0).checkcast(arrayListClass).loadConstant(0).invokevirtual(alGet).astore(1);
		a.aload(1).instanceOf(objectArrayClass).ifeq(asItIs);
		a.aload(1).checkcast(objectArrayClass).astore(1);
		a.aload(1).loadConstant(0).aaload().checkcast(objectArrayClass).arraylength();
		a.loadConstant(1).if_icmpne(asItIs);
		JvmArrayRuntimeBuilder.emitActiveLength(a, longClass, objectArrayClass, longIntValue, 1, 2);
		a.aload(0).iload(2).i2l().invokestatic(longValueOf).invokestatic(alike).astore(3);
		a.aload(3).instanceOf(byteArrayClass).ifeq(asItIs);
		a.loadConstant(0).istore(4);
		MethodCode.Label loop = a.newBoundLabel();
		MethodCode.Label done = a.newLabel();
		a.iload(4).iload(2).if_icmpge(done);
		a.aload(3).checkcast(byteArrayClass).iload(4);
		a.aload(0).iload(4).loadConstant(1).iadd().invokestatic(rmGet);
		a.checkcast(numberClass).invokevirtual(numberByteValue).bastore();
		a.iinc(4, 1).goto_(loop);
		a.labelBinding(done);
		a.aload(3).areturn();
		a.labelBinding(asItIs);
		a.aload(0).areturn();
		return a;
	}

	/**
	 * Emits a property-list lookup. Walks {@code (k1 v1 k2 v2 ...)} held in local slot 1
	 * (the options argument), comparing each key (a keyword symbol = runtime String)
	 * against {@code key}; stores the matching value (or null) into {@code resultSlot},
	 * using {@code cursorSlot} as scratch.
	 */
	private static void emitPlistGet(MethodCode a, StringEntry key, int cursorSlot, int resultSlot,
			ClassEntry objectArrayClass, ClassEntry stringClass, MethodRefEntry stringEquals) {
		a.aload(1);
		a.astore(cursorSlot); // cursor = options
		a.aconst_null();
		a.astore(resultSlot);
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label end = a.newLabel();
		a.labelBinding(loop);
		a.aload(cursorSlot);
		a.ifnull(end);
		// key = car(cursor): a string (a keyword is a bare String; a non-string key is
		// skipped, as the interpreter's plistGet skips it)
		MethodCode.Label notMatch = a.newLabel();
		a.aload(cursorSlot);
		a.checkcast(objectArrayClass);
		a.loadConstant(0);
		a.aaload();
		a.instanceOf(stringClass);
		a.ifeq(notMatch);
		a.aload(cursorSlot);
		a.checkcast(objectArrayClass);
		a.loadConstant(0);
		a.aaload();
		a.checkcast(stringClass);
		a.ldc(key);
		a.invokevirtual(stringEquals); // [bool]
		a.ifeq(notMatch);
		// value = car(cdr(cursor))
		a.aload(cursorSlot);
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.checkcast(objectArrayClass);
		a.loadConstant(0);
		a.aaload();
		a.astore(resultSlot);
		a.goto_(end);
		a.labelBinding(notMatch);
		// cursor = cdr(cdr(cursor))
		a.aload(cursorSlot);
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.astore(cursorSlot);
		a.goto_(loop);
		a.labelBinding(end);
	}

}
