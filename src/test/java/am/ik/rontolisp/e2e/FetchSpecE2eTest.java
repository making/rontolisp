package am.ik.rontolisp.e2e;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.Deflater;

import am.ik.rontolisp.cli.RontoLispCli;
import am.ik.rontolisp.testsupport.HostWasmtime;
import am.ik.rontolisp.testsupport.InflateCases;
import am.ik.rontolisp.testsupport.NativeBinary;
import am.ik.rontolisp.testsupport.YamlResources;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.DynamicContainer.dynamicContainer;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/**
 * The cross-backend corpus of {@code rontolisp:fetch} ({@code fetch-spec.yaml}): every
 * transport a program fetches through, against one local origin, printing the same text.
 * The interpreter and the JVM fetch through the JDK's {@code HttpClient}, a
 * {@code --native} output through its runner's {@code rlhttp} host
 * ({@code rontolisp-native/runner/src/http}), a {@code --component} through
 * {@code wasi:http} under {@code wasmtime run -S http=y} (.kb/fetch-http.md). The
 * {@code ci-spec.yaml} idea: the cases are concatenated into one program per leg, each
 * followed by a line marking its end, and the output is cut back into cases at those
 * marks, so a failure names its case and its leg, and a case printing too few or too many
 * lines leaves the other cases' output where it is. The second corpus,
 * {@code clojure-http-spec.yaml}, is the Clojure client ({@code rontolisp.http-client})
 * and {@code clojure.java.io}'s reads of an {@code http:} URL over the same origin and
 * legs, one {@code .clj} program per leg. The third, {@code java-http-spec.yaml}, is the
 * Java subset's {@code java.net.http} client: each of its programs a {@code .java} file
 * per leg, with the JDK running the test as one leg more, the oracle. The fourth,
 * {@code java-http-server-spec.yaml}, is the other direction, the Java subset's
 * {@code com.sun.net.httpserver}: a program per leg is started as a server -- on the
 * transports a served application has, the component under {@code wasmtime serve}, and as
 * a {@code --no-wasi} reactor {@code node} calls through the generated glue, as a
 * Cloudflare Worker's runtime does -- and the test asks each the same requests; its
 * handlers reach the origin through the client. The fifth, {@code java-socket-spec.yaml},
 * is the Java subset's {@code java.net.Socket} and {@code ServerSocket} over the
 * program's own {@code rontolisp:tcp-*}: each program its own server on the loopback, run
 * on the same legs and the JDK, and on a plain Preview 1 module, which has no socket and
 * ends at the first.
 *
 * <p>
 * Every leg goes through the command line -- this JVM's {@link RontoLispCli}, or the
 * binary {@code -Drontolisp.binary=<path>} names (the native-image legs of CI, where the
 * binary's own {@code --native} resources are what is under test) -- and every compiled
 * output runs as its own process. The native leg is skipped where the compiler carries no
 * precompile shim for the host (failed under {@code -Drontolisp.native.required=true}),
 * the component leg where no {@code wasmtime} is on {@code PATH}, the served programs'
 * reactor leg where no {@code node} is. The {@code --host-fetch} reactor has no leg in
 * the client corpora: its transport is whatever JavaScript host imports it
 * ({@code WasmHostFetchBodyE2eTest}).
 */
class FetchSpecE2eTest {

	private static final String SPEC_RESOURCE = "/fetch-spec.yaml";

	private static final String CLOJURE_SPEC_RESOURCE = "/clojure-http-spec.yaml";

	private static final String JAVA_SPEC_RESOURCE = "/java-http-spec.yaml";

	private static final String JAVA_SERVER_SPEC_RESOURCE = "/java-http-server-spec.yaml";

	private static final String JAVA_SOCKET_SPEC_RESOURCE = "/java-socket-spec.yaml";

	/** What a component's HTTP client needs of {@code wasmtime run}. */
	private static final List<String> HTTP_HOST = List.of("-S", "http=y");

	/** What a component's sockets need of {@code wasmtime run}. */
	private static final List<String> TCP_HOST = List.of("-S", "tcp=y", "-S", "inherit-network=y");

	/** What a plain Preview 1 module says at its first socket. */
	private static final String NO_SOCKET = "java.net.SocketException: a socket needs the host's network";

	/**
	 * Stands for the port of the test's own TCP peer ({@link #peer}), which a served
	 * program's sockets connect to.
	 */
	private static final String PEER_MARK = "@PEER@";

	/** Stands for the port a served program binds. */
	private static final String PORT_MARK = "@PORT@";

	/** Starts the lines of a served program's log. */
	private static final String LOG_LINE = "| ";

	/** What a request no response came back for is recorded as. */
	private static final String NO_RESPONSE = "(no response)";

	/**
	 * The readers {@code /seen?<key>} waits for, and for how many seconds: the test
	 * counts a key's latch down once it has read the first part of a served program's
	 * reply.
	 */
	private static final Map<String, CountDownLatch> SEEN = new ConcurrentHashMap<>();

	private static final Map<String, Integer> SEEN_SECONDS = new ConcurrentHashMap<>();

	/** How long {@code /seen} waits on a leg said to send a reply whole. */
	private static final int UNSEEN_SECONDS = 3;

	/** Starts the line a Java program prints ahead of each of its cases. */
	private static final String JAVA_CASE = "== ";

	/** The key of the leg a Java program runs under the JDK running the test. */
	private static final String JDK = "jdk";

	/**
	 * The key of the JDK leg of a served program that starts from what Spring's AOT
	 * engine generated ({@link Served#aot}): its classes and the generated ones, under
	 * {@code -Dspring.aot.enabled=true}.
	 */
	private static final String JDK_AOT = "jdk-aot";

	/**
	 * The key of the leg a served Java program runs on as a {@code --no-wasi} reactor: a
	 * host calls its {@code handle-request} export for each request, as a Cloudflare
	 * Worker does.
	 */
	private static final String REACTOR = "reactor";

	/**
	 * The key of the reactor leg compiled {@code --optimize=closed}: the program runs on
	 * one thread. Where a request names no deviation or skip of its own, the reactor's
	 * are its.
	 */
	private static final String CLOSED = "closed";

	/**
	 * The key of the component leg compiled {@code --optimize=closed}, one thread too.
	 * Where a request names no deviation or skip of its own, the component's are its.
	 */
	private static final String COMPONENT_CLOSED = "component-closed";

	/** Whether a leg is a reactor its host calls for each request. */
	private static boolean reactorKind(String leg) {
		return leg.equals(REACTOR) || leg.equals(CLOSED);
	}

	/** Whether a leg is a component its host starts as often as it likes. */
	private static boolean componentKind(String leg) {
		return leg.equals(Leg.COMPONENT.key()) || leg.equals(COMPONENT_CLOSED);
	}

	/** Whether a leg's program runs on one thread. */
	private static boolean oneThread(String leg) {
		return leg.equals(CLOSED) || leg.equals(COMPONENT_CLOSED);
	}

	/**
	 * What a map by leg holds for a leg: a closed leg falls back to the leg of the same
	 * output at the default level.
	 */
	private static <T> @Nullable T onLeg(@Nullable Map<String, T> byLeg, String leg) {
		if (byLeg == null) {
			return null;
		}
		T held = byLeg.get(leg);
		return (held == null && oneThread(leg)) ? byLeg.get(leg.equals(CLOSED) ? REACTOR : Leg.COMPONENT.key()) : held;
	}

	/** Whether the reactor leg's {@code node} has JSPI (node 22 has not). */
	private static final boolean REACTOR_JSPI = am.ik.rontolisp.testsupport.HostBoundaryRuns.jspiAvailable();

	/**
	 * What the reactor leg's host is given ahead of its own text: {@code connect} and the
	 * class {@code Bucket}.
	 */
	private static final String REACTOR_PRELUDE = am.ik.rontolisp.testsupport.TcpLinePeer.NODE_CONNECT
			+ am.ik.rontolisp.testsupport.R2Bucket.JS;

	/**
	 * The reactor leg's host, {@code node}: an HTTP server whose every request goes
	 * through the {@code worker} of the glue {@code --emit-js-glue} wrote beside the
	 * module -- a {@code Request} in, a {@code Response} out, what a Worker's runtime
	 * hands it and takes from it.
	 */
	private static final String REACTOR_HOST = REACTOR_PRELUDE + """
			import { createServer } from "node:http";
			import { readFileSync } from "node:fs";
			import { worker } from "./worker.js";

			const module = new WebAssembly.Module(readFileSync(new URL("./worker.wasm", import.meta.url)));
			// the store of wasi:keyvalue, where a program keeps its state there: what a
			// Workers KV namespace answers, every answer a promise, the keys listed two a
			// page so a cursor is followed. A write is slow next to the rest of a request,
			// so it must not hold a response back: it lands only once the response of the
			// request being served is out, and one still waiting after two seconds is
			// refused. A key takes one write a second, and a second one within it is
			// lost here (Workers KV refuses it with a 429 the glue would retry), so the
			// next read shows a write that came too soon.
			const kept = new Map();
			const written = new Map();
			let answered = Promise.resolve();
			const landed = async (key) => {
			  const out = await Promise.race([
			    answered.then(() => true),
			    new Promise((resolve) => setTimeout(() => resolve(false), 2000)),
			  ]);
			  if (!out) throw new Error("a write to " + key + " held its response back");
			  const last = written.get(key);
			  written.set(key, Date.now());
			  if (last !== undefined && Date.now() - last < 1000) {
			    console.error("a write to " + key + " came within a second of the last");
			    return false;
			  }
			  return true;
			};
			const namespace = {
			  get: async (key, type) => (kept.has(key) ? kept.get(key).slice().buffer : null),
			  put: async (key, value) => {
			    if (await landed(key)) kept.set(key, new Uint8Array(value));
			  },
			  delete: async (key) => {
			    if (await landed(key)) kept.delete(key);
			  },
			  list: async ({ cursor } = {}) => {
			    const keys = [...kept.keys()].sort();
			    const from = cursor === undefined ? 0 : Number(cursor);
			    const done = from + 2 >= keys.length;
			    return {
			      keys: keys.slice(from, from + 2).map((name) => ({ name })),
			      list_complete: done,
			      cursor: done ? "" : String(from + 2),
			    };
			  },
			};
			// the container "uploads" of wasi:blobstore, where a program keeps its files
			// there: what a Worker's R2 binding answers, `Bucket`, ahead of this text;
			// what a program's sockets are made with: `connect`, connect() of
			// cloudflare:sockets over node:net, ahead of it
			const served = worker(module, {
			  keyvalue: { "": namespace },
			  blobstore: { uploads: new Bucket() },
			  connect,
			});
			const server = createServer(async (request, response) => {
			  const chunks = [];
			  for await (const chunk of request) chunks.push(chunk);
			  const headers = new Headers();
			  for (let i = 0; i < request.rawHeaders.length; i += 2) {
			    headers.append(request.rawHeaders[i], request.rawHeaders[i + 1]);
			  }
			  const init = { method: request.method, headers };
			  if (chunks.length > 0) init.body = Buffer.concat(chunks);
			  let asked;
			  try {
			    asked = new Request("http://" + request.headers.host + request.url, init);
			  } catch (refused) {
			    // a method the fetch standard forbids (TRACE) never reaches a Worker
			    response.writeHead(405).end();
			    return;
			  }
			  // what the platform keeps the Worker alive for after the response
			  const ctx = { waitUntil: (promise) => promise.catch((error) => console.error(error)) };
			  let out;
			  answered = new Promise((resolve) => (out = resolve));
			  const answer = await served.fetch(asked, {}, ctx);
			  out();
			  const fields = [];
			  answer.headers.forEach((value, name) => {
			    if (name !== "set-cookie") fields.push([name, value]);
			  });
			  for (const cookie of answer.headers.getSetCookie()) fields.push(["set-cookie", cookie]);
			  response.writeHead(answer.status, fields.flat());
			  response.end(Buffer.from(await answer.arrayBuffer()));
			});
			server.listen(0, "127.0.0.1", () => console.log("listening " + server.address().port));
			""";

	/**
	 * The request fields {@code /headers} leaves out: what the transports add on their
	 * own (the default User-Agent included, which differs by target), not what the
	 * program asked for.
	 */
	private static final List<String> UNSHOWN_FIELDS = List.of("host", "connection", "content-length", "http2-settings",
			"upgrade", "user-agent", "transfer-encoding");

	private static final String ORIGIN_MARK = "@ORIGIN@";

	/**
	 * Stands for the leg's name, which keeps what a case keys on the origin (a held
	 * reply's release) apart from the same case running on the other legs at once.
	 */
	private static final String LEG_MARK = "@LEG@";

	/**
	 * Stands for the port of a loopback listener whose queue is full ({@link #held}): a
	 * connect to it waits until its time limit, or until another thread closes the
	 * socket, on every leg alike.
	 */
	private static final String HELD_MARK = "@HELD@";

