package am.ik.rontolisp.cli;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.compiler.FetchResponseShape;
import am.ik.rontolisp.eval.HostFetchLibrary;
import am.ik.rontolisp.eval.LocalTimeLibrary;
import am.ik.wasm.WasmImports;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code rontolisp:fetch} in a {@code --native} output, from the compile side: the module
 * a native output carries fetches over the runner's {@code rlhttp} imports
 * ({@code HostFetchLibrary}'s runner shape), a program that never fetches carries the
 * module it always did, and the output starts with the runner its imports need. What the
 * fetch then DOES is the cross-backend corpus's ({@code FetchSpecE2eTest}). A browser
 * page running the module it compiled answers the runner's fetch and local time zone and
 * nothing else of it, which the image's check runs ({@code web/playground-check.js}).
 */
class NativeFetchTest {

	@TempDir
	Path tempDir;

	/** The module the command line builds for a {@code .wasm} or a native output. */
	private static byte[] module(String source, @Nullable String nativePlatform) {
		return compiled(source, null, CompileFrontend.Options.builder().nativePlatform(nativePlatform));
	}

	/** The module a browser page builds to run it itself. */
	private static byte[] pageModule(String source) {
		return compiled(source, null, CompileFrontend.Options.builder().pageHosted(true));
	}

	private static byte[] compiled(String source, @Nullable String file, CompileFrontend.Options.Builder target) {
		CompileFrontend.Options options = target.wasm(true).build();
		CompileFrontend.Result frontend = CompileFrontend
			.run(CompileFrontend.Request.builder().source(source).entryFile(file).options(options).build());
		return WasmLispCompiler.builder()
			.runnerFetch(options.runnerFetchAndZone())
			.runtimeFeatures(frontend.features().names())
			.build()
			.compile(frontend.program());
	}

	@Test
	void aProgramThatNeverFetchesCarriesTheModuleItAlwaysDid() {
		// Futures included: the deferred arm of the await runtime exists only in a
		// module that can meet a deferred future.
		String source = """
				(rontolisp:async-defun twice (x) (* 2 x))
				(print (rontolisp:await (twice 21)))
				(print (rontolisp:futurep (twice 1)))
				""";
		byte[] wasm = module(source, null);
		for (String platform : NativeTarget.PLATFORMS) {
			assertThat(module(source, platform)).as("the %s module", platform).isEqualTo(wasm);
		}
		assertThat(pageModule(source)).as("the page's module").isEqualTo(wasm);
		// A page has no sockets: its module keeps Preview 1's, where a native
		// executable's asks the runner (NativeTcpTest).
		String listens = "(print (rontolisp:tcp-local-port (rontolisp:tcp-listen 0)))";
		assertThat(pageModule(listens)).isEqualTo(module(listens, null));
	}

	@Test
	void aFetchingProgramImportsTheRunnersHostAndNothingAHostWouldSupply() {
		byte[] module = module("(print (getf (rontolisp:await (rontolisp:fetch \"http://127.0.0.1:1/\")) :status))",
				"linux-x86_64");
		assertThat(WasmImports.functionFields(module, FetchResponseShape.RUNNER_IMPORT_MODULE)).containsExactly(
				FetchResponseShape.RUNNER_START_FIELD, FetchResponseShape.RUNNER_HEAD_FIELD,
				HostFetchLibrary.BODY_IMPORT_FIELD);
		assertThat(WasmLispCompiler.importModules(module)).containsExactlyInAnyOrder("wasi_snapshot_preview1",
				FetchResponseShape.RUNNER_IMPORT_MODULE);
		// A program that makes futures of its own -- the threads of a Java program --
		// runs the state machines, where the fetch's deferred future is one the poll
		// runs the thunk of: it was refused by name, and fetches over the same imports.
		byte[] suspending = module("""
				(defvar *turn* (rontolisp::%future-new))
				(rontolisp:async-defun later ()
				  (rontolisp:await *turn*)
				  (print (getf (rontolisp:await (rontolisp:fetch "http://127.0.0.1:1/")) :status)))
				(later)
				(rontolisp::%future-settle *turn* nil)
				""", "linux-x86_64");
		assertThat(WasmImports.functionFields(suspending, FetchResponseShape.RUNNER_IMPORT_MODULE)).containsExactly(
				FetchResponseShape.RUNNER_START_FIELD, FetchResponseShape.RUNNER_HEAD_FIELD,
				HostFetchLibrary.BODY_IMPORT_FIELD);
		// A page running the module answers the same imports, and the local zone's, which
		// a program asking it asks of the runner on both.
		String zoned = "(print (list (get-decoded-time)"
				+ " (getf (rontolisp:await (rontolisp:fetch \"http://127.0.0.1:1/\")) :status)))";
		for (byte[] asking : List.of(module(zoned, "linux-x86_64"), pageModule(zoned))) {
			assertThat(WasmImports.functionFields(asking, FetchResponseShape.RUNNER_IMPORT_MODULE)).containsExactly(
					FetchResponseShape.RUNNER_START_FIELD, FetchResponseShape.RUNNER_HEAD_FIELD,
					HostFetchLibrary.BODY_IMPORT_FIELD);
			assertThat(WasmImports.functionFields(asking, LocalTimeLibrary.RUNNER_IMPORT_MODULE))
				.containsExactly(LocalTimeLibrary.RUNNER_IMPORT_FIELD);
		}
		// A Java program whose threads send through the client waits for each reply among
		// them: a native module asks the runner too whether a reply's transfer has ended,
		// whether one has since it last asked, and waits for one beside its server's next
		// request; a page running the module answers the three fetch imports alone.
		String sends = """
				import java.net.URI;
				import java.net.http.HttpClient;
				import java.net.http.HttpRequest;
				import java.net.http.HttpResponse;
				public class Sends {
				    public static void main(String[] args) throws Exception {
				        new Thread(() -> System.out.println("started")).start();
				        System.out.println(HttpClient.newHttpClient()
				            .send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:1/")).build(),
				                    HttpResponse.BodyHandlers.ofString())
				            .statusCode());
				    }
				}
				""";
		assertThat(WasmImports.functionFields(
				compiled(sends, "Sends.java", CompileFrontend.Options.builder().nativePlatform("linux-x86_64")),
				FetchResponseShape.RUNNER_IMPORT_MODULE))
			.containsExactlyInAnyOrder(FetchResponseShape.RUNNER_START_FIELD, FetchResponseShape.RUNNER_HEAD_FIELD,
					HostFetchLibrary.BODY_IMPORT_FIELD, FetchResponseShape.RUNNER_ENDED_FIELD,
					FetchResponseShape.RUNNER_REPLIED_FIELD, FetchResponseShape.RUNNER_AWAIT_REPLY_FIELD);
		assertThat(WasmImports.functionFields(
				compiled(sends, "Sends.java", CompileFrontend.Options.builder().pageHosted(true)),
				FetchResponseShape.RUNNER_IMPORT_MODULE))
			.containsExactly(FetchResponseShape.RUNNER_START_FIELD, FetchResponseShape.RUNNER_HEAD_FIELD,
					HostFetchLibrary.BODY_IMPORT_FIELD);
	}

	@Test
	void aPreview1WasmStillHasNoTransportAndSaysWhichOutputsDo() {
		assertThatThrownBy(() -> module("(rontolisp:fetch \"http://127.0.0.1:1/\")", null))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--component")
			.hasMessageContaining("--native");
	}

	/**
	 * The runner is picked by what the finished module imports: {@code rlrun-net} for a
	 * fetch's {@code rlhttp} or a socket's {@code rltcp}, the plain {@code rlrun}
	 * otherwise. On Linux the output is the stub with the module appended, so it starts
	 * with the stub's bytes.
	 */
	@Test
	void theOutputStartsWithTheRunnerItsModuleNeeds() throws Exception {
		assumeTrue(NativeToolchain.availableOnHost(), "no --native shim for this host on the classpath");
		assumeTrue(System.getProperty("os.name", "").startsWith("Linux"),
				"a macOS output embeds the module in the stub's image instead of appending it");
		String host = Objects.requireNonNull(NativeTarget.hostPlatform());
		NativeToolchain toolchain = NativeToolchain.load();
		byte[] fetching = nativeOutput("fetching", "(print (rontolisp:futurep (rontolisp:fetch \"http://h/\")))");
		byte[] sockets = nativeOutput("sockets", "(print (rontolisp:tcp-local-port (rontolisp:tcp-listen 0)))");
		byte[] plain = nativeOutput("plain", "(print 1)");
		byte[] network = toolchain.stub(host, true);
		assertThat(Arrays.copyOf(fetching, network.length)).isEqualTo(network);
		assertThat(Arrays.copyOf(sockets, network.length)).isEqualTo(network);
		byte[] stub = toolchain.stub(host);
		assertThat(Arrays.copyOf(plain, stub.length)).isEqualTo(stub);
		assertThat(plain.length).isLessThan(network.length);
	}

	private byte[] nativeOutput(String name, String source) throws Exception {
		Path program = this.tempDir.resolve(name + ".lisp");
		Files.writeString(program, source);
		Path output = this.tempDir.resolve(name);
		new RontoLispCli(new ByteArrayInputStream(new byte[0]),
				new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))
			.run(new String[] { program.toString(), "--native", "-o", output.toString() });
		return Files.readAllBytes(output);
	}

}
