package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.ClackEnv;
import org.jspecify.annotations.Nullable;

/**
 * Builds the JVM-backend runtime for the {@code rontolisp:http-handler} directive. The
 * generated program class itself implements
 * {@code am.ik.rontolisp.runtime.RontoHttpServer.Handler} (the same mechanism as the
 * tls-connect trust-all {@code X509TrustManager}: the backend cannot emit an anonymous
 * class, so the program class takes on the interface), the directive stores the compiled
 * handler funcref in the {@code _httpHandlerFn} static field and calls
 * {@code RontoHttpServer.serve(port, new Prog())}.
 *
 * <p>
 * Since the Clack cutover the injected {@code handle(Request)} method is thin glue: a
 * compiled http-handler class is not standalone anyway (it needs the rontolisp jar on the
 * runtime classpath), so the Clack environment is built by
 * {@code RontoHttpClack.buildEnv} -- real Java, the backend's host language -- and the
 * response marshalled back by its {@code toResponse}. The emitted bytecode keeps only
 * what must be bytecode, because it calls into the generated class itself:
 *
 * <ul>
 * <li>the {@code :raw-body} construction -- the default asynchronous stream via the async
 * runtime helpers, or (under {@code :raw-body :buffered}, a compile-time constant scanned
 * off the program by {@code ClackEnv.usesBufferedBody}) the COMPILED
 * {@code %http-body-stream} Gray instance, the same construction the WASM component
 * uses;</li>
 * <li>the handler dispatch through {@code _invoke_1} + {@code _await} (an async-defun
 * handler returns a future; each request runs on its own virtual thread);</li>
 * <li>the direct call to the compiled {@code %http-normalize-socket} (http-server.lisp),
 * whose delayed-response arm must {@code funcall} back into compiled code, and whose
 * streaming writer sends each chunk through the exchange being dispatched -- a direct
 * INVOKESTATIC, so the {@code --optimize} class shaker sees the edge from its
 * {@code handle} root and keeps the normalizer chain;</li>
 * <li>the {@code _drain_body} pass over the triple's body (a proxied fetch stream body
 * drains to its quoted concatenation).</li>
 * </ul>
 */
final class JvmHttpHandlerRuntimeBuilder {

	/** The internal name of the interpreter-shared HTTP server support class. */
	private static final String SUPPORT_CLASS = "am/ik/rontolisp/runtime/RontoHttpServer";

	/** The internal name of the JVM-backend Clack glue class. */
	private static final String RUNTIME_CLASS = "am/ik/rontolisp/runtime/RontoHttpClack";

	private JvmHttpHandlerRuntimeBuilder() {
	}

	/**
	 * The class files of {@code am.ik.rontolisp.runtime} that travel BESIDE a compiled
	 * program that serves -- {@link #SUPPORT_CLASS} and {@link #RUNTIME_CLASS} with their
	 * nested types, plus the two declarations they read (the environment key set and the
	 * hash-table shape). This is the whole runtime closure of an emitted
	 * {@code handle(Request)}: those classes import nothing but {@code java.base} and
	 * {@code jdk.httpserver}, which is what lets a served program run on a bare
	 * {@code java -cp .} instead of needing the rontolisp jar on its classpath.
	 *
	 * <p>
	 * The list must follow the package: a class added to the closure and not added here
	 * is a {@code NoClassDefFoundError} in the consumer, not an error at compile time --
	 * which is why {@code JvmHttpHandlerTravellingRuntimeTest} recomputes the closure
	 * from the emitted class and fails when the two disagree.
	 */
	static final List<String> RUNTIME_CLASS_FILES = List.of("am/ik/rontolisp/runtime/RontoHttpServer.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$Handler.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$Header.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$Request.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$Reply.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$Response.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$ServerException.class",
			"am/ik/rontolisp/runtime/RontoHttpServer$StoppableServer.class",
			"am/ik/rontolisp/runtime/RontoHttpClack.class", "am/ik/rontolisp/runtime/RontoClackEnv.class",
			"am/ik/rontolisp/runtime/RontoHashTable.class", "am/ik/rontolisp/runtime/RontoHashTable$Entry.class",
			"am/ik/rontolisp/runtime/RontoHashTable$Flat.class", "am/ik/rontolisp/runtime/RontoHashTable$Trie.class",
			"am/ik/rontolisp/runtime/RontoHashTable$Node.class", "am/ik/rontolisp/runtime/RontoHashTable$VNode.class");