	/**
	 * Stands for the leg's own directory, where a case may write a file: the component
	 * leg preopens it, the native runner preopens its working directory, which it is.
	 */
	private static final String SCRATCH_MARK = "@SCRATCH@";

	/**
	 * Starts the line a program prints after each case, the case's name following it:
	 * where the output is cut into cases.
	 */
	private static final String CASE_END = "%fetch-spec-case-end ";

	/** The native binary that compiles, or {@code null} for this JVM. */
	private static final @Nullable String BINARY = System.getProperty("rontolisp.binary");

	/**
	 * The megabytes a leg's process of the binary is told the machine has
	 * ({@link NativeBinary}), a heap of 1 GB: a served program's legs, up to seven of the
	 * binary, run at once.
	 */
	private static final int LEG_MEMORY = 1280;

	/**
	 * The same where the leg compiles what the profile of an example's pom brings: a heap
	 * of 4 GB, in which Spring Boot compiles as fast as in 8.
	 */
	private static final int PROFILE_LEG_MEMORY = 5120;

	/**
	 * sluice-wicket-runtime-wasi, a host of {@code wasi:keyvalue@0.2.0-draft2}, or
	 * {@code null}: the component legs that need it are skipped (wasmtime 51's
	 * {@code serve -S keyvalue} links the first draft only, and refuses the component).
	 */
	private static final @Nullable String WICKET = System.getProperty("rontolisp.wicket");

	/**
	 * A build that must carry the host's pair fails the native leg instead of skipping.
	 */
	private static final boolean REQUIRED = Boolean.getBoolean("rontolisp.native.required");

	/**
	 * The served programs to run ({@code -Drontolisp.fetch-spec.only=<name>}, a comma
	 * between two), or {@code null} for all of them: what a change to one program is
	 * iterated with.
	 */
	private static final @Nullable Set<String> ONLY = Optional
		.ofNullable(System.getProperty("rontolisp.fetch-spec.only"))
		.map(names -> Set.of(names.split(",")))
		.orElse(null);

	/**
	 * The legs a served program runs on ({@code -Drontolisp.fetch-spec.legs=<leg>}, a
	 * comma between two), or {@code null} for all of them: a program whose every leg
	 * compiles Spring Boot takes a run a leg where the machine is shared.
	 */
	private static final @Nullable Set<String> LEGS = Optional
		.ofNullable(System.getProperty("rontolisp.fetch-spec.legs"))
		.map(legs -> Set.of(legs.split(",")))
		.orElse(null);

	/**
	 * The profiles of an example's pom a served program is also run under
	 * ({@code -Drontolisp.fetch-spec.profiles=spring}, a comma between two), each
	 * {@code profiles} of the corpus names: none by default, as each leg of one compiles
	 * what the profile brings -- Spring Framework from its sources jars, minutes of CPU
	 * and gigabytes a leg.
	 */
	private static final Set<String> PROFILES = Arrays
		.stream(System.getProperty("rontolisp.fetch-spec.profiles", "").split(","))
		.filter(profile -> !profile.isBlank())
		.collect(java.util.stream.Collectors.toSet());

	private static final String NOT_AVAILABLE = "--native is not available for ";

	/** The octets {@code /octets} answers: not UTF-8, so nothing may decode them. */
	private static final byte[] OCTETS = { (byte) 0xff, (byte) 0xfe, 0x41, 0x00, (byte) 0x80, 0x7f };

	/** How long {@code /big} is: several reads on every transport. */
	private static final int BIG = 300_000;

	/** The length {@code /cut-short} announces and never sends. */
	private static final int CUT_SHORT = 1000;

	/**
	 * How long {@code /held} waits for its {@code /release} before it ends the reply
	 * saying none came: what a reader reading the whole reply before its first line costs
	 * a run.
	 */
	private static final int HELD_SECONDS = 30;

	enum Leg {

		INTERPRETER, JVM, NATIVE, COMPONENT;

		/** The leg's key under a case's {@code skip:}. */
		String key() {
			return name().toLowerCase(java.util.Locale.ROOT);
		}

	}

	/**
	 * One case: its program, what it prints, and the legs it must not run on with why
	 * (each a divergence the .kb names).
	 */
	record Case(String name, String source, String expected, @Nullable Map<String, String> skip) {

		boolean runsOn(Leg leg) {
			return this.skip == null || !this.skip.containsKey(leg.key());
		}

		List<String> expectedLines() {
			return lines(this.expected);
		}

	}

	record Spec(List<Case> cases) {

		List<Case> on(Leg leg) {
			return this.cases.stream().filter(c -> c.runsOn(leg)).toList();
		}

	}

	/**
	 * One Java program: its file, what it prints under a JDK, the legs it must not run on
	 * with why, and the legs that end it by name, with the words they end it with.
	 */
	record Program(String name, String file, String source, String expected, @Nullable Map<String, String> skip,
			@Nullable Map<String, String> refused) {
	}

	record Programs(List<Program> programs) {
	}

	/**
	 * One request to a served program: what is sent, what of the response is shown, what
	 * a JDK answers, what a leg answers instead and the legs it is not sent on.
	 * {@code unanswered} is for how many seconds a leg waits for an answer it is not to
	 * give. {@code meanwhile} is a request asked while this one is in hand: once
	 * {@code first} was read of its reply where a leg sends a chunk as it is written, so
	 * that its handler is waiting by then -- the rest of the reply is read once that
	 * request was answered --, and beside it elsewhere. {@code digest} shows the length
	 * and the SHA-256 of the body for it. {@code main} is the suffix of the one main of
	 * the program's {@code mains} it is asked of, or {@code null} for every one.
	 */
	record Asked(String name, String request, @Nullable Map<String, String> headers, @Nullable String body,
			@Nullable String hex, @Nullable List<String> show, @Nullable Integer times, @Nullable String first,
			@Nullable String meanwhile, @Nullable Integer unanswered, @Nullable Boolean digest, String expected,
			@Nullable Map<String, String> deviates, @Nullable Map<String, String> skip, @Nullable String main) {

		boolean sentOn(String leg) {
			return onLeg(this.skip, leg) == null;
		}

		List<String> expectedOn(String leg) {
			String deviation = onLeg(this.deviates, leg);
			return lines((deviation != null) ? deviation : this.expected);
		}

	}

	/**
	 * One served Java program: its file, its source (or the example under
	 * {@code examples/} it serves, with the other files of the example's directory), the
	 * requests in turn and what it logs. {@code endless} marks a program no request
	 * stops, which is ended once asked; {@code listening} is the line saying its port
	 * (its one group); {@code unshown} the lines of a response body left out, what the
	 * client and the transports add on their own. {@code sourcePath} are directories of
	 * the repository and {@code sourceDep} Maven coordinates of the libraries it uses: on
	 * the source path of every leg (a coordinate's sources jar), and compiled by javac
	 * onto the JDK leg's class path (a coordinate's jar); an example in a Maven project
	 * declares neither, its pom's dependencies being both. {@code compiled} marks a
	 * program whose classes a library looks for on the class path: the JDK leg compiles
	 * it by javac and starts its class, where it otherwise hands the file to the source
	 * launcher, whose classes are no files. {@code skip} holds the legs it is not run on,
	 * by leg, with the reason; {@code keyvalue} marks a program keeping its state in
	 * {@code wasi:keyvalue}: its component leg runs on sluice-wicket-runtime-wasi, its
	 * reactor leg's host hands the glue a namespace shaped like Workers KV, under JSPI.
	 * {@code blobstore} marks a program keeping its files in {@code wasi:blobstore}: its
	 * reactor leg's host hands the glue a bucket shaped like R2 as the container
	 * {@code uploads}, under JSPI. {@code tcp} marks a program whose handlers open
	 * sockets, to the test's peer: its component leg is granted the network, and its
	 * reactor leg is compiled with {@code --host-sockets}, the host's {@code connect} one
	 * over {@code node:net}, under JSPI. {@code hostTimer} marks a program whose threads
	 * wait for a time, or a request for another: its reactor leg is compiled
	 * {@code --host-timer}, the waits its host's, under JSPI. {@code fetches} marks a
	 * program whose handlers fetch: its reactor legs' glue awaits the host's fetch, under
	 * JSPI. {@code logDeviates} holds, by leg, the log a leg prints instead;
	 * {@code reactorReports} the lines the reactor leg's host has on its standard error,
	 * each a report of what ended an instance. {@code profiles} are profiles of an
	 * example's pom the program is also served under, where {@link #PROFILES} names them:
	 * the same requests, each a program of its own ({@link #under}) whose libraries are
	 * the pom's with the profile on, compiled apart from the test's JVM; {@code profile}
	 * is the one such a program is under, or one a program of the corpus is served under
	 * alone. {@code mains} are the other main classes of an example's source tree served
	 * with the same requests, by the suffix of each one's program ({@link #main}), and
	 * {@code aotMains} the suffixes of those that start from what Spring's AOT engine
	 * generates where they are built, which {@code aot} marks: the engine runs on the
	 * example's classes as the plugin's {@code process-aot} goal runs it ({@link Aot}),
	 * the JDK leg runs the program as written and the {@code jdk-aot} leg from the
	 * generated classes, and every other leg compiles the generated sources and metadata
	 * with it. An example whose pom runs Spring Boot's {@code process-aot} gets Spring
	 * Boot's AOT processing the same way, by its own. {@code masked} are patterns of one
	 * group each, whose text a response's lines show as {@code ...}: what changes from
	 * one answer to the next (a time). {@code startupImage} compiles the closed legs with
	 * the start-up run where it is compiled ({@code -Drontolisp.startup-image=true}), as
	 * the example's Worker is, each in a process of its own -- a leg whose start-up the
	 * build says it left to the module fails --, and {@code buildClock} is the clock that
	 * start-up reads there, a count of seconds since the epoch ({@code SOURCE_DATE_EPOCH}
	 * of those compiles, as a pom's {@code project.build.outputTimestamp} is): what a
	 * module still holds of it is told from what it made again where it started.
	 * {@code compileSeconds} and {@code startSeconds} are how long a leg's compile and
	 * its start until it listens may take, where a program needs more than the corpus's
	 * 300 and 120.
	 */
	record Served(String name, String file, @Nullable String source, @Nullable String example, @Nullable String log,
			@Nullable Map<String, String> logDeviates, @Nullable List<String> reactorReports, @Nullable Boolean endless,
			@Nullable String listening, @Nullable List<String> unshown, @Nullable List<String> sourcePath,
			@Nullable List<String> sourceDep, @Nullable Boolean compiled, @Nullable Map<String, String> skip,
			@Nullable Boolean keyvalue, @Nullable Boolean blobstore, @Nullable Boolean tcp, @Nullable Boolean hostTimer,
			@Nullable Boolean fetches, @Nullable List<String> profiles, @Nullable String profile,
			@Nullable Map<String, String> mains, @Nullable List<String> aotMains, @Nullable Boolean aot,
			@Nullable List<String> masked, @Nullable Boolean startupImage, @Nullable Long buildClock,
			@Nullable Integer compileSeconds, @Nullable Integer startSeconds, List<Asked> requests) {

		/** The program under a profile of its example's pom: {@code <name>-<profile>}. */
		Served under(String profile) {
			return new Served(this.name + "-" + profile, this.file, this.source, this.example, this.log,
					this.logDeviates, this.reactorReports, this.endless, this.listening, this.unshown, this.sourcePath,
					this.sourceDep, this.compiled, this.skip, this.keyvalue, this.blobstore, this.tcp, this.hostTimer,
					this.fetches, null, profile, null, null, this.aot, this.masked, this.startupImage, this.buildClock,
					this.compileSeconds, this.startSeconds, this.requests);
		}

		/**
		 * Another main class of the example's source tree, its file as {@code file} names
		 * one: {@code <name>-<suffix>}, asked the requests of every main and its own.
		 */
		Served main(String suffix, String main) {
			String example = Objects.requireNonNull(this.example);
			return new Served(this.name + "-" + suffix, main, null,
					example.substring(0, example.length() - this.file.length()) + main, this.log, this.logDeviates,
					this.reactorReports, this.endless, this.listening, this.unshown, this.sourcePath, this.sourceDep,
					this.compiled, this.skip, this.keyvalue, this.blobstore, this.tcp, this.hostTimer, this.fetches,
					this.profiles, this.profile, null, null, this.aotMains != null && this.aotMains.contains(suffix),
					this.masked, this.startupImage, this.buildClock, this.compileSeconds, this.startSeconds,
					this.requests.stream()
						.filter(asked -> asked.main() == null || asked.main().equals(suffix))
						.toList());
		}

		/** The program as its own main serves it: the requests of every main alone. */
		Served alone() {
			return new Served(this.name, this.file, this.source, this.example, this.log, this.logDeviates,
					this.reactorReports, this.endless, this.listening, this.unshown, this.sourcePath, this.sourceDep,
					this.compiled, this.skip, this.keyvalue, this.blobstore, this.tcp, this.hostTimer, this.fetches,
					this.profiles, this.profile, this.mains, this.aotMains, this.aot, this.masked, this.startupImage,
					this.buildClock, this.compileSeconds, this.startSeconds,
					this.requests.stream().filter(asked -> asked.main() == null).toList());
		}

		String text() throws IOException {
			return (this.example != null) ? Files.readString(Path.of("examples", this.example), StandardCharsets.UTF_8)
					: Objects.requireNonNull(this.source);
		}

		boolean ends() {
			return !Boolean.TRUE.equals(this.endless);
		}

		/** How long a leg's compile may take. */
		int compileLimit() {
			return Objects.requireNonNullElse(this.compileSeconds, 300);
		}

		/** How long a leg may take to say where it listens. */
		int startLimit() {
			return Objects.requireNonNullElse(this.startSeconds, 120);
		}

		/** The memory a leg's process of the binary is told of. */
		int legMemory() {
			return (this.profile != null) ? PROFILE_LEG_MEMORY : LEG_MEMORY;
		}

	}

