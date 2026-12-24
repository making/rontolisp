package am.ik.rontolisp.eval;

import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.FetchResponseShape;
import am.ik.rontolisp.compiler.HostBoundary;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;

/**
 * The {@code --host-fetch} lowering of {@code rontolisp:fetch} on a {@code --no-wasi}
 * reactor: the transport is an injected host import {@code env.fetch(request-json, body)
 * -> response-json} for the request and the reply HEAD — joined, under
 * {@link am.ik.rontolisp.compiler.HostBoundary#STREAMING}, by
 * {@code env.readResponseBody(ptr, cap) -> i32} for the reply BODY — and this class
 * generates the Lisp that carries {@code fetch}'s public contract across them: the
 * request/response JSON envelope derived from {@link FetchResponseShape}'s records (field
 * name = JSON key, in record order, never hand-written per host), the method and body
 * validation at fetch time, and the {@code (:status :headers :body)} result plist every
 * other backend answers.
 *
 * <p>
 * The REQUEST's body is the import's second argument, octets in linear memory whichever
 * the boundary ({@code :octets}: a string's UTF-8, a vector's own), never text of the
 * JSON: a JSON string has no form for octets but a character each, so a vector would be
 * made into a string, escaped and read back a character at a time, and a host that is
 * handed octets sends what every other backend does, no {@code Content-Type} of its own
 * added to a text.
 *
 * <p>
 * <strong>The plist's {@code :body} is a STREAM on both boundaries; what the boundary
 * decides is what feeds it.</strong> Under {@code --host-boundary=streaming} the body is
 * OUT OF BAND, through the import above: it used to ride the response envelope as one
 * JSON string, which cost the reply a full copy in linear memory before any Lisp ran,
 * made a BINARY reply impossible (the {@code :string} decoder is non-validating, so the
 * three octets {@code ff}/{@code fe}/{@code 41} came back as code point 0x1FE062 and two
 * NULs) and left a Worker unable to forward a streamed upstream response. The body import
 * is the mirror of the reactor's {@code env.readRequestBody} ({@link HttpReactorInliner})
 * — the {@code read(2)} shape, where the CALLER passes the buffer and the host answers a
 * count — so both directions of that reactor boundary say the same thing, and the pull
 * thunk over it rides the same reused buffer and chunk-boundary UTF-8 decode
 * ({@code %http-reactor-buffer} / {@code -chunk} / {@code -body-stream},
 * {@code .kb/clack.md}).
 *
 * <p>
 * Under {@code --host-boundary=envelope} the reply arrives whole, in the head's own
 * {@code "body"} key, and the import, the cursor and the reply-generation counter are all
 * gone with it — the key was always the documented fallback, so the collapse is the
 * already-live path rather than a second one. A program pays the copy and cannot carry
 * binary; in exchange it imports one host function and its host keeps no state at all,
 * which is what lets the build WRITE that host half ({@code compiler/HostGlueEmitter} --
 * what {@code env.fetch} DOES is then the same twenty lines in every program).
 * Re-evaluate the DEFAULT if the copy ever stops being the cheaper thing to pay for a
 * document-shaped reply — it is the split, not the envelope, that is the special case.
 *
 * <p>
 * The call returns a FUTURE like everywhere else — the defun body runs inside
 * {@code rontolisp:async-defun}, which on the reactor is the degenerate settled
 * {@code TYPE_P1_FUTURE}: the host import blocks the wasm stack (synchronously, or
 * suspended through JSPI), so the value is ready when the call returns and
 * {@code (rontolisp:await (rontolisp:fetch ...))} reads identically on every target.
 * Consequences of that degeneracy, documented as the flag's contract: started == settled,
 * so two fetch HEADS never overlap, and a transport failure BEFORE the head signals at
 * the CALL rather than at await (the Preview 1 async divergence,
 * {@code .kb/async-await.md}). What the SPLIT changes is what "settled" covers: the
 * future settles when the HEADERS arrive, so a failure mid-BODY signals at the DRAIN —
 * which is what the other three backends have always done. On the envelope boundary the
 * head IS the whole reply, so there is no mid-body to fail in and every failure is the
 * call's.
 *
 * <p>
 * <p>
 * The same request builder, method validation, header conversions, response parser and
 * body stream serve a second transport: a {@code --native} output's, where the runner
 * stub is the host and answers {@code rlhttp} imports instead of {@code env} ones
 * ({@link #processForRunner(List, boolean)}, {@link #runnerSource()}). There the request
 * is IN FLIGHT when {@code fetch} returns and the future settles at its first await, as
 * on the interpreter and the JVM -- so a transport failure signals at the await, not the
 * call.
 *
 * <p>
 * Consumers: {@code RontoLispCli} calls {@link #process(List, HostBoundary)} under
 * {@code --no-wasi --host-fetch} (before {@code UserMacroExpander}, so
 * {@code JsonLibrary} and the prelude pick up the splice's {@code json-parse} /
 * {@code json-stringify} / {@code plist-hash-table} call sites), and compiler tests
 * mirror it. The import rides the ordinary {@code rontolisp:wasm-import} synthetic-defun
 * machinery, appended after the program so a program's own import ordinals are unchanged
 * (the {@code --host-random} appended-LAST precedent); a variable of the lowering is
 * defined ahead of the program ({@link #spliced}). No splice happens when the program
 * never references {@code rontolisp:fetch}: a build that does not fetch still imports
 * nothing.
 */