	/**
	 * Reads {@link #RUNTIME_CLASS_FILES} off the compiler's own classpath.
	 * @return each class file's path within an output tree (or jar), mapped to its bytes
	 */
	static Map<String, byte[]> runtimeClassFiles() {
		return JvmRuntimeClassFiles.read(RUNTIME_CLASS_FILES);
	}

	/**
	 * The THIRD travelling list ({@code .kb/jvm-export.md}, "What travels"): the servlet
	 * transport a {@code -o app.war} output carries in addition to
	 * {@link #RUNTIME_CLASS_FILES}. Reached ONLY by a war compile
	 * ({@code JvmLispCompiler.servlet}), so no {@code .class} or {@code .jar} output ever
	 * gains these classes' {@code jakarta.servlet} reference -- the one sanctioned
	 * exception to the runtime package importing nothing outside {@code java.base},
	 * satisfied by definition: a war runs in a servlet container, and a container without
	 * {@code jakarta.servlet} is not a container.
	 */
	static final List<String> WAR_RUNTIME_CLASS_FILES = List.of("am/ik/rontolisp/runtime/RontoHttpServlet.class",
			"am/ik/rontolisp/runtime/RontoHttpServletInitializer.class");

	/**
	 * Reads {@link #WAR_RUNTIME_CLASS_FILES} off the compiler's own classpath.
	 * @return each class file's path within the war's {@code WEB-INF/classes}, mapped to
	 * its bytes
	 */
	static Map<String, byte[]> warRuntimeClassFiles() {
		return JvmRuntimeClassFiles.read(WAR_RUNTIME_CLASS_FILES);
	}

	/** The ready-to-emit {@code handle(Request)} method body. */
	record HandleMethod(Utf8Entry name, Utf8Entry desc, MethodCode code) {
	}

	/**
	 * Everything the compiler and the directive-site compiler need: the interface to
	 * implement, the handler-funcref field, the {@code serve} entry point, the program
	 * class no-arg construction refs and the injected {@code handle} method body.
	 */
	record HttpHandlerRuntime(ClassEntry handlerInterface, Utf8Entry handlerFieldName, Utf8Entry handlerFieldDesc,
			FieldRefEntry handlerField, MethodRefEntry serve, ClassEntry progClass, MethodRefEntry progInit,
			HandleMethod handle) {
	}

