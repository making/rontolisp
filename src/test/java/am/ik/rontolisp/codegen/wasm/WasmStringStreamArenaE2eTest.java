package am.ik.rontolisp.codegen.wasm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end check that a string stream lives outside the bump arena: it costs the arena
 * nothing, and an {@code __ronto_alloc_reset} between two calls takes nothing of it away.
 * Against a JS host, because the questions are how far {@code __ronto_alloc_mark} moves
 * ACROSS calls and what a host's reset leaves -- a wasmtime run can only show the answer,
 * never the arena.
 *
 * <p>
 * An output stream is pinned in the per-write shape (65536 {@code write-char}s) and the
 * per-chunk one (64 {@code write-string}s of 1 KiB), an input stream as
 * {@code with-input-from-string} makes it: one a round over a 1 KiB string, dropped after
 * the read. {@code read-from-string} opens no stream, but stages its text in the arena
 * for the parse and has to pop it. Where no host resets the arena, a byte left there is
 * one the module never gets back.
 */
@EnabledIf("am.ik.rontolisp.codegen.wasm.WasmStringStreamArenaE2eTest#nodeIsAvailable")
class WasmStringStreamArenaE2eTest {

	static boolean nodeIsAvailable() {
		try {
			return new ProcessBuilder("node", "--version").start().waitFor() == 0;
		}
		catch (Exception ex) {
			return false;
		}
	}

	@TempDir
	Path tempDir;

	// The :string parameter is what makes this a memory-exporting module (the host arena
	// API rides on the memory helpers), and it carries the unit the loops repeat.
	private static final String MODULE = """
			(defun build-chars (unit n)
			  (let ((c (char unit 0)))
			    (length (with-output-to-string (s) (dotimes (i n) (write-char c s))))))
			(rontolisp:wasm-export 'build-chars :as "buildChars" :params '(:string :int) :returns :int)

			(defun build-strings (unit n)
			  (length (with-output-to-string (s) (dotimes (i n) (write-string unit s)))))
			(rontolisp:wasm-export 'build-strings :as "buildStrings" :params '(:string :int) :returns :int)

			(defun read-strings (unit n)
			  (let ((count 0))
			    (dotimes (i n count)
			      (with-input-from-string (s unit)
			        (peek-char nil s)
			        (read-char s)
			        (setq count (+ count 1 (length (read-line s))))))))
			(rontolisp:wasm-export 'read-strings :as "readStrings" :params '(:string :int) :returns :int)

			(defun parse-strings (unit n)
			  (let ((count 0))
			    (dotimes (i n count)
			      (setq count (+ count (length (symbol-name (read-from-string unit))))))))
			(rontolisp:wasm-export 'parse-strings :as "parseStrings" :params '(:string :int) :returns :int)

			(defvar *in* nil)
			(defvar *out* nil)
			(defun keep-streams (text)
			  (setq *in* (make-string-input-stream text))
			  (setq *out* (make-string-output-stream))
			  text)
			(rontolisp:wasm-export 'keep-streams :as "keepStreams" :params '(:string) :returns :string)

			(defun next-line (text)
			  (write-line text *out*)
			  (or (read-line *in* nil nil) "end"))
			(rontolisp:wasm-export 'next-line :as "nextLine" :params '(:string) :returns :string)

			(defun written (separator)
			  (substitute (char separator 0) #\\Newline (get-output-stream-string *out*)))
			(rontolisp:wasm-export 'written :params '(:string) :returns :string)
			""";

	private static final String DRIVER = """
			const fs = require('fs');
			const mod = new WebAssembly.Module(fs.readFileSync(process.argv[2]));
			const inst = new WebAssembly.Instance(mod, {});
			inst.exports._initialize();
			const x = inst.exports;
			// The repeated unit, staged once: 'x' for the per-character loop, 1 KiB of it
			// for the per-chunk one.
			function stage(text) {
			  const b = new TextEncoder().encode(text);
			  const p = x.__ronto_alloc(b.length);
			  new Uint8Array(x.memory.buffer, p, b.length).set(b);
			  return [p, b.length];
			}
			const one = stage('x'), kib = stage('x'.repeat(1024));
			// What ONE call of this shape leaves behind in the arena. The warm-up call is
			// what pays the one-off growth, so the second call's mark delta is the cost
			// per stream.
			function arenaCost(f, unit, n) {
			  f(unit[0], unit[1], n);
			  const before = x.__ronto_alloc_mark();
			  const len = f(unit[0], unit[1], n);
			  return [len, x.__ronto_alloc_mark() - before];
			}
			console.log(...arenaCost(x.buildChars, one, 65536));
			console.log(...arenaCost(x.buildStrings, kib, 64));
			console.log(...arenaCost(x.readStrings, kib, 64));
			console.log(...arenaCost(x.parseStrings, kib, 64));
			// What the generated glue does around a call: the argument staged, the answer
			// read, the arena put back -- so the next call's argument lies where this one's
			// did. The two streams were opened in the first call.
			function call(f, text) {
			  const mark = x.__ronto_alloc_mark();
			  const [p, n] = f(...stage(text));
			  const answer = new TextDecoder().decode(new Uint8Array(x.memory.buffer, p, n));
			  x.__ronto_alloc_reset(mark);
			  return answer;
			}
			call(x.keepStreams, 'first line\\nsecond line\\nthird line');
			for (const c of 'abcd') console.log(call(x.nextLine, c.repeat(60)));
			console.log(call(x.written, '|') === [...'abcd'].map((c) => c.repeat(60) + '|').join(''));
			""";

	@Test
	void aStringStreamLivesOutsideTheArena() throws Exception {
		List<LispVal> program = LispReader.readAllFromString(MODULE);
		byte[] wasm = WasmLispCompiler.builder().noWasi(true).build().compile(program);
		Path wasmFile = this.tempDir.resolve("strstream.wasm");
		Files.write(wasmFile, wasm);
		Path driver = this.tempDir.resolve("driver.js");
		Files.writeString(driver, DRIVER);
		// The loops move 65536 characters each and leave nothing in the arena; the lines
		// after them are what the kept streams answer across three resets, then whether
		// the output stream holds everything the calls wrote.
		assertThat(runNode(driver, wasmFile).lines()).containsExactly("65536 0", "65536 0", "65536 0", "65536 0",
				"first line", "second line", "third line", "end", "true");
	}

	private static String runNode(Path driver, Path wasmFile) throws IOException, InterruptedException {
		Process process = new ProcessBuilder("node", driver.toString(), wasmFile.toString()).redirectErrorStream(false)
			.start();
		String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		int exit = process.waitFor();
		assertThat(exit).as("node exit code, stderr: %s", stderr).isZero();
		return stdout.trim();
	}

}