public final class HostFetchLibrary {

	/** The import object entry the host must provide: {@code MODULE.FIELD}. */
	public static final String IMPORT_MODULE = FetchResponseShape.HOST_IMPORT_MODULE;

	/** The import object entry the host must provide: {@code MODULE.FIELD}. */
	public static final String IMPORT_FIELD = FetchResponseShape.HOST_IMPORT_FIELD;

	/**
	 * The reply BODY's own import, beside {@link #IMPORT_FIELD}:
	 * {@code (ptr, cap) -> i32}, "write up to cap octets of the body that the last
	 * {@code env.fetch} opened at ptr and answer how many; 0 is end of stream, a NEGATIVE
	 * count is a transport failure mid-body". The mirror of the reactor's
	 * {@code readRequestBody} — same {@code read(2)} shape, same {@code env} module.
	 */
	public static final String BODY_IMPORT_FIELD = FetchResponseShape.HOST_BODY_IMPORT_FIELD;

	// The supported methods, matching the interpreter/JVM runtimes and
	// WasmFetchCompiler's compile-time literal check (the fourth spelling of this
	// list; each backend validates where its fetch is built).
	private static final List<String> SUPPORTED_METHODS = List.of("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS",
			"PATCH");

	// One parse per SHAPE, not one per JVM: the shapes generate different source, and
	// several appear in one JVM (the test suite compiles them side by side). Keyed by
	// boundary AND the reentrant bit, because the streaming source differs under
	// --reentrant (the envelope one does not, and shares its entry).
	private static final Map<String, List<LispVal>> FORMS = new java.util.HashMap<>();

	private HostFetchLibrary() {
	}

	/**
	 * The compile-path pre-pass: when the program references {@code rontolisp:fetch},
	 * append the host-fetch lowering (the {@code env.fetch} wasm-import plus the envelope
	 * defuns). The program is returned unchanged otherwise — the zero-import contract of
	 * {@code --no-wasi} must not be spent on a program that never fetches.
	 * @param program the top-level forms
	 * @param boundary which shape of the reply body was asked for
	 * ({@code --host-boundary}): {@link HostBoundary#ENVELOPE} drops the
	 * {@code env.readResponseBody} import and the cursor behind it
	 * @return the program, with the lowering appended when it fetches
	 */
	public static List<LispVal> process(List<LispVal> program, HostBoundary boundary) {
		return process(program, boundary, false);
	}

	/**
	 * The {@code --reentrant}-aware overload of {@link #process(List, HostBoundary)}.
	 * @param program the top-level forms
	 * @param boundary which shape of the reply body was asked for
	 * @param reentrant whether the module overlaps calls on one instance
	 * ({@code --reentrant}): the streaming reply-body import then takes a leading
	 * {@code :int} REPLY ID -- minted by the host per fetch, carried back in the reply
	 * head's {@link FetchResponseShape#HOST_BODY_ID_KEY} -- so each body stream drains
	 * its own reply and the serialised boundary's one-cursor "superseded" counter does
	 * not exist. The envelope boundary carries no cursor and is unchanged by the flag.
	 * @return the program, with the lowering appended when it fetches
	 */
	public static List<LispVal> process(List<LispVal> program, HostBoundary boundary, boolean reentrant) {
		if (!referencesFetch(program)) {
			return program;
		}
		return spliced(program, forms(boundary, reentrant, HttpLibrary.namesTimeout(program)));
	}

	/**
	 * The program with a lowering of {@code fetch} around it: the imports and the
	 * functions after the program, whose own import ordinals are unchanged, and the
	 * variables ahead of it, as every spliced library's are. A top-level form of the
	 * program may fetch as the module loads, where a variable defined after the program
	 * has no value yet; and a start-up run where the program is compiled
	 * ({@link StartupImage}) takes nothing but definitions after the program's entry.
	 */
	private static List<LispVal> spliced(List<LispVal> program, List<LispVal> lowering) {
		List<LispVal> out = new java.util.ArrayList<>(program.size() + lowering.size());
		lowering.stream().filter(HostFetchLibrary::definesVariable).forEach(out::add);
		out.addAll(program);
		lowering.stream().filter(form -> !definesVariable(form)).forEach(out::add);
		return out;
	}

	private static boolean definesVariable(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFVAR.equals(head.name());
	}