	/**
	 * Builds the constant-pool entries and the {@code handle} method body.
	 * @param cp the constant pool
	 * @param thisClass the generated class
	 * @param objectArrayClass {@code [Ljava/lang/Object;}
	 * @param stringLength {@code String.length()}
	 * @param stringConcat {@code String.concat(String)}
	 * @param bufferBody the program's {@code :raw-body} mode (a compile-time constant --
	 * one handler slot, one mode)
	 * @param defun the compiled defun of a qualified name, or {@code null} when the
	 * program has none
	 * @return the runtime refs and method body
	 */
	static HttpHandlerRuntime build(ConstantPool cp, ClassEntry thisClass, ClassEntry objectArrayClass,
			MethodRefEntry stringLength, MethodRefEntry stringConcat, boolean bufferBody,
			Function<String, JvmLispCompiler.@Nullable FunctionInfo> defun) {
		ClassEntry handlerInterface = cp.classEntry(SUPPORT_CLASS + "$Handler");
		ClassEntry requestClass = cp.classEntry(SUPPORT_CLASS + "$Request");
		ClassEntry supportClass = cp.classEntry(SUPPORT_CLASS);
		ClassEntry runtimeClass = cp.classEntry(RUNTIME_CLASS);
		MethodRefEntry serve = cp.methodRef(supportClass, "serve", "(IL" + SUPPORT_CLASS + "$Handler;)V");

		// The async runtime helpers (forced on whenever http-handler is used): the
		// default request body streams in, the handler's future is awaited, a stream
		// response body drains out.
		MethodRefEntry makeStream = cp.methodRef(thisClass, JvmAsyncRuntimeBuilder.MAKE_STREAM_METHOD,
				JvmAsyncRuntimeBuilder.MAKE_STREAM_DESC);
		MethodRefEntry streamWrite = cp.methodRef(thisClass, JvmAsyncRuntimeBuilder.STREAM_WRITE_METHOD,
				JvmAsyncRuntimeBuilder.STREAM_WRITE_DESC);
		MethodRefEntry streamClose = cp.methodRef(thisClass, JvmAsyncRuntimeBuilder.STREAM_CLOSE_METHOD,
				JvmAsyncRuntimeBuilder.UNARY_DESC);
		MethodRefEntry awaitHelper = cp.methodRef(thisClass, JvmAsyncRuntimeBuilder.AWAIT_METHOD,
				JvmAsyncRuntimeBuilder.AWAIT_DESC);
		MethodRefEntry drainBody = cp.methodRef(thisClass, JvmAsyncRuntimeBuilder.DRAIN_BODY_METHOD,
				JvmAsyncRuntimeBuilder.UNARY_DESC);

		// The compiled http-server.lisp entry points, called directly (they are methods
		// of this same generated class; the splice guarantees their presence in every
		// serving program, and the direct call is the shaker-visible edge).
		LibraryCall normalizeResponse = LibraryCall.of(cp, thisClass, ClackEnv.NORMALIZE_SOCKET, defun);
		// The request body crosses as OCTETS -- RontoHttpClack.bodyOctets and
		// bufferedBody answer the byte[] vector -- for both :raw-body modes: the buffered
		// Gray stream is a byte stream and stores them as they are (encoding a decoded
		// body doubled every octet >= #x80 of a binary POST), and the default
		// asynchronous stream is an octet stream on every backend, one settled chunk
		// here.
		MethodRefEntry bodyOctets = cp.methodRef(runtimeClass, "bodyOctets", "(L" + SUPPORT_CLASS + "$Request;)[B");
		MethodRefEntry buildEnv = cp.methodRef(runtimeClass, "buildEnv",
				"(L" + SUPPORT_CLASS + "$Request;Ljava/lang/Object;)Ljava/lang/Object;");
		MethodRefEntry toResponse = cp.methodRef(runtimeClass, "toResponse",
				"(Ljava/lang/Object;Ljava/lang/Object;)L" + SUPPORT_CLASS + "$Response;");

		Utf8Entry handlerFieldName = cp.utf8Entry("_httpHandlerFn");
		Utf8Entry handlerFieldDesc = cp.utf8Entry("Ljava/lang/Object;");
		FieldRefEntry handlerField = cp.fieldRef(thisClass, handlerFieldName, handlerFieldDesc);
		MethodRefEntry progInit = cp.methodRef(thisClass, "<init>", "()V");
		MethodRefEntry invoke1 = cp.methodRef(thisClass, JvmRuntimeBuilder.dispatcherName(1, false),
				JvmRuntimeBuilder.dispatcherDesc(1, false));

		// handle(Request): slots 0 this, 1 request, 2 rawBody, 3 body text scratch /
		// env, 4 result / triple, 5 drained body.
		MethodCode a = new MethodCode();
		if (bufferBody) {
			// rawBody = %http-body-stream(bufferedBody(request)) -- the compiled Gray
			// instance over the octets as they came, or nil for a request without a
			// body (an EMPTY body a Content-Length frames is still a stream).
			LibraryCall bodyStream = LibraryCall.of(cp, thisClass, ClackEnv.BODY_STREAM, defun);
			MethodRefEntry bufferedBody = cp.methodRef(runtimeClass, "bufferedBody",
					"(L" + SUPPORT_CLASS + "$Request;)Ljava/lang/Object;");
			a.aload(1);
			a.invokestatic(bufferedBody);
			bodyStream.emit(a, cp, thisClass);
			a.astore(2);
		}
		else {
			// rawBody = the asynchronous stream: one settled octet chunk when the
			// request carries a body, an already-closed empty stream otherwise (its
			// first read observes end of stream) -- interpreter parity.
			a.invokestatic(makeStream);
			a.astore(2);
			a.aload(1);
			a.invokestatic(bodyOctets);
			a.astore(3);
			MethodCode.Label bodyEmpty = a.newLabel();
			a.aload(3);
			a.arraylength();
			a.ifeq(bodyEmpty); // no octets: no body
			a.aload(2);
			a.aload(3);
			a.invokestatic(streamWrite);
			a.pop();
			a.labelBinding(bodyEmpty);
			a.aload(2);
			a.invokestatic(streamClose);
			a.pop();
		}
		// env = RontoHttpClack.buildEnv(request, rawBody)
		a.aload(1);
		a.aload(2);
		a.invokestatic(buildEnv);
		a.astore(3);
		// result = _await(_invoke_1(_httpHandlerFn, env, 0))
		a.getstatic(handlerField);
		a.aload(3);
		a.iconst_0();
		a.invokestatic(invoke1);
		JvmTailBounce.unwrapRaw(a, cp, thisClass);
		a.invokestatic(awaitHelper);
		// triple = %http-normalize-socket(result)
		normalizeResponse.emit(a, cp, thisClass);
		a.astore(4);
		// drained = _drain_body(third(triple))
		a.aload(4);
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.checkcast(objectArrayClass);
		a.loadConstant(1);
		a.aaload();
		a.checkcast(objectArrayClass);
		a.loadConstant(0);
		a.aaload();
		a.invokestatic(drainBody);
		a.astore(5);
		// return RontoHttpClack.toResponse(triple, drained)
		a.aload(4);
		a.aload(5);
		a.invokestatic(toResponse);
		a.areturn();

		HandleMethod handle = new HandleMethod(cp.utf8Entry("handle"),
				cp.utf8Entry("(L" + SUPPORT_CLASS + "$Request;)L" + SUPPORT_CLASS + "$Response;"), a);
		return new HttpHandlerRuntime(handlerInterface, handlerFieldName, handlerFieldDesc, handlerField, serve,
				thisClass, progInit, handle);
	}