	record ServedPrograms(List<Served> programs) {
	}

	/**
	 * A served program's libraries: the options every leg compiling it takes, the jars
	 * the JDK leg runs it with, the directories of the source path. An example in a Maven
	 * project has its pom's ({@link ExampleProject}) ahead of those the entry declares.
	 * What a module of the source path compiles against and does not bring (its
	 * {@code provided} dependencies) is a jar of the JDK leg alone, whose javac compiles
	 * the module's sources. {@code parameters}: the pom compiles with javac's
	 * {@code -parameters}, so every leg keeps the parameters' names
	 * ({@code --java-parameters}, javac's on the JDK leg's). {@code springBoot} is the
	 * {@code groupId:artifactId} of an example whose build runs Spring Boot's
	 * {@code process-aot}, else {@code null}.
	 */
	record Libraries(List<String> options, List<Path> jars, List<Path> sourcePath, boolean parameters,
			@Nullable String springBoot) {

		static Libraries of(Served program) throws am.ik.maven.MavenResolutionException {
			List<Path> sourcePath = new ArrayList<>();
			List<am.ik.maven.Dependency> dependencies = new ArrayList<>();
			List<String> provided = new ArrayList<>();
			Optional<ExampleProject> project = (program.example() != null)
					? ExampleProject.containing(Path.of("examples", program.example()), program.profile())
					: Optional.empty();
			project.ifPresent(pom -> {
				sourcePath.addAll(pom.sourcePath());
				dependencies.addAll(pom.libraries());
				provided.addAll(pom.provided());
			});
			boolean parameters = project.map(ExampleProject::parameters).orElse(false);
			String springBoot = project.map(ExampleProject::springBoot).orElse(null);
			if (program.sourcePath() != null) {
				for (String directory : program.sourcePath()) {
					sourcePath.add(Path.of(directory).toAbsolutePath());
					provided.addAll(ExampleProject.provided(Path.of(directory)));
				}
			}
			if (program.sourceDep() != null) {
				for (String coordinate : program.sourceDep()) {
					dependencies.add(am.ik.maven.Dependency.of(am.ik.maven.Artifact.parse(coordinate)));
				}
			}
			List<String> roots = new ArrayList<>(sourcePath.stream().map(Path::toString).toList());
			List<Path> jars = new ArrayList<>();
			if (!dependencies.isEmpty() || !provided.isEmpty()) {
				am.ik.maven.MavenResolver maven = ExamplesE2eTest.mavenResolver();
				// the coordinates and what they depend on, as Maven makes a project's
				// class
				// path: each a jar of the JDK leg's, and its sources jar on the source
				// path,
				// as --java-source-dep puts it (one a coordinate names has to have one)
				for (am.ik.maven.Artifact artifact : maven.resolve(dependencies, List.of()).runtimeClassPath()) {
					jars.add(maven.artifact(artifact));
					try {
						roots.add(
								maven
									.artifact(new am.ik.maven.Artifact(artifact.groupId(), artifact.artifactId(),
											artifact.version(), "sources", "jar"))
									.toString());
					}
					catch (am.ik.maven.MavenResolutionException ex) {
						if (dependencies.stream()
							.anyMatch(named -> named.artifact().groupId().equals(artifact.groupId())
									&& named.artifact().artifactId().equals(artifact.artifactId()))) {
							throw ex;
						}
					}
				}
				for (String coordinate : provided) {
					jars.add(maven.artifact(am.ik.maven.Artifact.parse(coordinate)));
				}
			}
			List<String> options = new ArrayList<>();
			if (!roots.isEmpty()) {
				options.addAll(List.of("--java-source-path", String.join(java.io.File.pathSeparator, roots)));
			}
			if (parameters) {
				options.add("--java-parameters");
			}
			return new Libraries(List.copyOf(options), jars, sourcePath, parameters, springBoot);
		}

		/**
		 * The JDK leg's class path: the jars, and the program's source path compiled
		 * against them into a directory of the leg's; {@code null} for no library.
		 */
		@Nullable String classPath(Path dir) throws Exception {
			List<String> entries = new ArrayList<>();
			for (Path jar : this.jars) {
				entries.add(jar.toString());
			}
			if (!this.sourcePath.isEmpty()) {
				Path classes = Files.createDirectories(dir.resolve("library-classes"));
				List<String> command = new ArrayList<>(List
					.of(Path.of(System.getProperty("java.home"), "bin", "javac").toString(), "-d", classes.toString()));
				if (!entries.isEmpty()) {
					command.addAll(List.of("-cp", String.join(java.io.File.pathSeparator, entries)));
				}
				for (Path directory : this.sourcePath) {
					try (Stream<Path> files = Files.walk(directory)) {
						files.filter(file -> file.toString().endsWith(".java"))
							.sorted()
							.forEach(file -> command.add(file.toAbsolutePath().toString()));
					}
				}
				exec(dir, command);
				entries.add(classes.toString());
				// a library's resources: its META-INF/services
				for (Path directory : this.sourcePath) {
					entries.add(directory.toString());
				}
			}
			return entries.isEmpty() ? null : String.join(java.io.File.pathSeparator, entries);
		}

	}

	/**
	 * What Spring's AOT engine generated for a served program, as the plugin's
	 * {@code process-aot} goal generates it: the plugin's driver run on the example's
	 * classes as javac compiles them, against its libraries -- or, for a Spring Boot
	 * application, Spring Boot's own processor, as {@code spring-boot-maven-plugin}'s
	 * {@code process-aot} runs it. The generated sources, resources and classes (CGLIB's
	 * of a proxied configuration, which no source declares) go on a rontolisp leg's
	 * source path, and so do the program's classes, as the plugin's
	 * {@code target/classes} holds them (a member class's file beside a generated class
	 * named after it a {@code $} further); the classes javac makes of the sources, and
	 * those the engine made, ahead of the {@code jdk-aot} leg's class path.
	 */
	record Aot(Path sources, Path resources, Path classes, Path generatedClasses, Path programClasses) {

		/** The program of the plugin's {@code process-aot} goal, in this checkout. */
		static final Path DRIVER = Path.of("rontolisp-maven-plugin", "src", "main", "resources", "am", "ik",
				"rontolisp", "maven", "SpringAot.java");

		/** What {@code spring-boot-maven-plugin}'s {@code process-aot} runs. */
		static final String SPRING_BOOT_PROCESSOR = "org.springframework.boot.SpringApplicationAotProcessor";

		static Aot generate(Served program, Libraries libraries) throws Exception {
			Path dir = Files.createDirectories(workDir.resolve(program.name() + "-aot"));
			String libraryPath = libraries.classPath(dir);
			String javac = Path.of(System.getProperty("java.home"), "bin", "javac").toString();
			Path programClasses = Files.createDirectories(dir.resolve("program-classes"));
			List<String> compile = new ArrayList<>(List.of(javac, "-d", programClasses.toString()));
			if (libraryPath != null) {
				compile.addAll(List.of("-cp", libraryPath));
			}
			if (libraries.parameters()) {
				compile.add("-parameters");
			}
			Path example = Path.of("examples", Objects.requireNonNull(program.example()));
			try (Stream<Path> files = Files.list(Objects.requireNonNull(example.getParent()))) {
				files.filter(file -> file.toString().endsWith(".java"))
					.sorted()
					.forEach(file -> compile.add(file.toAbsolutePath().toString()));
			}
			exec(dir, compile);
			String classPath = programClasses + ((libraryPath != null) ? java.io.File.pathSeparator + libraryPath : "");
			Aot aot = new Aot(dir.resolve("sources"), dir.resolve("resources"),
					Files.createDirectories(dir.resolve("classes")), dir.resolve("generated-classes"), programClasses);
			String main = program.file().substring(0, program.file().lastIndexOf('.')).replace('/', '.');
			String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
			String springBoot = libraries.springBoot();
			if (springBoot != null) {
				// the arguments spring-boot-maven-plugin gives it: the main class, the
				// three
				// outputs, the project's group and artifact
				exec(dir,
						List.of(java, "-cp", classPath, SPRING_BOOT_PROCESSOR, main, aot.sources().toString(),
								aot.resources().toString(), aot.generatedClasses().toString(),
								springBoot.substring(0, springBoot.indexOf(':')),
								springBoot.substring(springBoot.indexOf(':') + 1)));
			}
			else {
				exec(dir,
						List.of(java, "-cp", classPath, DRIVER.toAbsolutePath().toString(), main,
								aot.sources().toString(), aot.resources().toString(), aot.generatedClasses().toString(),
								"served", program.name()));
			}
			// the engine deletes its outputs first and writes no class where the program
			// proxies no configuration: the directory is a root of the source path all
			// the same
			Files.createDirectories(aot.generatedClasses());
			// the sources name the classes the engine wrote (CGLIB's of a proxied
			// configuration)
			List<String> generated = new ArrayList<>(List.of(javac, "-d", aot.classes().toString(), "-cp",
					aot.generatedClasses() + System.getProperty("path.separator") + classPath, "-proc:none"));
			try (Stream<Path> files = Files.walk(aot.sources())) {
				files.filter(file -> file.toString().endsWith(".java"))
					.sorted()
					.forEach(file -> generated.add(file.toString()));
			}
			exec(dir, generated);
			return aot;
		}

		/**
		 * A rontolisp leg's options: the program's classes, the generated sources,
		 * metadata and classes on its source path.
		 */
		List<String> options(List<String> options) {
			String roots = this.programClasses + java.io.File.pathSeparator + this.sources + java.io.File.pathSeparator
					+ this.resources + java.io.File.pathSeparator + this.generatedClasses;
			List<String> with = new ArrayList<>(options);
			int at = with.indexOf("--java-source-path");
			if (at < 0) {
				with.addAll(List.of("--java-source-path", roots));
			}
			else {
				with.set(at + 1, with.get(at + 1) + java.io.File.pathSeparator + roots);
			}
			return with;
		}

		/** The {@code jdk-aot} leg's class path ahead of the program's classes. */
		String classPath() {
			return this.classes + java.io.File.pathSeparator + this.generatedClasses;
		}

	}

	/**
	 * What one leg of a served program gave: each response, why each request no response
	 * came back for got none, its log, how it ended.
	 */
	record Answers(Map<String, List<String>> responses, Map<String, String> unanswered, List<String> log,
			List<String> errors, @Nullable Integer exit) {
	}

	@TempDir
	static Path workDir;

	private static @Nullable HttpServer origin;

	/**
	 * The listener {@link #HELD_MARK} names, made by {@link #held}, and the connections
	 * that fill its queue: no one accepts them.
	 */
	private static java.net.@Nullable ServerSocket heldListener;

	private static am.ik.rontolisp.testsupport.@Nullable TcpLinePeer peerListener;

	private static final List<java.net.Socket> holding = new ArrayList<>();