	/**
	 * Whether any form references {@code rontolisp:fetch} (quoted data included: a
	 * designator that never becomes a call still costs nothing but the splice, and the
	 * unused defuns are pruned/shaken like any library's).
	 * @param program the top-level forms
	 * @return whether the program fetches
	 */
	public static boolean referencesFetch(List<LispVal> program) {
		for (LispVal form : program) {
			if (references(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean references(LispVal form) {
		while (form instanceof LispCons cons) {
			if (references(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		if (form instanceof LispSymbol sym) {
			PackageRegistry.QualifiedName qn = sym.qualifiedName();
			return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && LispNames.FETCH.equals(qn.member());
		}
		return false;
	}

	/**
	 * Returns the parsed lowering forms. The source is written in canonical shape
	 * (qualified {@code rontolisp} names, bare {@code cl} names), parsed once per
	 * boundary and cached.
	 * @param boundary which shape of the reply body was asked for
	 * @return the lowering forms
	 */
	public static List<LispVal> forms(HostBoundary boundary) {
		return forms(boundary, false);
	}

	/**
	 * The {@code --reentrant}-aware overload of {@link #forms(HostBoundary)}.
	 * @param boundary which shape of the reply body was asked for
	 * @param reentrant whether the module overlaps calls ({@code --reentrant})
	 * @return the lowering forms
	 */
	public static List<LispVal> forms(HostBoundary boundary, boolean reentrant) {
		return forms(boundary, reentrant, false);
	}

	// timed: the program names a timeout option (HttpLibrary.namesTimeout): its request
	// carries the first-byte deadline to the host, and a connect timeout is refused at
	// the call; a program naming none keeps the forms it had.
	private static List<LispVal> forms(HostBoundary boundary, boolean reentrant, boolean timed) {
		// The envelope source ignores the flag, so both spellings share one entry --
		// keyed on the shape that is really generated, not on the arguments.
		boolean withId = boundary.bodiesOutOfBand() && reentrant;
		String key = boundary.name() + (withId ? "-reentrant" : "") + (timed ? "-timed" : "");
		synchronized (FORMS) {
			return FORMS.computeIfAbsent(key, shape -> List
				.copyOf(LispReader.readAllFromString(source(boundary, reentrant, timed), Features.WASM_REACTOR)));
		}
	}

	/**
	 * The generated Lisp source. Public so the envelope-pinning test can assert the JSON
	 * keys against {@link FetchResponseShape}'s records instead of by eye.
	 * @param boundary which shape of the reply body was asked for
	 * @return the Lisp source of the lowering
	 */
	public static String source(HostBoundary boundary) {
		return source(boundary, false);
	}

	/**
	 * The {@code --reentrant}-aware overload of {@link #source(HostBoundary)}.
	 * @param boundary which shape of the reply body was asked for
	 * @param reentrant whether the module overlaps calls ({@code --reentrant})
	 * @return the Lisp source of the lowering
	 */
	public static String source(HostBoundary boundary, boolean reentrant) {
		return source(boundary, reentrant, false);
	}

	/**
	 * The lowering for a program that names a timeout option or names none.
	 * @param boundary which shape of the reply body was asked for
	 * @param reentrant whether the module overlaps calls ({@code --reentrant})
	 * @param timed whether the program names {@code :connect-timeout} or
	 * {@code :first-byte-timeout}: the request then carries the first-byte deadline,
	 * which the host's glue arms, and this transport refuses a connect timeout at the
	 * call
	 * @return the Lisp source of the lowering
	 */
	public static String source(HostBoundary boundary, boolean reentrant, boolean timed) {
		boolean withId = boundary.bodiesOutOfBand() && reentrant;
		StringBuilder src = new StringBuilder();
		src.append(";; Generated by HostFetchLibrary from FetchResponseShape -- the --host-fetch\n");
		src.append(";; lowering of rontolisp:fetch over the env.fetch host import.\n");
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-send :from \"")
			.append(IMPORT_MODULE)
			.append("\" :as \"")
			.append(IMPORT_FIELD)
			.append("\"\n                       :params '(:string :octets) :returns :string)\n");
		appendBody(src, boundary, withId);
		appendEnvelopeHelpers(src);
		appendRequestBuilder(src, false, timed);
		appendResponseParser(src, withId, false);
		src.append("""
				(rontolisp:async-defun rontolisp::%host-fetch-run (request-json body)
				  ;; The async frame is what makes fetch answer a future; the host call
				  ;; blocks the wasm stack (JSPI or a synchronous host), so the future is
				  ;; settled at creation and await never suspends.
				""");
		src.append(withId ? """
				  ;; What it settles to is the HEAD -- the body is still on the wire, and
				  ;; pulling it is what the stream below does, naming the reply id the
				  ;; head carried back. Each reply has its OWN host-side cursor, so
				  ;; nothing is superseded and no open-reply counter exists.
				""" : boundary.bodiesOutOfBand() ? """
				  ;; What it settles to is the HEAD -- the body is still on the wire, and
				  ;; pulling it is what the stream below does.
				  ;;
				  ;; A round trip OPENS a body: the host's read cursor moves to this
				  ;; reply, so any body left undrained from an earlier fetch is gone. The
				  ;; counter is how a stream over the old one finds out (see
				  ;; %host-fetch-pull) instead of silently reading this reply's octets.
				  (setq rontolisp::%host-fetch-open (+ rontolisp::%host-fetch-open 1))
				""" : """
				  ;; What it settles to is the WHOLE reply: the body rode the head's own
				  ;; "body" key, so nothing is left on the wire, no cursor exists to be
				  ;; superseded by the next fetch, and a failure can only be reported
				  ;; before the head -- which is where this backend reports one anyway.
				""");
		src.append("""
				  (rontolisp::%host-fetch-parse
				   (rontolisp::%host-fetch-send request-json body)))
				(defun rontolisp:fetch (url &optional options)
				  ;; The options are validated here, at fetch time, like every backend.
				  (rontolisp::%host-fetch-run
				   (rontolisp::%host-fetch-request url options)
				   (rontolisp::%host-fetch-octets (getf options :body))))
				""");
		return src.toString();
	}

	/**
	 * The {@code --native} compile-path pre-pass: when the program references
	 * {@code rontolisp:fetch}, append the RUNNER lowering -- the same request builder,
	 * method validation, header conversions, response parser and body stream as the
	 * reactor's, over the {@code rlhttp} imports the runner stub answers instead of a
	 * host's {@code env} pair ({@link #runnerSource()}). Unchanged otherwise: a program
	 * that never fetches imports nothing new and its module is byte-identical.
	 * @param program the top-level forms
	 * @param executable whether the module is a native executable's, whose runner also
	 * answers a scheduler's questions about its replies; a page running the module
	 * answers the three fetch imports alone
	 * @return the program, with the lowering appended when it fetches
	 */
	public static List<LispVal> processForRunner(List<LispVal> program, boolean executable) {
		if (!referencesFetch(program)) {
			return program;
		}
		return spliced(program,
				runnerForms(HttpLibrary.namesTimeout(program), executable && waitsAmongThreads(program)));
	}

	/**
	 * The parsed runner lowering, parsed once and cached.
	 * @return the lowering forms
	 */
	public static List<LispVal> runnerForms() {
		return runnerForms(false, false);
	}

	// timed: the program names a timeout option, so the request carries the two
	// deadlines to the runner; a program naming none keeps the forms it had. scheduled:
	// the program's threads wait for its replies among them (runnerSource).
	private static List<LispVal> runnerForms(boolean timed, boolean scheduled) {
		synchronized (FORMS) {
			return FORMS.computeIfAbsent("RUNNER" + (timed ? "-timed" : "") + (scheduled ? "-scheduled" : ""),
					shape -> List.copyOf(LispReader.readAllFromString(runnerSource(timed, scheduled), Features.WASM)));
		}
	}

	/**
	 * Whether the program's threads take turns on one stack and wait for its replies
	 * among them: the Java subset's request launched where a scheduler of the run time
	 * waits for its reply (java.lisp's {@code %java-http-launched}, a name
	 * {@code JavaResumable} writes and {@code java.lisp}, spliced later, defines).
	 */
	private static boolean waitsAmongThreads(List<LispVal> program) {
		for (LispVal form : program) {
			if (namesLaunched(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean namesLaunched(LispVal form) {
		while (form instanceof LispCons cons) {
			if (namesLaunched(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		if (form instanceof LispSymbol sym) {
			PackageRegistry.QualifiedName qn = sym.qualifiedName();
			return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && "%JAVA-HTTP-LAUNCHED".equals(qn.member());
		}
		return false;
	}

	/**
	 * The generated runner lowering: {@code rontolisp:fetch} over the runner's
	 * {@code rlhttp} imports ({@link FetchResponseShape#RUNNER_IMPORT_MODULE}).
	 *
	 * <p>
	 * Where the reactor's transport blocks the stack at the CALL until the head, the
	 * runner's answers a handle at once and serves the request on a thread of its own, so
	 * {@code fetch} returns with the request in flight -- as on the interpreter and the
	 * JVM: several requests overlap, and one whose future is never awaited is still sent.
	 * The future is a DEFERRED one ({@code rontolisp::%future-deferred}): Preview 1 has
	 * no scheduler to settle it, so it settles on its first {@code await}, which waits
	 * for the head there -- and that is where a transport failure (the head's error arm)
	 * signals, again as everywhere else. The closure keeps the head and the plist, so a
	 * second await answers the same plist, or signals the same failure.
	 *
	 * <p>
	 * The handle is an {@code :extern}: the runner releases the reply (its thread, its
	 * buffered octets) when the collector finds the handle dead, which happens once
	 * neither the future nor the body stream is reachable. The request carries the
	 * default User-Agent, since the transport is ours rather than a host's.
	 * @return the Lisp source of the lowering
	 */
	public static String runnerSource() {
		return runnerSource(false, false);
	}

	/**
	 * The runner lowering for a program that names a timeout option or names none, and
	 * whose threads wait for its replies among them or not.
	 *
	 * <p>
	 * A native executable whose threads take turns on its one stack (the Java subset's
	 * scheduler) waits for a reply among them rather than in the head import: SCHEDULED,
	 * fetch hands the reply it started to the scheduler, which reads it at once
	 * ({@code rontolisp::%host-fetch-reply}), and three imports more answer its questions
	 * -- whether a reply's transfer has ended, whether one has since it last asked, and
	 * the wait for one beside its server's next request
	 * ({@link FetchResponseShape#RUNNER_ENDED_FIELD}). Every other program keeps the
	 * forms it had.
	 * @param timed whether the program names {@code :connect-timeout} or
	 * {@code :first-byte-timeout}: the request then carries the two deadlines
	 * @param scheduled whether the program's threads wait for its replies among them
	 * @return the Lisp source of the lowering
	 */
	public static String runnerSource(boolean timed, boolean scheduled) {
		String module = FetchResponseShape.RUNNER_IMPORT_MODULE;
		StringBuilder src = new StringBuilder();
		src.append(";; Generated by HostFetchLibrary from FetchResponseShape -- the --native\n");
		src.append(";; lowering of rontolisp:fetch over the runner's rlhttp imports.\n");
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-start :from \"")
			.append(module)
			.append("\" :as \"")
			.append(FetchResponseShape.RUNNER_START_FIELD)
			.append("\"\n                       :params '(:string :octets) :returns :extern)\n");
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-head :from \"")
			.append(module)
			.append("\" :as \"")
			.append(FetchResponseShape.RUNNER_HEAD_FIELD)
			.append("\"\n                       :params '(:extern) :returns :string)\n");
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-read-body :from \"")
			.append(module)
			.append("\" :as \"")
			.append(BODY_IMPORT_FIELD)
			.append("\"\n                       :params '(:extern) :returns :bytes)\n");
		if (scheduled) {
			src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-ended :from \"")
				.append(module)
				.append("\" :as \"")
				.append(FetchResponseShape.RUNNER_ENDED_FIELD)
				.append("\"\n                       :params '(:extern) :returns :s32)\n");
			src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-replied :from \"")
				.append(module)
				.append("\" :as \"")
				.append(FetchResponseShape.RUNNER_REPLIED_FIELD)
				.append("\"\n                       :params '() :returns :s32)\n");
			src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-await :from \"")
				.append(module)
				.append("\" :as \"")
				.append(FetchResponseShape.RUNNER_AWAIT_REPLY_FIELD)
				.append("\"\n                       :params '(:s32 :s32) :returns :s32)\n");
			src.append("""
					;; The reply the last fetch started, which the scheduler that waits for it
					;; among the program's threads takes at once.
					(defvar rontolisp::%host-fetch-reply nil)
					""");
		}
		src.append("""
				(defun rontolisp::%host-fetch-pull (reply)
				  ;; One chunk of REPLY's body, through the caller-passes-the-buffer
				  ;; import: the module owns the buffer and the runner writes into it,
				  ;; blocking only while nothing has arrived. A NEGATIVE count is a
				  ;; transfer that failed after the head -- signalled at the drain, as on
				  ;; every backend; 0 is end of stream.
				  (let* ((buf (rontolisp::%http-reactor-buffer\s""").append(HttpReactorInliner.CHUNK_BYTES).append("""
				))
				         (n (rontolisp::%host-fetch-read-body reply buf)))
				    (when (and n (< n 0))
				      (error "fetch: the response body failed mid-transfer"))
				    (rontolisp::%http-reactor-chunk buf n)))
				(defun rontolisp::%host-fetch-body (in-band reply)
				  ;; The :body of the result plist: the reactor's stream, pulled from the
				  ;; runner by REPLY. The closure holds the handle, so the reply lives as
				  ;; long as the stream does.
				  (rontolisp::%http-reactor-body-stream
				   (or (rontolisp::%http-reactor-source in-band)
				       (lambda () (rontolisp::%host-fetch-pull reply)))))
				(defun rontolisp::%host-fetch-agent-set-p (headers)
				  ;; Whether the caller's alist already names the user-agent field (field
				  ;; names are case-insensitive): only the ABSENT case takes the default.
				  (when headers
				    (let ((pair (car headers)))
				      (if (and (consp pair) (stringp (car pair))
				""");
		src.append("               (string-equal (car pair) \"")
			.append(FetchResponseShape.USER_AGENT_HEADER)
			.append("\"))\n");
		src.append("""
				          t
				          (rontolisp::%host-fetch-agent-set-p (cdr headers))))))
				(defun rontolisp::%host-fetch-agent (headers)
				  ;; The one field fetch sets on the caller's behalf -- the transport is
				  ;; the runner's, so nothing else would (FetchResponseShape).
				  (if (rontolisp::%host-fetch-agent-set-p headers)
				      headers
				""");
		src.append("      (append headers (list (cons \"")
			.append(FetchResponseShape.USER_AGENT_HEADER)
			.append("\" \"")
			.append(FetchResponseShape.defaultUserAgent())
			.append("\")))))\n");
		appendEnvelopeHelpers(src);
		appendRequestBuilder(src, true, timed);
		appendResponseParser(src, false, true);
		src.append("""
				(defun rontolisp:fetch (url &optional options)
				  ;; The options are validated here, at fetch time, like every backend;
				  ;; the request is in flight when the call returns. The head is waited
				  ;; for at the first await, where a transport failure signals.
				  (let ((reply (rontolisp::%host-fetch-start
				                (rontolisp::%host-fetch-request url options)
				                (rontolisp::%host-fetch-octets (getf options :body))))
				        (head nil)
				        (settled nil))
				""");
		if (scheduled) {
			src.append("    (setq rontolisp::%host-fetch-reply reply)\n");
		}
		src.append("""
				    (rontolisp::%future-deferred
				     (lambda ()
				       (unless settled
				         (unless head (setq head (rontolisp::%host-fetch-head reply)))
				         (setq settled (rontolisp::%host-fetch-parse head reply)))
				       settled))))
				""");
		return src.toString();
	}

	// The :body of the result plist, in whichever shape the boundary asked for. It is ONE
	// function either way, and its argument is the head's own "body" key both times:
	// %http-reactor-body-stream takes an abstract source, and an already-buffered string
	// is the degenerate case of a pull thunk rather than a second policy. So the plist's
	// :body is a first-class stream on both boundaries, and
	// (rontolisp:await (rontolisp:read-all (getf res :body))) reads identically.
	private static void appendBody(StringBuilder src, HostBoundary boundary, boolean withId) {
		if (!boundary.bodiesOutOfBand()) {
			// The envelope boundary: no import, no cursor, no counter, and nothing to
			// choose between -- the head's own key IS the reply, and the transport
			// normalizes what a host may have put there (absent, "", JSON null) into the
			// empty stream a HEAD or a 204 answers.
			src.append("""
					(defun rontolisp::%host-fetch-body (in-band)
					  ;; IN-BAND is the head's own "body" key, which on this boundary is
					  ;; where the whole reply arrived.
					  (rontolisp::%http-reactor-body-stream in-band))
					""");
			return;
		}
		if (withId) {
			appendBodyImportWithId(src);
			return;
		}
		appendBodyImport(src);
	}

	// The reply BODY's import and the pull stream over it. Declared :async t like the
	// reactor's two body imports: a host that STREAMS (a WebAssembly.Suspending wrapper
	// over a ReadableStream reader -- which is the only way a JS host can read one at
	// all) is a declared, supported host, and a host that answers synchronously is
	// equally valid and pays nothing.
	//
	// The thunk CALLS the import rather than taking #'name, or the build's
	// suspending-import report widens to "any export may suspend"; the transport calls
	// around it are the reactor's own (%http-reactor-buffer / -chunk / -body-stream), so
	// the ONE reused receive buffer and the chunk-boundary UTF-8 decode stay in one
	// place -- a body cut into chunks by a host that knows nothing about code points is
	// the normal case in this direction too.
	private static void appendBodyImport(StringBuilder src) {
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-read-body :from \"")
			.append(IMPORT_MODULE)
			.append("\" :as \"")
			.append(BODY_IMPORT_FIELD)
			.append("\"\n                       :params '() :returns :bytes :async t)\n");
		src.append("""
				;; Which reply the live body belongs to -- see %host-fetch-run. The
				;; boundary deliberately carries no handle: the host has ONE cursor, and
				;; a counter turns "drained too late" into an error instead of into the
				;; next reply's octets. Drain a body before starting the next fetch.
				(defvar rontolisp::%host-fetch-open 0)
				(defun rontolisp::%host-fetch-pull (token)
				  ;; One chunk of the reply body, through the caller-passes-the-buffer
				  ;; import: the module owns the buffer and the host writes into it.
				  (unless (eql token rontolisp::%host-fetch-open)
				    (error "fetch: the response body was superseded by a later fetch"))
				  (let* ((buf (rontolisp::%http-reactor-buffer\s""").append(HttpReactorInliner.CHUNK_BYTES).append("""
				))
				         (n
				          (rontolisp::%http-reactor-force
				           (rontolisp::%host-fetch-read-body buf))))
				    ;; A NEGATIVE count is the host reporting that the transfer failed
				    ;; after the head crossed -- the mid-body failure every other backend
				    ;; signals at the drain, and the reason the split needs an error
				    ;; channel at all. 0 is end of stream.
				    (when (and n (< n 0))
				      (error "fetch: the response body failed mid-transfer"))
				    (rontolisp::%http-reactor-chunk buf n)))
				(defun rontolisp::%host-fetch-body (in-band)
				  ;; The :body of the result plist: an asynchronous stream on this
				  ;; backend too, which is the whole point of taking the body out of the
				  ;; envelope. IN-BAND is the head's own "body" key -- a host that would
				  ;; rather answer the whole reply at once still may, and that string is
				  ;; the already-buffered case of the same abstract source. Normalized
				  ;; before the OR, so a host answering `"body": null` -- JSON's spelling
				  ;; of "it is not here", not of "it is empty" -- still gets the pull.
				  (rontolisp::%http-reactor-body-stream
				   (or (rontolisp::%http-reactor-source in-band)
				       (let ((token rontolisp::%host-fetch-open))
				         (lambda () (rontolisp::%host-fetch-pull token))))))
				""");
	}

	// The --reentrant spelling of the same import: a leading :int REPLY ID, minted by
	// the host per fetch and carried back in the reply head's "body-id" key
	// (FetchResponseShape.HOST_BODY_ID_KEY). With every pull naming its reply, the host
	// keeps one cursor per reply instead of one cursor -- so overlapped calls (and a
	// second fetch inside one call) each drain their own, nothing is superseded, and the
	// serialised shape's open-reply counter does not exist here.
	private static void appendBodyImportWithId(StringBuilder src) {
		src.append("(rontolisp:wasm-import 'rontolisp::%host-fetch-read-body :from \"")
			.append(IMPORT_MODULE)
			.append("\" :as \"")
			.append(BODY_IMPORT_FIELD)
			.append("\"\n                       :params '(:int) :returns :bytes :async t)\n");
		src.append("""
				(defun rontolisp::%host-fetch-pull (id)
				  ;; One chunk of the reply ID names, through the caller-passes-the-buffer
				  ;; import: the module owns the buffer and the host writes into it.
				  (let* ((buf (rontolisp::%http-reactor-buffer\s""").append(HttpReactorInliner.CHUNK_BYTES).append("""
				))
				         (n
				          (rontolisp::%http-reactor-force
				           (rontolisp::%host-fetch-read-body id buf))))
				    ;; A NEGATIVE count is the host reporting that the transfer failed
				    ;; after the head crossed -- the mid-body failure every other backend
				    ;; signals at the drain. 0 is end of stream, and an id the host no
				    ;; longer holds a reply for is end of stream too.
				    (when (and n (< n 0))
				      (error "fetch: the response body failed mid-transfer"))
				    (rontolisp::%http-reactor-chunk buf n)))
				(defun rontolisp::%host-fetch-body (in-band id)
				  ;; The :body of the result plist. The in-band "body" key still wins when
				  ;; a host fills it (normalized first, so JSON null is "not here"); a head
				  ;; that carried neither the key nor a reply id is a bodiless reply, the
				  ;; empty stream.
				  (rontolisp::%http-reactor-body-stream
				   (or (rontolisp::%http-reactor-source in-band)
				       (if id (lambda () (rontolisp::%host-fetch-pull id)) nil))))
				""");
	}

	// The helpers both transports share: the header alist <-> JSON pairs conversions and
	// the validation of the method and the body, which is what makes an unsupported one
	// signal at the fetch call on every transport.
	private static void appendEnvelopeHelpers(StringBuilder src) {
		src.append("""
				(defun rontolisp::%host-fetch-pairs (alist)
				  ;; header alist -> a JSON array of [name, value] (a VECTOR: an empty
				  ;; LIST would stringify as false, and a name may repeat, so no object).
				  (let ((out nil))
				    (dolist (pair alist) (setq out (cons (list (car pair) (cdr pair)) out)))
				    (coerce (nreverse out) 'vector)))
				(defun rontolisp::%host-fetch-alist (pairs)
				  ;; the JSON array of [name, value] -> the response header alist.
				  (let ((out nil)
				        (n (if pairs (length pairs) 0))
				        (i 0))
				    (while (< i n)
				      (let ((pair (elt pairs i)))
				        (setq out (cons (cons (elt pair 0) (elt pair 1)) out)))
				      (setq i (+ i 1)))
				    (nreverse out)))
				(defun rontolisp::%host-fetch-method (options)
				  ;; The :method option as the canonical (upper-case) method; nil is GET.
				  ;; Anything but a string, and any other method, signals at the fetch call
				  ;; in the words every transport uses.
				  (let ((method (getf options :method)))
				    (cond ((null method) "GET")
				          ((not (stringp method))
				           (error "fetch: :method expects a string"))
				          (t
				           (let ((upper (string-upcase method)))
				             (unless (or""");
		for (String method : SUPPORTED_METHODS) {
			src.append(" (string= upper \"").append(method).append("\")");
		}
		src.append(")\n");
		src.append(
				"""
						               (error "fetch: unsupported method: ~a (supported: GET, HEAD, POST, PUT, DELETE, OPTIONS, PATCH)"
						                      method))
						             upper)))))
						(defun rontolisp::%host-fetch-options-p (options)
						  ;; A property list: nil or a proper list of even length.
						  (cond ((null options) t)
						        ((not (consp options)) nil)
						        ((not (consp (cdr options))) nil)
						        (t (rontolisp::%host-fetch-options-p (cddr options)))))
						(defun rontolisp::%host-fetch-headers-p (headers)
						  ;; nil or a proper list of (name . value) string pairs.
						  (cond ((null headers) t)
						        ((not (consp headers)) nil)
						        ((or (not (consp (car headers)))
						             (not (stringp (car (car headers))))
						             (not (stringp (cdr (car headers)))))
						         nil)
						        (t (rontolisp::%host-fetch-headers-p (cdr headers)))))
						(defun rontolisp::%host-fetch-check (url options)
						  ;; The URL, options, method and :headers of another kind than their own
						  ;; are refused at the fetch call, in the words every transport uses;
						  ;; answers the canonical (upper-case) method.
						  (unless (stringp url)
						    (error "fetch: url expects a string"))
						  (unless (rontolisp::%host-fetch-options-p options)
						    (error "fetch: options expects a property list"))
						  (let ((method (rontolisp::%host-fetch-method options)))
						    (unless (rontolisp::%host-fetch-headers-p (getf options :headers))
						      (error "fetch: :headers expects an alist of (name . value) string pairs"))
						    method))
						(defun rontolisp::%host-fetch-octets (body)
						  ;; The :body as the :octets argument beside the request, which takes a string
						  ;; (its UTF-8) or a packed vector and traps on anything else. The copy packs
						  ;; a vector with a fill pointer, or a displaced one; asking first whether it
						  ;; is packed already would be 0.35 KB more of every module that fetches.
						  (cond ((null body) "")
						        ((stringp body) body)
						        ((typep body '(vector (unsigned-byte 8))) (subseq body 0))
						        (t (error "fetch: :body expects a string or an (unsigned-byte 8) vector"))))
						""");
	}

	// (defun rontolisp::%host-fetch-request (url options) ...) -> the request JSON, its
	// keys the request record's fields in record order. Each field's value expression is
	// supplied here (the one part a record cannot derive); an unknown field fails the
	// build loudly, so growing the record forces this switch to say what crosses.
	// agent: the transport is ours, not a host's, so the request carries the default
	// User-Agent unless the caller's :headers name the field (%host-fetch-agent).
	// timed: the program names a timeout option. The runner (agent) takes the two
	// deadlines as members of the request. The reactor's takes the first byte's, which
	// its host's glue times the platform fetch by (an AbortController aborted unless the
	// head is in by then); the platform fetch has no place for a connection's, so a
	// connect timeout is validated and then left to the host's own connection limits.
	private static void appendRequestBuilder(StringBuilder src, boolean agent, boolean timed) {
		if (timed) {
			src.append("""
					(defun rontolisp::%host-fetch-timeout (options key name)
					  ;; A timeout option's milliseconds, nil when absent; anything but a
					  ;; positive integer is refused in the words of every transport.
					  (let ((value (getf options key)))
					    (cond ((null value) nil)
					          ((and (integerp value) (> value 0)) value)
					          (t (error "fetch: ~a expects a positive integer of milliseconds" name)))))
					""");
		}
		src.append("(defun rontolisp::%host-fetch-request (url options)\n");
		src.append("  (let ((method (rontolisp::%host-fetch-check url options)))\n");
		if (timed && !agent) {
			src.append("""
					  (rontolisp::%host-fetch-timeout options :connect-timeout ":connect-timeout")
					""");
		}
		// a transport's head, as the response's is: no instance is in it, and
		// json-stringify's arm for one is a dispatch over every class of the program
		src.append("    (rontolisp::%json-stringify-head\n     (rontolisp:plist-hash-table\n      (append (list");
		StringBuilder optional = new StringBuilder();
		for (FetchResponseShape.Field field : FetchResponseShape.requestFields()) {
			switch (field.name()) {
				case "url" -> src.append(' ').append(field.keyword()).append(" url");
				case "method" -> src.append(' ').append(field.keyword()).append(" method");
				case "headers" -> src.append(' ')
					.append(field.keyword())
					.append(agent
							? " (rontolisp::%host-fetch-pairs (rontolisp::%host-fetch-agent (getf options :headers)))"
							: " (rontolisp::%host-fetch-pairs (getf options :headers))");
				// option<bool>: whether a body crosses beside the request. No :body is
				// an ABSENT key -- a GET given a body, even an empty one, is a TypeError
				// in the host's fetch.
				case "body" -> optional.append("\n              (if (getf options :body) (list ")
					.append(field.keyword())
					.append(" t) nil)");
				// option<u32>: a deadline in milliseconds, carried by a program that
				// names
				// the option and absent from every other request; a reactor's host is
				// handed the first byte's alone.
				case "connect-timeout", "first-byte-timeout" -> {
					if (timed && (agent || field.name().equals("first-byte-timeout"))) {
						optional.append("\n              (let ((timeout (rontolisp::%host-fetch-timeout options ")
							.append(field.keyword().toLowerCase(java.util.Locale.ROOT))
							.append(" \"")
							.append(field.keyword().toLowerCase(java.util.Locale.ROOT))
							.append("\")))\n                (if timeout (list ")
							.append(field.keyword())
							.append(" timeout) nil))");
					}
				}
				default -> throw new IllegalStateException(
						"The http-plist request record grew a field this lowering does not carry: " + field.name());
			}
		}
		src.append(')').append(optional).append(")))))\n");
	}

	// (defun rontolisp::%host-fetch-parse (response-json) ...) -> the result plist, its
	// keys the response record's fields in record order; the reserved error key signals.
	// withId: the reply head's reserved "body-id" key reaches the body builder too, so
	// the stream it answers names its reply on every pull. runner: the reply is the
	// handle the runner's start answered, a second parameter the body builder receives.
	private static void appendResponseParser(StringBuilder src, boolean withId, boolean runner) {
		src.append(runner ? "(defun rontolisp::%host-fetch-parse (response-json reply)\n"
				: "(defun rontolisp::%host-fetch-parse (response-json)\n");
		src.append("  (let ((envelope (rontolisp:json-parse response-json)))\n");
		src.append("    (let ((err (gethash \"")
			.append(FetchResponseShape.HOST_ENVELOPE_ERROR_KEY)
			.append("\" envelope)))\n");
		src.append("      (when err (error \"fetch: ~a\" err)))\n");
		src.append("    (list");
		for (FetchResponseShape.Field field : FetchResponseShape.responseFields()) {
			String read = "(gethash \"" + field.name() + "\" envelope)";
			String value = switch (field.name()) {
				case "status" -> read;
				case "headers" -> "(rontolisp::%host-fetch-alist " + read + ")";
				// The key is read the same way on both boundaries; what it CARRIES is
				// appendBody's decision -- on the envelope boundary the whole reply, on
				// the streaming one the fallback a host may still fill, whose absence
				// (the normal case there) is what puts the stream over the body import.
				// Either way an absent-body reply (a HEAD, a 204) is that stream finding
				// end of stream at its first read, which read-all drains to the declared
				// default, the empty string.
				case "body" -> runner ? "(rontolisp::%host-fetch-body " + read + " reply)"
						: withId ? "(rontolisp::%host-fetch-body " + read + " (gethash \""
								+ FetchResponseShape.HOST_BODY_ID_KEY + "\" envelope))"
								: "(rontolisp::%host-fetch-body " + read + ")";
				default -> throw new IllegalStateException(
						"The http-plist response record grew a field this lowering does not carry: " + field.name());
			};
			src.append(' ').append(field.keyword()).append(' ').append(value);
		}
		src.append(")))\n");
	}

}