	/**
	 * A direct call into one compiled {@code http-server.lisp} defun of one argument, by
	 * the calling convention its method was given: a defun the tail-bounce analysis marks
	 * ({@link JvmTailBounce}) takes the value-tail depth after its argument and may
	 * answer a bounce, which the caller unwraps. Which defuns it marks depends on the
	 * whole program, so the convention is read off the compiled function rather than
	 * assumed -- a large program (tiny-routes) turned both entry points bounce-visible,
	 * and the unary call then named a method the class did not declare.
	 *
	 * @param method the defun's method
	 * @param bounces whether the method takes the depth and may answer a bounce
	 */
	private record LibraryCall(MethodRefEntry method, boolean bounces) {

		static LibraryCall of(ConstantPool cp, ClassEntry thisClass, String member,
				Function<String, JvmLispCompiler.@Nullable FunctionInfo> defun) {
			String name = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member);
			JvmLispCompiler.FunctionInfo fi = defun.apply(name);
			if (fi == null) {
				// Absent: the unary reference the class check reports as undeclared.
				return new LibraryCall(cp.methodRef(thisClass, cp.utf8Entry(JvmLispCompiler.mangleMethodName(name)),
						cp.utf8Entry(JvmAsyncRuntimeBuilder.UNARY_DESC)), false);
			}
			if (fi.paramCount() != 1 || fi.variadic() || fi.optionals() != 0) {
				throw new IllegalStateException(name + " must be a defun of exactly one argument");
			}
			return new LibraryCall(fi.methodref(), fi.bounceVisible());
		}

		void emit(MethodCode a, ConstantPool cp, ClassEntry thisClass) {
			if (this.bounces) {
				a.loadConstant(0);
			}
			a.invokestatic(this.method);
			if (this.bounces) {
				JvmTailBounce.unwrapRaw(a, cp, thisClass);
			}
		}

	}

}