	@BeforeAll
	static void startOrigin() throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/hello", exchange -> {
			boolean custom = "abc".equals(exchange.getRequestHeaders().getFirst("X-Custom"));
			exchange.getResponseHeaders().add("X-Test", "ok");
			answer(exchange, 200, custom ? "got-header" : "hello-from-fetch");
		});
		server.createContext("/echo", exchange -> answer(exchange, 200, exchange.getRequestMethod() + ":"
				+ new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
		// a JSON object asked for, and a body answered as it came under the Content-Type
		// it came with
		server.createContext("/json", exchange -> {
			boolean asked = "GET".equals(exchange.getRequestMethod());
			String type = exchange.getRequestHeaders().getFirst("Content-Type");
			exchange.getResponseHeaders().add("Content-Type", (asked || type == null) ? "application/json" : type);
			answer(exchange, 200, asked ? "{\"name\":\"origin\",\"message\":\"Hello\"}".getBytes(StandardCharsets.UTF_8)
					: exchange.getRequestBody().readAllBytes());
		});
		// how a request's body was framed: the length it stated, or its transfer coding
		server.createContext("/framed", exchange -> {
			String length = exchange.getRequestHeaders().getFirst("Content-Length");
			String coding = exchange.getRequestHeaders().getFirst("Transfer-Encoding");
			exchange.getRequestBody().readAllBytes();
			answer(exchange, 200, exchange.getRequestMethod() + " content-length=" + (length == null ? "-" : length)
					+ " transfer-encoding=" + (coding == null ? "-" : coding));
		});
		server.createContext("/framing", exchange -> {
			String upgrade = exchange.getRequestHeaders().getFirst("Upgrade");
			String length = exchange.getRequestHeaders().getFirst("Content-Length");
			answer(exchange, 200, exchange.getRequestMethod() + " upgrade=" + (upgrade == null ? "-" : upgrade)
					+ " content-length=" + (length == null ? "-" : length));
		});
		server.createContext("/agent", exchange -> {
			List<String> agents = exchange.getRequestHeaders().get("User-Agent");
			answer(exchange, 200, String.join("|", agents == null ? List.of() : agents));
		});
		server.createContext("/status/404", exchange -> answer(exchange, 404, "missing"));
		server.createContext("/status/204", exchange -> {
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.createContext("/redirect", exchange -> {
			exchange.getResponseHeaders().add("Location", "/hello");
			answer(exchange, 302, "moved");
		});
		// A reply that pauses mid-body: the second chunk is not there when the first
		// read of it is made.
		server.createContext("/chunked", exchange -> {
			exchange.sendResponseHeaders(200, 0);
			try (OutputStream body = exchange.getResponseBody()) {
				body.write("first-".getBytes(StandardCharsets.UTF_8));
				body.flush();
				Thread.sleep(200);
				body.write("second".getBytes(StandardCharsets.UTF_8));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		});
		server.createContext("/octets", exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
			answer(exchange, 200, OCTETS);
		});
		server.createContext("/utf8", exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
			answer(exchange, 200, "héllo, 世界");
		});
		// Text in a charset the reply names, which is not UTF-8.
		server.createContext("/latin1", exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=ISO-8859-1");
			answer(exchange, 200, "héllo".getBytes(StandardCharsets.ISO_8859_1));
		});
		server.createContext("/big", exchange -> {
			byte[] body = new byte[BIG];
			for (int i = 0; i < BIG; i++) {
				body[i] = (byte) (i % 251);
			}
			answer(exchange, 200, body);
		});
		// A transfer that fails mid-body: the head promises more than ever comes, and
		// closing the exchange short of its Content-Length closes the connection.
		server.createContext("/cut-short", exchange -> {
			exchange.sendResponseHeaders(200, CUT_SHORT);
			OutputStream body = exchange.getResponseBody();
			body.write(new byte[10]);
			body.flush();
			exchange.close();
		});
		server.createContext("/cookies", exchange -> {
			exchange.getResponseHeaders().add("Set-Cookie", "a=1");
			exchange.getResponseHeaders().add("Set-Cookie", "b=2");
			answer(exchange, 200, "two");
		});
		// The Clojure client's (clojure-http-spec.yaml) beyond those.
		server.createContext("/headers", exchange -> {
			Map<String, List<String>> fields = new TreeMap<>();
			exchange.getRequestHeaders().forEach((name, values) -> {
				String field = name.toLowerCase(Locale.ROOT);
				if (!UNSHOWN_FIELDS.contains(field)) {
					fields.computeIfAbsent(field, k -> new ArrayList<>()).addAll(values);
				}
			});
			answer(exchange, 200, fields.toString());
		});
		server.createContext("/query",
				exchange -> answer(exchange, 200, String.valueOf(exchange.getRequestURI().getRawQuery())));
		server.createContext("/form",
				exchange -> answer(exchange, 200, exchange.getRequestHeaders().getFirst("Content-Type") + "|"
						+ new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
		server.createContext("/status/500", exchange -> answer(exchange, 500, "broken"));
		server.createContext("/status/308", exchange -> {
			exchange.getResponseHeaders().add("Location", "/hello");
			answer(exchange, 308, "moved");
		});
		server.createContext("/redirect-post", exchange -> {
			exchange.getResponseHeaders().add("Location", "/echo");
			answer(exchange, 302, "moved");
		});
		server.createContext("/redirect-307", exchange -> {
			exchange.getResponseHeaders().add("Location", "/echo");
			answer(exchange, 307, "moved");
		});
		server.createContext("/redirect-303", exchange -> {
			exchange.getResponseHeaders().add("Location", "echo");
			answer(exchange, 303, "moved");
		});
		server.createContext("/loop", exchange -> {
			String query = exchange.getRequestURI().getRawQuery();
			long hop = query == null ? 0 : Long.parseLong(query);
			exchange.getResponseHeaders().add("Location", "/loop?" + (hop + 1));
			answer(exchange, 302, "hop " + hop);
		});
		server.createContext("/no-location", exchange -> answer(exchange, 302, "nowhere"));
		// A redirect to another protocol, which clojure.java.io's read of a URL does not
		// follow (java.net.HttpURLConnection's rule).
		server.createContext("/redirect-https", exchange -> {
			exchange.getResponseHeaders()
				.add("Location", "https://127.0.0.1:" + server.getAddress().getPort() + "/hello");
			answer(exchange, 302, "moved");
		});
		server.createContext("/slow", exchange -> {
			try {
				Thread.sleep(1000);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			answer(exchange, 200, "slow");
		});
		server.createContext("/lines", exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
			answer(exchange, 200, "héllo, 世界\nsecond line\n");
		});
		// Compressed replies: /lines' text under each coding the client reads, the
		// coding's name in another case, two gzip members, and replies their coding
		// does not describe -- not gzip, empty, cut short, a wrong CRC -- plus a coding
		// the client leaves alone.
		byte[] lines = "héllo, 世界\nsecond line\n".getBytes(StandardCharsets.UTF_8);
		byte[] gzipLines = InflateCases.gzip(lines);
		coded(server, "/gzip", "gzip", 200, gzipLines);
		coded(server, "/gzip-upper", "GZIP", 200, gzipLines);
		coded(server, "/deflate", "deflate", 200,
				InflateCases.deflate(lines, Deflater.DEFAULT_COMPRESSION, false, Deflater.DEFAULT_STRATEGY));
		coded(server, "/deflate-raw", "deflate", 200,
				InflateCases.deflate(lines, Deflater.DEFAULT_COMPRESSION, true, Deflater.DEFAULT_STRATEGY));
		ByteArrayOutputStream twice = new ByteArrayOutputStream();
		twice.writeBytes(InflateCases.gzip("one ".getBytes(StandardCharsets.UTF_8)));
		twice.writeBytes(InflateCases.gzip("two".getBytes(StandardCharsets.UTF_8)));
		coded(server, "/gzip-twice", "gzip", 200, twice.toByteArray());
		coded(server, "/gzip-404", "gzip", 404, InflateCases.gzip("missing".getBytes(StandardCharsets.UTF_8)));
		coded(server, "/gzip-bad", "gzip", 200, "not gzip at all".getBytes(StandardCharsets.UTF_8));
		coded(server, "/gzip-empty", "gzip", 200, new byte[0]);
		coded(server, "/gzip-truncated", "gzip", 200, Arrays.copyOf(gzipLines, gzipLines.length - 12));
		byte[] badCrc = gzipLines.clone();
		badCrc[badCrc.length - 6]++;
		coded(server, "/gzip-badcrc", "gzip", 200, badCrc);
		coded(server, "/br", "br", 200, "brotli?".getBytes(StandardCharsets.UTF_8));
		// What a request body was, octet for octet: its content type, then each octet
		// as two hex digits.
		server.createContext("/octets-echo", exchange -> {
			StringBuilder hex = new StringBuilder();
			for (byte b : exchange.getRequestBody().readAllBytes()) {
				hex.append(String.format("%02x", b & 0xff));
			}
			answer(exchange, 200, exchange.getRequestHeaders().getFirst("Content-Type") + "|" + hex);
		});
		// A multipart body, one line of it a line of text: the client's boundary (when
		// it is the oracle's babashka_http_client_Boundary and a version 4 UUID) as
		// BOUNDARY, each octet that is no printable ASCII as <xx>.
		server.createContext("/multipart", exchange -> {
			String type = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type"));
			Matcher boundary = Pattern.compile(
					"babashka_http_client_Boundary[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
				.matcher(type);
			String found = boundary.find() ? boundary.group() : "\u0000";
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
			StringBuilder out = new StringBuilder(type.replace(found, "BOUNDARY")).append('\n');
			for (String line : body.replace(found, "BOUNDARY").split("\r\n", -1)) {
				for (char c : line.toCharArray()) {
					out.append((c < 0x20 || c > 0x7e) ? String.format("<%02x>", (int) c) : String.valueOf(c));
				}
				out.append('\n');
			}
			answer(exchange, 200, out.toString());
		});
		// A reply whose rest the origin holds until the client has read its first line:
		// /held?<key> writes "first line" and the second line once /release?<key> has
		// arrived, which the client sends after reading the first. A client that reads
		// the whole reply before its first line reads "never released" HELD_SECONDS
		// later instead.
		Map<String, CountDownLatch> releases = new ConcurrentHashMap<>();
		server.createContext("/held", exchange -> {
			CountDownLatch release = releases.computeIfAbsent(String.valueOf(exchange.getRequestURI().getRawQuery()),
					key -> new CountDownLatch(1));
			exchange.sendResponseHeaders(200, 0);
			try (OutputStream body = exchange.getResponseBody()) {
				body.write("first line\n".getBytes(StandardCharsets.UTF_8));
				body.flush();
				boolean released = release.await(HELD_SECONDS, TimeUnit.SECONDS);
				body.write((released ? "released\n" : "never released\n").getBytes(StandardCharsets.UTF_8));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		});
		server.createContext("/release", exchange -> {
			releases
				.computeIfAbsent(String.valueOf(exchange.getRequestURI().getRawQuery()), key -> new CountDownLatch(1))
				.countDown();
			answer(exchange, 200, "released");
		});
		// The other direction: /taken?<key> reads the request's body once /release?<key>
		// has arrived, and answers how much of it repeats its first 16 octets, and
		// those. A client that has to have sent the whole of it first reads "never
		// released".
		server.createContext("/taken", exchange -> {
			boolean released = false;
			try {
				released = releases
					.computeIfAbsent(String.valueOf(exchange.getRequestURI().getRawQuery()),
							key -> new CountDownLatch(1))
					.await(HELD_SECONDS, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			byte[] body = exchange.getRequestBody().readAllBytes();
			int whole = 0;
			while (whole < body.length && body[whole] == body[whole % 16]) {
				whole++;
			}
			answer(exchange, 200, (released ? "released " : "never released ") + whole + " of " + body.length + ": "
					+ HexFormat.of().formatHex(body, 0, Math.min(16, body.length)));
		});
		// UTF-8 as a reader decodes it while the reply arrives: a sequence cut across two
		// writes, then malformed octets -- a lone lead, a truncated sequence, an encoded
		// surrogate -- and the reply ending inside a sequence.
		server.createContext("/split", exchange -> {
			exchange.sendResponseHeaders(200, 0);
			try (OutputStream body = exchange.getResponseBody()) {
				body.write(new byte[] { 'a', (byte) 0xf0, (byte) 0x9f });
				body.flush();
				Thread.sleep(100);
				body.write(new byte[] { (byte) 0x98, (byte) 0x80, '\n', 'h', (byte) 0xe9, 'l', 'l', 'o', '\n',
						(byte) 0xe4, (byte) 0xb8, 'A', '\n', (byte) 0xed, (byte) 0xa0, (byte) 0x80, '\n', (byte) 0xf0,
						(byte) 0x9f });
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		});
		// /seen?<key> answers whether the test has read the first part of the reply a
		// served program is writing: it waits for that reader, as long as the key's leg
		// is given.
		server.createContext("/seen", exchange -> {
			String key = String.valueOf(exchange.getRequestURI().getRawQuery());
			boolean seen = false;
			try {
				seen = SEEN.computeIfAbsent(key, made -> new CountDownLatch(1))
					.await(SEEN_SECONDS.getOrDefault(key, HELD_SECONDS), TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			answer(exchange, 200, seen ? "seen" : "unseen");
		});
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.start();
		origin = server;
	}

	@AfterAll
	static void stopOrigin() throws IOException {
		HttpServer server = origin;
		if (server != null) {
			server.stop(0);
			origin = null;
		}
		synchronized (holding) {
			for (java.net.Socket queued : holding) {
				queued.close();
			}
			holding.clear();
			if (heldListener != null) {
				heldListener.close();
				heldListener = null;
			}
		}
		synchronized (FetchSpecE2eTest.class) {
			if (peerListener != null) {
				peerListener.close();
				peerListener = null;
			}
		}
	}

	/**
	 * The port of the test's TCP peer on the loopback
	 * ({@link am.ik.rontolisp.testsupport.TcpLinePeer}), which a served program's sockets
	 * connect to.
	 */
	private static synchronized int peer() throws IOException {
		if (peerListener == null) {
			peerListener = new am.ik.rontolisp.testsupport.TcpLinePeer();
		}
		return peerListener.port();
	}

	/**
	 * The port of a loopback listener whose queue is full: a backlog of one, connected to
	 * until a connect waits past its limit, which the kernel's dropping of a connection
	 * that finds the queue full makes every later connect do.
	 */
	private static int held() throws IOException {
		synchronized (holding) {
			if (heldListener == null) {
				java.net.ServerSocket listener = new java.net.ServerSocket(0, 1,
						java.net.InetAddress.getByName("127.0.0.1"));
				heldListener = listener;
				while (true) {
					java.net.Socket queued = new java.net.Socket();
					try {
						queued.connect(listener.getLocalSocketAddress(), 500);
						holding.add(queued);
					}
					catch (java.net.SocketTimeoutException full) {
						queued.close();
						break;
					}
					if (holding.size() > 64) {
						throw new IllegalStateException("the queue of " + listener + " never filled");
					}
				}
			}
			return heldListener.getLocalPort();
		}
	}

	private static void answer(HttpExchange exchange, int status, String body) throws IOException {
		answer(exchange, status, body.getBytes(StandardCharsets.UTF_8));
	}

	// A reply whose octets are BODY under the content coding CODING.
	private static void coded(HttpServer server, String path, String coding, int status, byte[] body) {
		server.createContext(path, exchange -> {
			exchange.getResponseHeaders().add("Content-Encoding", coding);
			answer(exchange, status, body);
		});
	}

	// A HEAD is answered with the headers a GET would carry and no body.
	private static void answer(HttpExchange exchange, int status, byte[] body) throws IOException {
		boolean head = "HEAD".equals(exchange.getRequestMethod());
		exchange.sendResponseHeaders(status, head ? -1 : body.length);
		try (OutputStream out = exchange.getResponseBody()) {
			if (!head) {
				out.write(body);
			}
		}
	}

	@TestFactory
	Stream<DynamicNode> e2e() throws Exception {
		return corpus(SPEC_RESOURCE, "fetch-spec.lisp");
	}

	/**
	 * The Clojure client, {@code rontolisp.http-client}, and {@code clojure.java.io}'s
	 * reads of an {@code http:} URL over the same origin and legs
	 * ({@code clojure-http-spec.yaml}): every request either makes goes through
	 * {@code rontolisp:fetch}, so each transport is one leg here too.
	 */
	@TestFactory
	Stream<DynamicNode> clojureHttpClient() throws Exception {
		return corpus(CLOJURE_SPEC_RESOURCE, "http-spec.clj");
	}

	/**
	 * The Java subset's {@code java.net.http} client over the same origin and legs
	 * ({@code java-http-spec.yaml}): every request it makes is the program's own
	 * {@code rontolisp:fetch} call, and the JDK running the test is the oracle, a leg of
	 * its own. The component leg runs again compiled {@code --optimize=closed}, where a
	 * reply is waited for on the stack of one thread.
	 */
	@TestFactory
	Stream<DynamicNode> javaHttpClient() throws Exception {
		Programs spec = load(JAVA_SPEC_RESOURCE, Programs.class);
		String originUrl = "http://127.0.0.1:" + Objects.requireNonNull(origin).getAddress().getPort();
		List<String> legs = new ArrayList<>(List.of(JDK));
		for (Leg leg : Leg.values()) {
			legs.add(leg.key());
		}
		legs.add(COMPONENT_CLOSED);
		List<DynamicNode> programs = new ArrayList<>();
		// One program's legs run at once, the programs one after the other.
		for (Program program : spec.programs()) {
			Map<String, Callable<String>> runs = new java.util.LinkedHashMap<>();
			for (String leg : legs) {
				if (onLeg(program.skip(), leg) == null) {
					String source = program.source().replace(ORIGIN_MARK, originUrl).replace(LEG_MARK, leg);
					runs.put(leg, started(program.name() + "-" + leg, () -> runJava(leg, source, program.file())));
				}
			}
			List<DynamicNode> ran = new ArrayList<>();
			runs.forEach((leg, run) -> ran.add(javaLeg(leg, program, run)));
			programs.add(dynamicContainer(program.name(), ran.stream()));
		}
		return programs.stream();
	}

	/**
	 * The Java subset's sockets ({@code java-socket-spec.yaml}): each program is its own
	 * server on the loopback, run under the JDK running the test -- the oracle -- and on
	 * every target with sockets, a thread's wait for a socket one of the program's
	 * threads on one stack. The component leg runs again compiled
	 * {@code --optimize=closed}, where a socket is waited for on the stack of one thread
	 * and a program whose threads wait for one another through a socket is refused by
	 * name. A plain Preview 1 module, which has none, ends at the program's first socket
	 * with the refusal's words and the status 1.
	 */
	@TestFactory
	Stream<DynamicNode> javaSockets() throws Exception {
		Programs spec = load(JAVA_SOCKET_SPEC_RESOURCE, Programs.class);
		List<String> legs = new ArrayList<>(List.of(JDK));
		for (Leg leg : Leg.values()) {
			legs.add(leg.key());
		}
		legs.add(COMPONENT_CLOSED);
		String heldPort = String.valueOf(held());
		List<DynamicNode> programs = new ArrayList<>();
		// One program's legs run at once, the programs one after the other.
		for (Program program : spec.programs()) {
			String source = program.source().replace(HELD_MARK, heldPort);
			Map<String, Callable<String>> runs = new java.util.LinkedHashMap<>();
			for (String leg : legs) {
				String skipped = onLeg(program.skip(), leg);
				runs.put(leg, (skipped != null) ? () -> {
					throw new Skipped(skipped);
				} : started(program.name() + "-" + leg, () -> runJava(leg, source, program.file(), TCP_HOST)));
			}
			Callable<String> refused = started(program.name() + "-preview1", () -> refusedOnPreview1(program, source));
			List<DynamicNode> ran = new ArrayList<>();
			runs.forEach((leg, run) -> ran.add(javaLeg(leg, program, run)));
			ran.add(dynamicTest("preview1", () -> {
				try {
					assertThat(refused.call()).as("what %s left on standard error on Preview 1", program.name())
						.contains("Exception in thread \"main\" " + NO_SOCKET);
				}
				catch (Skipped skipped) {
					abort(Objects.requireNonNull(skipped.getMessage()));
				}
			}));
			programs.add(dynamicContainer(program.name(), ran.stream()));
		}
		return programs.stream();
	}

	// A program compiled to a plain Preview 1 module, which must end with the status 1:
	// what it wrote on standard error.
	private static String refusedOnPreview1(Program program, String text) throws Exception {
		if (!HostWasmtime.isAvailable()) {
			throw new Skipped("no usable wasmtime on PATH");
		}
		String stem = program.file().substring(0, program.file().lastIndexOf('.'));
		Path dir = Files.createDirectories(workDir.resolve(stem + "-preview1"));
		Path source = dir.resolve(program.file());
		Files.writeString(source, text, StandardCharsets.UTF_8);
		Path module = dir.resolve(stem + ".wasm");
		compile(source, module);
		Process process = start(new ProcessBuilder("wasmtime", "run", module.toString()).directory(dir.toFile())
			.redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
			.redirectOutput(dir.resolve("run.out").toFile())
			.redirectError(dir.resolve("run.err").toFile()));
		if (!process.waitFor(300, TimeUnit.SECONDS)) {
			process.destroyForcibly().waitFor();
			throw new IllegalStateException("timed out: " + module);
		}
		String stderr = Files.readString(dir.resolve("run.err"), StandardCharsets.UTF_8);
		assertThat(process.exitValue()).as("the status %s ended with on Preview 1: %s", program.name(), stderr)
			.isEqualTo(1);
		return stderr;
	}

	private static String runJava(String leg, String source, String fileName) throws Exception {
		return runJava(leg, source, fileName, HTTP_HOST);
	}

	private static String runJava(String leg, String source, String fileName, List<String> host) throws Exception {
		if (leg.equals(COMPONENT_CLOSED)) {
			return run(Leg.COMPONENT, source, fileName, host, leg, componentFlags(leg));
		}
		if (!leg.equals(JDK)) {
			return run(Leg.valueOf(leg.toUpperCase(Locale.ROOT)), source, fileName, host);
		}
		String stem = fileName.substring(0, fileName.lastIndexOf('.'));
		Path dir = Files.createDirectories(workDir.resolve(stem + "-" + leg));
		Path file = dir.resolve(fileName);
		Files.writeString(file, source, StandardCharsets.UTF_8);
		return exec(dir, List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), file.toString()));
	}

	// What a Java program printed, cut at the lines naming its cases: each case's lines
	// by its name, what came ahead of the first under the empty name.
	private static Map<String, List<String>> javaCases(String output) {
		Map<String, List<String>> cases = new java.util.LinkedHashMap<>();
		List<String> current = new ArrayList<>();
		String name = "";
		for (String line : lines(output)) {
			if (line.startsWith(JAVA_CASE)) {
				cases.put(name, current);
				name = line.substring(JAVA_CASE.length());
				current = new ArrayList<>();
			}
			else {
				current.add(line);
			}
		}
		cases.put(name, current);
		return cases;
	}

	// A leg that ends the program by name (its `refused` words) printed a JDK's cases
	// until then, the one it ended in as far as it went, and ended with the status 1
	// and those words on its standard error.
	private static DynamicContainer javaLeg(String leg, Program program, Callable<String> run) {
		String words = (program.refused() != null) ? program.refused().get(leg) : null;
		Map<String, List<String>> cases;
		Exited ended = null;
		try {
			cases = javaCases(run.call());
		}
		catch (Skipped skipped) {
			return dynamicContainer(leg,
					Stream.of(dynamicTest("(skipped)", () -> abort(Objects.requireNonNull(skipped.getMessage())))));
		}
		catch (Exception | StackOverflowError ex) {
			if (words == null || !(ex instanceof Exited exited)) {
				return dynamicContainer(leg, Stream
					.of(dynamicTest("(execution failed)", () -> fail(program.name() + " on " + leg + ": " + ex, ex))));
			}
			ended = exited;
			cases = javaCases(exited.out);
		}
		Map<String, List<String>> printed = cases;
		Map<String, List<String>> expected = javaCases(program.expected());
		List<DynamicTest> tests = new ArrayList<>();
		if (words == null) {
			expected
				.forEach((name,
						lines) -> tests.add(dynamicTest(name.isEmpty() ? "before-the-first-case" : name,
								() -> assertThat(printed.get(name))
									.as("case '%s' of %s on %s", name, program.name(), leg)
									.isEqualTo(lines))));
			tests.add(dynamicTest("the-cases-it-printed",
					() -> assertThat(printed.keySet()).as("the cases %s printed on %s", program.name(), leg)
						.containsExactlyElementsOf(expected.keySet())));
			return dynamicContainer(leg, tests.stream());
		}
		Exited refused = ended;
		String last = List.copyOf(printed.keySet()).getLast();
		printed.forEach((name, lines) -> tests.add(dynamicTest(name.isEmpty() ? "before-the-first-case" : name, () -> {
			List<String> whole = Objects.requireNonNullElse(expected.get(name), List.<String>of());
			assertThat(lines).as("case '%s' of %s on %s", name, program.name(), leg)
				.isEqualTo(name.equals(last) ? whole.subList(0, Math.min(whole.size(), lines.size())) : whole);
		})));
		tests.add(dynamicTest("(refused)", () -> {
			assertThat(refused).as("%s on %s was to be refused, and printed %s", program.name(), leg, printed)
				.isNotNull();
			assertThat(Objects.requireNonNull(refused).status)
				.as("how %s ended on %s: %s", program.name(), leg, refused)
				.isEqualTo(1);
			assertThat(refused.err).as("what ended %s on %s", program.name(), leg).contains(words);
		}));
		return dynamicContainer(leg, tests.stream());
	}

	/**
	 * The Java subset's {@code com.sun.net.httpserver}
	 * ({@code java-http-server-spec.yaml}): a program is started as a server under the
	 * JDK running the test -- the oracle -- and on each transport, and asked the same
	 * requests in turn.
	 */
	@TestFactory
	Stream<DynamicNode> javaHttpServer() throws Exception {
		ServedPrograms spec = load(JAVA_SERVER_SPEC_RESOURCE, ServedPrograms.class);
		String originUrl = "http://127.0.0.1:" + Objects.requireNonNull(origin).getAddress().getPort();
		List<String> legs = new ArrayList<>(List.of(JDK));
		for (Leg leg : Leg.values()) {
			legs.add(leg.key());
		}
		legs.add(REACTOR);
		legs.add(CLOSED);
		legs.add(COMPONENT_CLOSED);
		List<Served> served = new ArrayList<>();
		for (Served corpus : spec.programs()) {
			List<Served> mains = new ArrayList<>(List.of(corpus.alone()));
			Objects.requireNonNullElse(corpus.mains(), Map.<String, String>of())
				.forEach((suffix, main) -> mains.add(corpus.main(suffix, main)));
			for (Served program : mains) {
				served.add(program);
				for (String profile : Objects.requireNonNullElse(program.profiles(), List.<String>of())) {
					served.add(program.under(profile));
				}
			}
		}
		List<DynamicNode> programs = new ArrayList<>();
		for (Served program : served) {
			if (ONLY != null && !ONLY.contains(program.name())) {
				continue;
			}
			if (program.profile() != null && !PROFILES.contains(program.profile())) {
				programs.add(
						dynamicContainer(program.name(),
								Stream.of(dynamicTest("(skipped)", () -> abort(program.name()
										+ " runs where -Drontolisp.fetch-spec.profiles names " + program.profile()
										+ ": each leg compiles what the profile of its pom brings")))));
				continue;
			}
			Libraries libraries;
			try {
				libraries = Libraries.of(program);
			}
			catch (am.ik.maven.MavenResolutionException ex) {
				// offline, with no copy in the local repository
				programs.add(dynamicContainer(program.name(), Stream.of(dynamicTest("(skipped)",
						() -> abort(program.name() + "'s libraries cannot be had: " + ex.getMessage())))));
				continue;
			}
			Aot aot = null;
			if (Boolean.TRUE.equals(program.aot()) || libraries.springBoot() != null) {
				try {
					aot = Aot.generate(program, libraries);
				}
				catch (Exception ex) {
					programs.add(dynamicContainer(program.name(), Stream.of(dynamicTest("(Spring's AOT engine)",
							() -> fail(program.name() + ": Spring's AOT engine: " + ex, ex)))));
					continue;
				}
			}
			Aot generated = aot;
			List<String> programLegs = new ArrayList<>(legs);
			if (generated != null) {
				programLegs.add(programLegs.indexOf(JDK) + 1, JDK_AOT);
			}
			Map<String, Callable<Answers>> runs = new java.util.LinkedHashMap<>();
			for (String leg : programLegs) {
				if (LEGS != null && !LEGS.contains(leg)) {
					continue;
				}
				String skipped = onLeg(program.skip(), leg);
				if (skipped == null && leg.equals(CLOSED)
						&& (Boolean.TRUE.equals(program.hostTimer()) || Boolean.TRUE.equals(program.tcp()))) {
					skipped = "--host-timer and --host-sockets keep the threads' scheduler: closed is size there";
				}
				String skip = skipped;
				runs.put(leg, (skip != null) ? () -> {
					throw new Skipped(skip);
				} : started(program.name() + "-served-" + leg,
						() -> serve(leg, program, libraries, generated, originUrl)));
			}
			List<DynamicNode> ran = new ArrayList<>();
			runs.forEach((leg, run) -> ran.add(servedLeg(leg, program, run)));
			programs.add(dynamicContainer(program.name(), ran.stream()));
		}
		return programs.stream();
	}

	private static DynamicContainer servedLeg(String leg, Served program, Callable<Answers> run) {
		Answers answers;
		try {
			answers = run.call();
		}
		catch (Skipped skipped) {
			return dynamicContainer(leg,
					Stream.of(dynamicTest("(skipped)", () -> abort(Objects.requireNonNull(skipped.getMessage())))));
		}
		catch (Exception | StackOverflowError ex) {
			return dynamicContainer(leg, Stream
				.of(dynamicTest("(execution failed)", () -> fail(program.name() + " on " + leg + ": " + ex, ex))));
		}
		List<DynamicTest> tests = new ArrayList<>();
		String hostErrors = hostErrors(leg, answers);
		for (Asked asked : program.requests()) {
			if (asked.sentOn(leg)) {
				tests.add(dynamicTest(asked.name(),
						() -> assertThat(answers.responses().get(asked.name()))
							.as("'%s' (%s) of %s on %s%s%s", asked.name(), asked.request(), program.name(), leg,
									unanswered(leg, answers, asked.name()), hostErrors)
							.isEqualTo(asked.expectedOn(leg))));
			}
		}
		// the host starts a component as often as it likes, and never ends it; a
		// reactor's host never ends either
		String deviated = onLeg(program.logDeviates(), leg);
		String log = (deviated != null) ? deviated : program.log();
		if (!componentKind(leg) && log != null) {
			tests.add(dynamicTest("the-lines-it-logged",
					() -> assertThat(answers.log()).as("the log of %s on %s", program.name(), leg)
						.isEqualTo(lines(log))));
		}
		// a trap is all a reactor's host sees of its end, unless the report reaches it
		if (reactorKind(leg) && program.reactorReports() != null) {
			tests.add(dynamicTest("what-ended-an-instance-it-reported",
					() -> assertThat(answers.errors()).as("the standard error of %s's host", program.name())
						.containsAll(program.reactorReports())));
		}
		if (!componentKind(leg) && !reactorKind(leg) && program.ends()) {
			tests.add(dynamicTest("it-ends-once-its-server-stopped",
					() -> assertThat(answers.exit()).as("the status %s ended with on %s", program.name(), leg)
						.isEqualTo(0)));
		}
		return dynamicContainer(leg, tests.stream());
	}

	// A reactor's program goes on after its last answer -- in a call its host still has
	// in hand, or in a turn of its own -- and its host never ends, so its log and its
	// reports are read once they have as many lines as the program is to give there, or
	// once ten seconds have passed.
	private static void loggedOnceWhole(Served program, String leg, Path stdout, Path stderr) throws Exception {
		String deviated = onLeg(program.logDeviates(), leg);
		String log = (deviated != null) ? deviated : program.log();
		int logged = (log != null) ? lines(log).size() : 0;
		List<String> reports = Objects.requireNonNullElse(program.reactorReports(), List.of());
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while ((lines(Files.readString(stdout, StandardCharsets.UTF_8)).stream()
			.filter(line -> line.startsWith(LOG_LINE))
			.count() < logged || !lines(Files.readString(stderr, StandardCharsets.UTF_8)).containsAll(reports))
				&& System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
	}

	// What the reactor's host said on its standard error, where the glue reports why it
	// answered its own 500: the one place that says it.
	private static String hostErrors(String leg, Answers answers) {
		if (!reactorKind(leg) || answers.errors().isEmpty()) {
			return "";
		}
		return "; its host's standard error begins:\n"
				+ String.join("\n", answers.errors().subList(0, Math.min(10, answers.errors().size())));
	}

	// Why a request got no response (refused, reset, timed out) and how the server's
	// standard error ends: all a failure seen only elsewhere, as on CI, leaves to read.
	private static String unanswered(String leg, Answers answers, String name) {
		String why = answers.unanswered().get(name);
		if (why == null) {
			return "";
		}
		List<String> errors = answers.errors();
		return "; no response: " + why + ((reactorKind(leg) || errors.isEmpty()) ? "" : "; its standard error ends:\n"
				+ String.join("\n", errors.subList(Math.max(0, errors.size() - 10), errors.size())));
	}

	// Starts a program as a server on one leg, asks it the requests in turn and ends
	// it: the last request stops a program that can stop; the host's is destroyed. A
	// file in a package is under its directories.
	private static Answers serve(String leg, Served program, Libraries libraries, @Nullable Aot aot, String originUrl)
			throws Exception {
		String name = Path.of(program.file()).getFileName().toString();
		String stem = name.substring(0, name.lastIndexOf('.'));
		// by the program's name: two examples' mains are com/example/Application.java,
		// and the files of one would be compiled with the other's
		Path dir = Files.createDirectories(workDir.resolve(program.name() + "-served-" + leg));
		boolean component = componentKind(leg);
		boolean reactor = reactorKind(leg);
		boolean nativeLeg = leg.equals(Leg.NATIVE.key());
		// what a profile brings is compiled by a JVM of its own, legs at once, and so is
		// a compile with system properties of its own
		Compile apart = Compile.of(program, leg);
		// every leg that binds a port tells the one it got
		int reserved = 0;
		Path source = dir.resolve(program.file());
		Files.createDirectories(source.getParent());
		Files.writeString(source,
				program.text()
					.replace(ORIGIN_MARK, originUrl)
					.replace(LEG_MARK, leg)
					.replace(PEER_MARK, Integer.toString(peer()))
					.replace(HELD_MARK, Boolean.TRUE.equals(program.tcp()) ? Integer.toString(held()) : "0")
					.replace(PORT_MARK, Integer.toString(reserved)),
				StandardCharsets.UTF_8);
		// an example of several files: the others of its directory, beside it
		if (program.example() != null) {
			Path example = Path.of("examples", program.example());
			try (Stream<Path> others = Files.list(example.getParent())) {
				for (Path other : others.filter(file -> file.toString().endsWith(".java") && !file.equals(example))
					.toList()) {
					Files.copy(other, source.resolveSibling(other.getFileName()),
							java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
		String launcher = Path.of(System.getProperty("java.home"), "bin", "java").toString();
		List<String> command = new ArrayList<>();
		List<String> options = (aot != null) ? aot.options(libraries.options()) : libraries.options();
		if (leg.equals(JDK) || leg.equals(JDK_AOT)) {
			command.add(launcher);
			if (leg.equals(JDK_AOT)) {
				command.add("-Dspring.aot.enabled=true");
			}
			String classPath = libraries.classPath(dir);
			// the source launcher compiles with no -parameters, and its classes are no
			// files Spring's AOT engine reads
			if (Boolean.TRUE.equals(program.compiled()) || libraries.parameters() || aot != null) {
				Path classes = Files.createDirectories(dir.resolve("classes"));
				List<String> javac = new ArrayList<>(List
					.of(Path.of(System.getProperty("java.home"), "bin", "javac").toString(), "-d", classes.toString()));
				if (classPath != null) {
					javac.addAll(List.of("-cp", classPath));
				}
				if (libraries.parameters()) {
					javac.add("-parameters");
				}
				// the program's files: the source and an example's others beside it
				try (Stream<Path> files = Files.list(source.getParent())) {
					files.filter(file -> file.toString().endsWith(".java"))
						.sorted()
						.forEach(file -> javac.add(file.toString()));
				}
				exec(dir, javac);
				command.addAll(List.of("-cp",
						((aot != null && leg.equals(JDK_AOT)) ? aot.classPath() + java.io.File.pathSeparator : "")
								+ classes + ((classPath != null) ? java.io.File.pathSeparator + classPath : ""),
						program.file().substring(0, program.file().lastIndexOf('.')).replace('/', '.')));
			}
			else {
				if (classPath != null) {
					command.addAll(List.of("-cp", classPath));
				}
				command.add(source.toString());
			}
		}
		else if (leg.equals(Leg.INTERPRETER.key())) {
			command.addAll((BINARY != null) ? NativeBinary.command(Path.of(BINARY), program.legMemory()) : List
				.of(launcher, "-cp", System.getProperty("java.class.path"), "am.ik.rontolisp.cli.RontoLispCli"));
			command.addAll(options);
			command.add(source.toString());
		}
		else if (leg.equals(Leg.JVM.key())) {
			compile(source, dir.resolve("Served.class"), apart, with(options, "--class-name", "Served"));
			command = List.of(launcher, "-cp", dir.toString(), "Served");
		}
		else if (nativeLeg) {
			Path executable = executableOf(dir, stem);
			try {
				compile(source, executable, apart, with(options, "--native"));
			}
			catch (UnsupportedOperationException ex) {
				String message = String.valueOf(ex.getMessage());
				if (message.contains(NOT_AVAILABLE) && !REQUIRED) {
					throw new Skipped(message);
				}
				throw ex;
			}
			command = List.of(executable.toString());
		}
		else if (reactor) {
			if (!am.ik.rontolisp.testsupport.HostBoundaryRuns.nodeAvailable()) {
				throw new Skipped("no node on PATH");
			}
			// a store's answers are promises, which the module awaits through JSPI, and
			// so are the host's timer, the requests a request waits for and its fetches
			boolean keyvalue = Boolean.TRUE.equals(program.keyvalue());
			boolean blobstore = Boolean.TRUE.equals(program.blobstore());
			boolean timer = Boolean.TRUE.equals(program.hostTimer());
			boolean fetches = Boolean.TRUE.equals(program.fetches());
			if ((keyvalue || blobstore || timer || fetches) && !REACTOR_JSPI) {
				throw new Skipped(
						"no JSPI in this node: " + (keyvalue ? "the store of wasi:keyvalue answers promises"
								: blobstore ? "the buckets of wasi:blobstore answer promises" : timer
										? "the host's timer and the requests a request waits for suspend through it"
										: "the host's fetch is awaited suspended"));
			}
			// a socket's waits are promises too
			boolean tcp = Boolean.TRUE.equals(program.tcp());
			if (tcp && !REACTOR_JSPI) {
				throw new Skipped("no JSPI in this node: a socket is waited for suspended");
			}
			// the entropy a session's id is drawn from is the host's, and so is what
			// answers the client; a body crosses as its octets; what the program prints
			// is the host's log; its sockets are the host's
			List<String> flags = new ArrayList<>(List.of("--no-wasi", "--host-random", "--host-output", "--host-fetch",
					"--host-boundary=streaming", "--emit-js-glue"));
			if (tcp) {
				flags.add("--host-sockets");
			}
			if (timer) {
				flags.add("--host-timer");
			}
			if (leg.equals(CLOSED)) {
				flags.add("--optimize=closed");
			}
			compile(source, dir.resolve("worker.wasm"), apart, with(options, flags.toArray(String[]::new)));
			Path host = dir.resolve("host.mjs");
			Files.writeString(host, REACTOR_HOST, StandardCharsets.UTF_8);
			command = List.of("node", am.ik.rontolisp.testsupport.HostBoundaryRuns.JSPI_FLAG, host.toString());
		}
		else if (Boolean.TRUE.equals(program.keyvalue())) {
			if (WICKET == null) {
				throw new Skipped("no -Drontolisp.wicket: the component imports wasi:keyvalue@0.2.0-draft2, which "
						+ "sluice-wicket-runtime-wasi provides and wasmtime serve does not");
			}
			Path served = dir.resolve(stem + ".wasm");
			compile(source, served, apart, with(options, componentFlags(leg)));
			command = List.of(WICKET, "--listen", "127.0.0.1:0", "--keyvalue-file",
					dir.resolve("keyvalue.db").toString(), "--wasm", "served.local=" + served + "?wasi=keyvalue");
		}
		else {
			if (!HostWasmtime.isAvailable()) {
				throw new Skipped("no usable wasmtime on PATH");
			}
			Path served = dir.resolve(stem + ".wasm");
			compile(source, served, apart, with(options, componentFlags(leg)));
			command = new ArrayList<>(List.of("wasmtime", "serve", "--addr", "127.0.0.1:0"));
			if (Boolean.TRUE.equals(program.tcp())) {
				// what a served component's sockets need of their host
				command.addAll(List.of("-S", "cli=y", "-S", "inherit-network=y"));
			}
			command.add(served.toString());
		}
		Path stdout = dir.resolve("served.out");
		Path stderr = dir.resolve("served.err");
		ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile())
			.redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
			.redirectOutput(stdout.toFile())
			.redirectError(stderr.toFile());
		// an example's port is its environment's: PORT, and SERVER_PORT, whose
		// server.port a Spring Boot application binds
		builder.environment().put("PORT", Integer.toString(reserved));
		builder.environment().put("SERVER_PORT", Integer.toString(reserved));
		Process process = start(builder);
		try {
			// the reactor's host says its port, ahead of what the program prints
			int port = servedPort(process, stdout, stderr, program.startLimit(),
					reactor ? Pattern.compile("^listening (\\d+)$", Pattern.MULTILINE) : !component
							? Pattern.compile(Objects.requireNonNullElse(program.listening(), "^listening (\\d+)$"),
									Pattern.MULTILINE)
							: Boolean.TRUE.equals(program.keyvalue())
									? Pattern.compile("listening on 127\\.0\\.0\\.1:(\\d+) ")
									: Pattern.compile("Serving HTTP on http://127\\.0\\.0\\.1:(\\d+)/"));
			Map<String, List<String>> responses = new java.util.LinkedHashMap<>();
			Map<String, String> unanswered = new java.util.concurrent.ConcurrentHashMap<>();
			// the client keeps the cookies it is sent, as a browser does
			try (java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
				.version(java.net.http.HttpClient.Version.HTTP_1_1)
				.cookieHandler(new java.net.CookieManager())
				.build()) {
				for (Asked asked : program.requests()) {
					if (asked.sentOn(leg)) {
						responses.put(asked.name(), shownOf(program,
								ask(client, port, asked, leg, why -> unanswered.put(asked.name(), why))));
					}
				}
			}
			Integer exit = null;
			if (!component && !reactor && program.ends() && process.waitFor(60, TimeUnit.SECONDS)) {
				exit = process.exitValue();
			}
			if (reactor) {
				loggedOnceWhole(program, leg, stdout, stderr);
			}
			List<String> log = new ArrayList<>();
			for (String line : lines(Files.readString(stdout, StandardCharsets.UTF_8))) {
				if (line.startsWith(LOG_LINE)) {
					log.add(line);
				}
			}
			return new Answers(responses, unanswered, log, lines(Files.readString(stderr, StandardCharsets.UTF_8)),
					exit);
		}
		finally {
			process.destroyForcibly().waitFor();
		}
	}

	private static String[] componentFlags(String leg) {
		return oneThread(leg) ? new String[] { "--component", "--optimize=closed" } : new String[] { "--component" };
	}

	// The flags of a compile, then the options of a served program's libraries.
	private static String[] with(List<String> options, String... flags) {
		List<String> all = new ArrayList<>(List.of(flags));
		all.addAll(options);
		return all.toArray(String[]::new);
	}

	// A response without the lines the program leaves unshown, each group of a mask
	// shown as "...".
	private static List<String> shownOf(Served program, List<String> response) {
		List<Pattern> unshown = Objects.requireNonNullElse(program.unshown(), List.<String>of())
			.stream()
			.map(Pattern::compile)
			.toList();
		List<Pattern> masks = Objects.requireNonNullElse(program.masked(), List.<String>of())
			.stream()
			.map(Pattern::compile)
			.toList();
		List<String> shown = new ArrayList<>();
		for (String line : response) {
			if (unshown.stream().anyMatch(p -> p.matcher(line).find())) {
				continue;
			}
			String masked = line;
			for (Pattern mask : masks) {
				Matcher matcher = mask.matcher(masked);
				StringBuilder out = new StringBuilder();
				int from = 0;
				while (matcher.find()) {
					out.append(masked, from, matcher.start(1)).append("...");
					from = matcher.end(1);
				}
				masked = out.append(masked.substring(from)).toString();
			}
			shown.add(masked);
		}
		return shown;
	}

	// The port a served program says it listens on: the line is waited for while the
	// program runs.
	private static int servedPort(Process process, Path stdout, Path stderr, int seconds, Pattern line)
			throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
		while (System.nanoTime() < deadline) {
			// wasmtime serve says it on its standard error
			Matcher said = line.matcher(Files.readString(stdout, StandardCharsets.UTF_8)
					+ Files.readString(stderr, StandardCharsets.UTF_8));
			if (said.find()) {
				return Integer.parseInt(said.group(1));
			}
			if (!process.isAlive()) {
				break;
			}
			Thread.sleep(50);
		}
		throw new IllegalStateException("the served program never said where it listens\n--- stdout ---\n"
				+ Files.readString(stdout) + "--- stderr ---\n" + Files.readString(stderr));
	}

	// One request, or the same one several times at once, and what came back: the
	// status, the fields the request shows, the body's lines (its octets in hex where
	// the request's are and they are no text); WHY is told why no response came back.
	private static List<String> ask(java.net.http.HttpClient client, int port, Asked asked, String leg,
			java.util.function.Consumer<String> why) throws Exception {
		int space = asked.request().indexOf(' ');
		byte[] body = (asked.hex() != null) ? java.util.HexFormat.of().parseHex(asked.hex())
				: (asked.body() != null) ? asked.body().getBytes(StandardCharsets.UTF_8) : null;
		// a request may name the test's origin: what a program that relays is to ask
		String target = asked.request()
			.substring(space + 1)
			.replace(ORIGIN_MARK, "http://127.0.0.1:" + Objects.requireNonNull(origin).getAddress().getPort());
		java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest
			.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + target))
			.timeout(java.time.Duration
				.ofSeconds((asked.unanswered() != null && asked.expectedOn(leg).equals(List.of(NO_RESPONSE)))
						? asked.unanswered() : 120))
			.method(asked.request().substring(0, space),
					(body == null) ? java.net.http.HttpRequest.BodyPublishers.noBody()
							: java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
		if (asked.headers() != null) {
			asked.headers().forEach(builder::header);
		}
		java.net.http.HttpRequest request = builder.build();
		String first = asked.first();
		String meanwhile = asked.meanwhile();
		if (meanwhile != null) {
			// a chunk is on its way when its write returns but where a response goes
			// whole: a --native executable and a reactor
			boolean streamed = !leg.equals(Leg.NATIVE.key()) && !reactorKind(leg);
			int told = streamed ? Objects.requireNonNull(first).getBytes(StandardCharsets.UTF_8).length : 0;
			CountDownLatch waiting = new CountDownLatch(1);
			CountDownLatch answered = new CountDownLatch(streamed ? 1 : 0);
			Callable<List<String>> held = started("held-" + leg, () -> answered(why, () -> {
				try {
					java.net.http.HttpResponse<InputStream> response = client.send(request,
							java.net.http.HttpResponse.BodyHandlers.ofInputStream());
					try (InputStream in = response.body()) {
						ByteArrayOutputStream whole = new ByteArrayOutputStream();
						whole.write(in.readNBytes(told));
						waiting.countDown();
						answered.await();
						in.transferTo(whole);
						return shown(asked, response.statusCode(), response.headers(), whole.toByteArray());
					}
				}
				finally {
					waiting.countDown();
				}
			}));
			if (streamed) {
				waiting.await();
			}
			int method = meanwhile.indexOf(' ');
			try {
				client.send(java.net.http.HttpRequest
					.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + meanwhile.substring(method + 1)))
					.timeout(java.time.Duration.ofSeconds(120))
					.method(meanwhile.substring(0, method), java.net.http.HttpRequest.BodyPublishers.noBody())
					.build(), java.net.http.HttpResponse.BodyHandlers.discarding());
			}
			finally {
				answered.countDown();
			}
			return held.call();
		}
		if (first != null) {
			String key = "stream-" + leg;
			if (asked.deviates() != null && asked.deviates().containsKey(leg)) {
				SEEN_SECONDS.put(key, UNSEEN_SECONDS);
			}
			return answered(why, () -> {
				java.net.http.HttpResponse<InputStream> response = client.send(request,
						java.net.http.HttpResponse.BodyHandlers.ofInputStream());
				try (InputStream in = response.body()) {
					byte[] head = in.readNBytes(first.getBytes(StandardCharsets.UTF_8).length);
					SEEN.computeIfAbsent(key, made -> new CountDownLatch(1)).countDown();
					ByteArrayOutputStream whole = new ByteArrayOutputStream();
					whole.write(head);
					in.transferTo(whole);
					return shown(asked, response.statusCode(), response.headers(), whole.toByteArray());
				}
			});
		}
		int times = (asked.times() != null) ? asked.times() : 1;
		List<Callable<List<String>>> sent = new ArrayList<>();
		for (int i = 0; i < times; i++) {
			sent.add(started("ask-" + leg + "-" + i, () -> answered(why, () -> {
				java.net.http.HttpResponse<byte[]> response = client.send(request,
						java.net.http.HttpResponse.BodyHandlers.ofByteArray());
				return shown(asked, response.statusCode(), response.headers(), response.body());
			})));
		}
		// several at once answer as one when every answer is the same
		java.util.LinkedHashSet<List<String>> distinct = new java.util.LinkedHashSet<>();
		for (Callable<List<String>> one : sent) {
			distinct.add(one.call());
		}
		List<String> all = new ArrayList<>();
		distinct.forEach(all::addAll);
		return all;
	}

	private static List<String> answered(java.util.function.Consumer<String> why, Callable<List<String>> exchange)
			throws Exception {
		try {
			return exchange.call();
		}
		catch (IOException ex) {
			why.accept(ex + ((ex.getCause() != null) ? " (" + ex.getCause() + ")" : ""));
			return List.of(NO_RESPONSE);
		}
	}

	private static List<String> shown(Asked asked, int status, java.net.http.HttpHeaders headers, byte[] body)
			throws java.security.GeneralSecurityException {
		List<String> shown = new ArrayList<>();
		shown.add(Integer.toString(status));
		if (asked.show() != null) {
			for (String name : asked.show()) {
				for (String value : headers.allValues(name)) {
					shown.add(name + ": " + value);
				}
			}
		}
		if (Boolean.TRUE.equals(asked.digest())) {
			shown.add(body.length + " octets of SHA-256 " + java.util.HexFormat.of()
				.formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(body)));
		}
		else if (body.length > 0) {
			shown.addAll((asked.hex() != null && !isText(body)) ? List.of(java.util.HexFormat.of().formatHex(body))
					: lines(new String(body, StandardCharsets.UTF_8)));
		}
		return shown;
	}

	private static boolean isText(byte[] body) {
		try {
			StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(body));
			return true;
		}
		catch (java.nio.charset.CharacterCodingException ex) {
			return false;
		}
	}

	private static Stream<DynamicNode> corpus(String resource, String fileName) throws Exception {
		Spec spec = loadSpec(resource);
		String originUrl = "http://127.0.0.1:" + Objects.requireNonNull(origin).getAddress().getPort();
		// The four runs share nothing but the origin, which serves each request on a
		// thread of its own, so they run at once; the slices are built once all four
		// have answered.
		List<Callable<String>> runs = new ArrayList<>();
		for (Leg leg : Leg.values()) {
			String program = program(spec.on(leg), originUrl, leg, fileName.endsWith(".clj"));
			runs.add(started(leg.key(), () -> run(leg, program, fileName)));
		}
		List<DynamicNode> legs = new ArrayList<>();
		for (Leg leg : Leg.values()) {
			legs.add(leg(leg, spec.on(leg), runs.get(leg.ordinal())));
		}
		return legs.stream();
	}

	// The cases in order, each followed by the form printing its end mark. The mark goes
	// after its case, not before: a Clojure program's ns form comes first.
	private static String program(List<Case> cases, String originUrl, Leg leg, boolean clojure) {
		StringBuilder program = new StringBuilder();
		for (Case c : cases) {
			program.append(c.source().replace(ORIGIN_MARK, originUrl).replace(LEG_MARK, leg.key()))
				.append(clojure ? "(println \"" : "(write-line \"")
				.append(CASE_END)
				.append(c.name())
				.append("\")\n");
		}
		return program.toString();
	}

	/**
	 * What a program printed for one case, and the name its end mark carried: null for
	 * what it printed after its last mark.
	 */
	record Slice(@Nullable String name, List<String> lines) {

	}

	// The output cut at each end mark. A case whose last line has no line end leaves that
	// line on the mark's, before the mark.
	private static List<Slice> slices(String output) {
		List<Slice> slices = new ArrayList<>();
		List<String> current = new ArrayList<>();
		for (String line : lines(output)) {
			int mark = line.indexOf(CASE_END);
			if (mark < 0) {
				current.add(line);
				continue;
			}
			if (mark > 0) {
				current.add(line.substring(0, mark));
			}
			slices.add(new Slice(line.substring(mark + CASE_END.length()), current));
			current = new ArrayList<>();
		}
		slices.add(new Slice(null, current));
		return slices;
	}

	private static DynamicContainer leg(Leg leg, List<Case> cases, Callable<String> run) {
		List<Slice> slices;
		try {
			slices = slices(run.call());
		}
		catch (Skipped skipped) {
			return dynamicContainer(leg.name(),
					Stream.of(dynamicTest("(skipped)", () -> abort(Objects.requireNonNull(skipped.getMessage())))));
		}
		catch (Exception | StackOverflowError ex) {
			return dynamicContainer(leg.name(),
					Stream.of(dynamicTest("(execution failed)", () -> fail(leg + ": " + ex, ex))));
		}
		List<DynamicTest> tests = new ArrayList<>();
		for (int i = 0; i < cases.size(); i++) {
			Case c = cases.get(i);
			// Past the slice after the last mark, a case the program never started.
			Slice slice = (i < slices.size()) ? slices.get(i) : new Slice(null, List.of());
			tests.add(dynamicTest(c.name(), () -> {
				assertThat(slice.name())
					.as("the end mark of case '%s' on %s (the program stopped first, having printed %s)", c.name(), leg,
							slice.lines())
					.isEqualTo(c.name());
				assertThat(slice.lines())
					.as("case '%s' on %s%n--- source ---%n%s--- end source ---", c.name(), leg, c.source())
					.containsExactlyElementsOf(c.expectedLines());
			}));
		}
		List<String> after = (slices.size() > cases.size()) ? slices.get(cases.size()).lines() : List.of();
		tests.add(dynamicTest("after-the-last-case",
				() -> assertThat(after).as("what %s printed after its last case", leg).isEmpty()));
		return dynamicContainer(leg.name(), tests.stream());
	}

	/** A leg this machine cannot run; its container reports the reason as a skip. */
	private static final class Skipped extends Exception {

		Skipped(String message) {
			super(message);
		}

	}

	private static String run(Leg leg, String program, String fileName) throws Exception {
		return run(leg, program, fileName, HTTP_HOST);
	}

	// HOST is what a component asks of wasmtime: the HTTP client, or sockets.
	private static String run(Leg leg, String program, String fileName, List<String> host) throws Exception {
		return run(leg, program, fileName, host, leg.key(), "--component");
	}

	// The run under the name of a leg, the component compiled with FLAGS.
	private static String run(Leg leg, String program, String fileName, List<String> host, String named,
			String... flags) throws Exception {
		String stem = fileName.substring(0, fileName.lastIndexOf('.'));
		Path dir = Files.createDirectories(workDir.resolve(stem + "-" + named));
		Path source = dir.resolve(fileName);
		Files.writeString(source, program.replace(SCRATCH_MARK, dir.toAbsolutePath().toString()),
				StandardCharsets.UTF_8);
		return switch (leg) {
			case INTERPRETER -> interpret(source);
			case JVM -> {
				compile(source, dir.resolve("FetchSpec.class"), "--class-name", "FetchSpec");
				yield exec(dir, List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
						dir.toString(), "FetchSpec"));
			}
			case NATIVE -> {
				Path executable = executableOf(dir, stem);
				try {
					compile(source, executable, "--native");
				}
				catch (UnsupportedOperationException ex) {
					String message = String.valueOf(ex.getMessage());
					if (message.contains(NOT_AVAILABLE) && !REQUIRED) {
						throw new Skipped(message);
					}
					throw ex;
				}
				yield exec(dir, List.of(executable.toString()));
			}
			case COMPONENT -> {
				if (!HostWasmtime.isAvailable()) {
					throw new Skipped("no usable wasmtime on PATH");
				}
				Path component = dir.resolve(stem + ".wasm");
				compile(source, component, flags);
				List<String> command = new ArrayList<>(List.of("wasmtime", "run"));
				command.addAll(host);
				command.addAll(List.of("--dir", dir.toAbsolutePath().toString(), component.toString()));
				yield exec(dir, command);
			}
		};
	}

	private static String interpret(Path source) throws Exception {
		if (BINARY != null) {
			List<String> command = new ArrayList<>(NativeBinary.command(Path.of(BINARY), LEG_MEMORY));
			command.add(source.toString());
			return exec(Objects.requireNonNull(source.getParent()), command);
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new RontoLispCli(new ByteArrayInputStream(new byte[0]), new PrintStream(out, true, StandardCharsets.UTF_8))
			.run(new String[] { source.toString() });
		return out.toString(StandardCharsets.UTF_8);
	}

	// A program's executable, apart from the tree its source's package directories make:
	// a case-insensitive file system (macOS) reads the executable "Httpbin" and the
	// directory "httpbin" as one name.
	private static Path executableOf(Path dir, String stem) throws IOException {
		return Files.createDirectories(dir.resolve("out")).resolve(stem);
	}

	private static void compile(Path source, Path output, String... flags) throws Exception {
		compile(source, output, Compile.IN_PROCESS, flags);
	}

	/**
	 * How a leg compiles: {@code apart}, by a process of its own where no binary is
	 * named, a JVM with its own heap; within {@code seconds}; the binary told of
	 * {@code memory} megabytes; with the system properties {@code properties}
	 * ({@code -Dname=value}), which only a process of its own takes, as it does
	 * {@code buildClock}, its {@code SOURCE_DATE_EPOCH}.
	 */
	private record Compile(boolean apart, int seconds, int memory, List<String> properties, @Nullable Long buildClock) {

		static final Compile IN_PROCESS = new Compile(false, 300, LEG_MEMORY, List.of(), null);

		static Compile of(Served program, String leg) {
			boolean started = oneThread(leg) && Boolean.TRUE.equals(program.startupImage());
			List<String> properties = started ? List.of("-Drontolisp.startup-image=true") : List.of();
			return new Compile(program.profile() != null || !properties.isEmpty(), program.compileLimit(),
					program.legMemory(), properties, started ? program.buildClock() : null);
		}

	}

	private static void compile(Path source, Path output, Compile how, String... flags) throws Exception {
		List<String> args = new ArrayList<>(List.of(source.toString(), "-o", output.toString()));
		args.addAll(List.of(flags));
		if (BINARY == null && !how.apart()) {
			new RontoLispCli(new ByteArrayInputStream(new byte[0]),
					new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))
				.run(args.toArray(String[]::new));
			return;
		}
		List<String> launch = new ArrayList<>();
		if (BINARY != null) {
			launch.addAll(NativeBinary.command(Path.of(BINARY), how.memory()));
			launch.addAll(how.properties());
		}
		else {
			launch.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
			launch.addAll(how.properties());
			launch.addAll(List.of("-cp", System.getProperty("java.class.path"), "am.ik.rontolisp.cli.RontoLispCli"));
		}
		args.addAll(0, launch);
		Path dir = Objects.requireNonNull(source.getParent());
		ProcessBuilder builder = new ProcessBuilder(args).directory(dir.toFile())
			.redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
			.redirectOutput(dir.resolve("compile.out").toFile())
			.redirectError(dir.resolve("compile.err").toFile());
		if (how.buildClock() != null) {
			builder.environment().put("SOURCE_DATE_EPOCH", Long.toString(how.buildClock()));
		}
		Process process = builder.start();
		if (!process.waitFor(how.seconds(), TimeUnit.SECONDS)) {
			process.destroyForcibly().waitFor();
			throw new IllegalStateException("compile timed out: " + String.join(" ", args));
		}
		if (process.exitValue() != 0) {
			// The binary reports the in-process exception on stderr; raise it as one so
			// both drivers skip (or fail) alike.
			String stderr = Files.readString(dir.resolve("compile.err"));
			if (stderr.contains(NOT_AVAILABLE)) {
				throw new UnsupportedOperationException(stderr.strip());
			}
			throw new IllegalStateException("compile failed (" + process.exitValue() + "): " + stderr);
		}
		// a leg asked to start from its image does: the build says where one does not
		if (!how.properties().isEmpty()) {
			String stderr = Files.readString(dir.resolve("compile.err"));
			if (stderr.contains("warning: the start-up runs where ")) {
				throw new IllegalStateException("compiled without its start-up image: " + stderr);
			}
		}
	}

	// Starts a process, again while its executable is busy: the legs write and run
	// outputs at once, and a fork on another thread holds a just-written output open
	// until that child's exec (ETXTBSY, .kb/native-output.md).
	private static Process start(ProcessBuilder builder) throws Exception {
		for (int attempt = 1;; attempt++) {
			try {
				return builder.start();
			}
			catch (IOException ex) {
				if (attempt == 50 || !String.valueOf(ex.getMessage()).contains("error: 26")) {
					throw ex;
				}
				Thread.sleep(100);
			}
		}
	}

	private static String exec(Path dir, List<String> command) throws Exception {
		Path stdout = dir.resolve("run.out");
		Path stderr = dir.resolve("run.err");
		Process process = start(new ProcessBuilder(command).directory(dir.toFile())
			.redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()))
			.redirectOutput(stdout.toFile())
			.redirectError(stderr.toFile()));
		if (!process.waitFor(300, TimeUnit.SECONDS)) {
			process.destroyForcibly().waitFor();
			throw new IllegalStateException("timed out: " + String.join(" ", command));
		}
		String out = Files.readString(stdout, StandardCharsets.UTF_8);
		if (process.exitValue() != 0) {
			throw new Exited(command.getFirst(), process.exitValue(), out,
					Files.readString(stderr, StandardCharsets.UTF_8));
		}
		return out;
	}

	/** A command that ended with a status other than 0, and what it had printed. */
	private static final class Exited extends IllegalStateException {

		private final int status;

		private final String out;

		private final String err;

		Exited(String command, int status, String out, String err) {
			super(command + " exited " + status + "\n--- stdout ---\n" + out + "--- stderr ---\n" + err);
			this.status = status;
			this.out = out;
			this.err = err;
		}

	}

	// Starts run on a thread of its own and answers its result, rethrowing what it threw.
	private static <T> Callable<T> started(String leg, Callable<T> run) {
		FutureTask<T> task = new FutureTask<>(run);
		Thread.ofPlatform().name("fetch-spec-" + leg).start(task);
		return () -> {
			try {
				return task.get();
			}
			catch (ExecutionException ex) {
				if (ex.getCause() instanceof Exception cause) {
					throw cause;
				}
				if (ex.getCause() instanceof Error cause) {
					throw cause;
				}
				throw ex;
			}
		};
	}

	private static Spec loadSpec(String resource) throws IOException {
		return load(resource, Spec.class);
	}

	private static <T> T load(String resource, Class<T> type) throws IOException {
		try (InputStream in = FetchSpecE2eTest.class.getResourceAsStream(resource)) {
			assertThat(in).as("test resource %s", resource).isNotNull();
			return YAMLMapper.builder()
				.build()
				.readValue(YamlResources.safeReader(new String(in.readAllBytes(), StandardCharsets.UTF_8)), type);
		}
	}

	private static List<String> lines(String text) {
		if (text.isEmpty()) {
			return List.of();
		}
		String trimmed = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
		return List.of(trimmed.split("\n", -1));
	}

}
