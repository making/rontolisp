/*
 * Checks the built playground image from node: `node web/playground-check.js [web/dist]`.
 *
 * The JVM test suite runs what the page's interpreter shows (PlaygroundReplTest), but
 * not the image: the Web Image build has one thread and one stack, and only there does
 * a Java program that starts threads take the compiled route (the module the wasm
 * backend makes of it, run by the engine the image itself runs on). This runs the
 * image's exports the way a page's worker does and compares what they answer. The
 * checks run in a child process under a time limit, so a program that never ends is a
 * failure and not a hung build. Needs a node whose WebAssembly has GC and exception
 * handling (22 or later).
 */
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");
const { spawnSync } = require("child_process");
const { Worker } = require("worker_threads");

const dist = path.resolve(process.argv[2] || path.join(__dirname, "dist"));
const LIMIT_MILLIS = 300000;

const POOL = `void main() {
    Map<String, Integer> lengths = new ConcurrentHashMap<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        for (String word : List.of("one", "three", "seven")) {
            pool.execute(() -> lengths.put(word, word.length()));
        }
    }
    CompletableFuture<Integer> total = CompletableFuture.supplyAsync(() -> lengths.get("three"))
        .thenApply(n -> n + lengths.size());
    IO.println(lengths + " " + total.join());
}
`;

// a resource by a name computed where the program runs: the uploads are listed
const PLACED = `void main() throws Exception {
    IO.println(new geo.Place("x") + new String(geo.Place.class.getResourceAsStream("NAME.TXT".toLowerCase()).readAllBytes()));
}
`;

const NEVER_ENDS = (answer) => answer.startsWith("ERROR:") && answer.includes("this wait would never end");

// The client example of doc/*/java/index.md, and a request with a body of octets:
// sendAsync reaches a pool, so it runs compiled.
const CLIENT = `import module java.net.http;

void main() throws IOException, InterruptedException {
    HttpClient client = HttpClient.newHttpClient();
    HttpRequest request = HttpRequest.newBuilder(URI.create("https://httpbin.ik.am/get"))
        .header("Accept", "application/json")
        .build();
    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
    IO.println(response.statusCode() + " " + response.headers().firstValue("content-type").orElse("none"));
    HttpRequest missing = HttpRequest.newBuilder(URI.create("https://httpbin.ik.am/status/404")).build();
    IO.println(client.sendAsync(missing, HttpResponse.BodyHandlers.discarding())
        .thenApply(HttpResponse::statusCode)
        .join());
    HttpRequest octets = HttpRequest.newBuilder(URI.create("https://httpbin.ik.am/post"))
        .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[] { -1, 0, 65 }))
        .build();
    IO.println(client.send(octets, HttpResponse.BodyHandlers.ofString()).body());
}
`;

// node has no XMLHttpRequest: a synchronous one answering the addresses of CLIENT stands
// in for a worker's, its fields in no order and of either case, and keeps what it was
// asked.
const SENT = [];
const REPLIES = {
	"https://httpbin.ik.am/get": [200, { "Date": "Sun, 29 Nov 2026 00:00:00 GMT", "Content-Type": "application/json",
		"access-control-allow-origin": "*" }, "{\"url\": \"https://httpbin.ik.am/get\"}\n"],
	"https://httpbin.ik.am/status/404": [404, { "access-control-allow-origin": "*" }, ""],
	"https://httpbin.ik.am/post": [200, {}, "posted"],
	// octets no charset reads, and a field whose value holds U+0001 (named as a browser's
	// XHR names it to the interpreter, which takes the names as they come)
	"https://httpbin.ik.am/octets": [200, { "content-type": "application/octet-stream", "x-mark": "a\u0001b" },
		new Uint8Array([0xff, 0xfe, 0x41, 0x00, 0x80])],
	"https://httpbin.ik.am/octets/unmarked": [200, { "content-type": "application/octet-stream" },
		new Uint8Array([0xff, 0xfe, 0x41, 0x00, 0x80])],
	// a head that takes a second, which the broker's fetch below waits for
	"https://httpbin.ik.am/delay/1": [200, {}, "late", 1000],
};
globalThis.XMLHttpRequest = class {
	open(method, url, asynchronous) { this.request = { method, url, asynchronous, fields: [] }; }
	set responseType(type) { this.request.responseType = type; }
	overrideMimeType(type) { this.request.mime = type; }
	setRequestHeader(name, value) { this.request.fields.push([name.toLowerCase(), value]); }
	send(body) {
		this.request.body = body instanceof Uint8Array ? [...body].join(" ") : body;
		SENT.push(this.request);
		const reply = REPLIES[this.request.url];
		if (this.request.asynchronous !== false || !reply) throw new Error("NetworkError: " + this.request.url);
		[this.status, this.fields] = reply;
		this.response = (typeof reply[2] === "string" ? new TextEncoder().encode(reply[2]) : reply[2]).buffer;
	}
	getResponseHeader(name) {
		const found = Object.keys(this.fields).find((field) => field.toLowerCase() === name.toLowerCase());
		return found === undefined ? null : this.fields[found];
	}
	getAllResponseHeaders() {
		return Object.entries(this.fields).map(([name, value]) => name + ": " + value + "\r\n").join("");
	}
};

// A worker whose page brokers its requests posts each one and blocks in Atomics.wait
// until the page wrote the reply, so the broker runs in a thread of its own: the
// playground's, lispresen's player's, and the one a deck rendered before the octets
// crossed carries, which reads the body as text.
const source = (file, from, to) => {
	const text = fs.readFileSync(path.join(__dirname, file), "utf8");
	return text.slice(text.indexOf(from), text.indexOf(to, text.indexOf(from)));
};
const BROKERS = {
	playground: source("playground.html", "async function brokerFetch(m) {", "\n\t\tworker.onmessage"),
	lispresen: source("../lispresen/src/player.lisp", "function broker(m){", "function label(k){"),
	text: `function broker(m) {
		var i32 = new Int32Array(m.sab, 0, 2);
		fetch(m.url).then(function (r) { return r.text().then(function (t) {
			var fields = "";
			r.headers.forEach(function (v, n) { fields += n + ": " + v + "\\r\\n"; });
			return r.status + "\\u0001" + fields + "\\u0001" + t;
		}); }).then(function (t) {
			var p = new TextEncoder().encode(t);
			new Uint8Array(m.sab).set(p, 8); i32[1] = p.length; Atomics.store(i32, 0, 1); Atomics.notify(i32, 0);
		});
	}`,
};
const BROKER_THREAD = `const { parentPort, workerData } = require("worker_threads");
const NL = "\\n";
globalThis.fetch = async (url, init) => {
	const reply = workerData.replies[url];
	if (!reply) throw new TypeError("Failed to fetch");
	if (reply[3]) {
		await new Promise((resolve, reject) => {
			const timer = setTimeout(resolve, reply[3]);
			init?.signal?.addEventListener("abort", () => {
				clearTimeout(timer);
				reject(new DOMException("This operation was aborted", "AbortError"));
			});
		});
	}
	return new Response(reply[2], { status: reply[0], headers: reply[1] });
};
const broker = eval("(function () {" + workerData.source + "; return typeof brokerFetch === 'function' ? brokerFetch : broker; })()");
parentPort.on("message", broker);`;

// What a program answers with the image in a worker whose page brokers its requests.
function brokered(name, run) {
	const thread = new Worker(BROKER_THREAD, { eval: true, workerData: { source: BROKERS[name], replies: REPLIES } });
	Object.assign(globalThis, { importScripts() { }, rontoFetchBroker: true, postMessage: (m) => thread.postMessage(m) });
	try {
		return run();
	} finally {
		delete globalThis.importScripts;
		delete globalThis.rontoFetchBroker;
		delete globalThis.postMessage;
		thread.terminate();
	}
}

const OCTETS = (url) => `(let* ((reply (rontolisp:await (rontolisp:fetch "${url}")))
       (body (getf reply :body)) (octets nil))
  (loop for chunk = (rontolisp:await (rontolisp:stream-read body))
        while chunk do (setq octets (append octets (coerce chunk 'list))))
  (format nil "~a [~a] ~a" (getf reply :status) (cdr (assoc "x-mark" (getf reply :headers) :test #'equal)) octets))`;

// A head due within 100 ms that takes a second, and a reply in time under both limits.
const TIMED = `(list (handler-case (progn (rontolisp:await (rontolisp:fetch "https://httpbin.ik.am/delay/1"
                                                                    '(:first-byte-timeout 100)))
                                  :answered)
                       (error (c) (if (search "request timed out" (princ-to-string c)) :timed-out (princ-to-string c))))
                     (getf (rontolisp:await (rontolisp:fetch "https://httpbin.ik.am/get"
                                                             '(:first-byte-timeout 60000 :connect-timeout 60000)))
                           :status))`;

// [what is checked, language, export (or what calls the image), arguments, what it answers (a string or a test)]
const CHECKS = [
	["a reply's octets reach the interpreter as they came: through a synchronous request, the playground's"
		+ " broker and lispresen's; a broker that reads the body as text gives that text's UTF-8 octets", "lisp",
		(marked, unmarked) => {
			const answers = [
				globalThis.rontoEval(OCTETS(marked)),
				brokered("playground", () => globalThis.rontoEval(OCTETS(marked))),
				brokered("lispresen", () => globalThis.rontoEval(OCTETS(marked))),
				// a field holding U+0001 cuts that broker's text short of its body
				brokered("text", () => globalThis.rontoEval(OCTETS(unmarked))),
			];
			SENT.splice(0);
			return answers.join("\n");
		},
		["https://httpbin.ik.am/octets", "https://httpbin.ik.am/octets/unmarked"],
		["\"200 [a\u0001b] (255 254 65 0 128)\"", "\"200 [a\u0001b] (255 254 65 0 128)\"",
			"\"200 [a\u0001b] (255 254 65 0 128)\"", "\"200 [NIL] (239 191 189 239 191 189 65 0 239 191 189)\""]
			.join("\n")],
	["the playground's broker aborts a fetch whose head is not in by its first-byte timeout; a connect timeout"
		+ " is the browser's; a synchronous request refuses a first-byte timeout and keeps a connect one", "lisp",
		() => {
			const answers = [
				brokered("playground", () => globalThis.rontoEval(TIMED)),
				globalThis.rontoEval(`(handler-case (rontolisp:await (rontolisp:fetch "https://httpbin.ik.am/get"
                                                                       '(:first-byte-timeout 60000)))
                                  (error (c) (princ-to-string c)))`),
				globalThis.rontoEval(`(getf (rontolisp:await (rontolisp:fetch "https://httpbin.ik.am/get"
                                                                       '(:connect-timeout 60000)))
                                  :status)`),
			];
			SENT.splice(0);
			return answers.join("\n");
		},
		[], (answer) => {
			const [timed, refused, connected] = answer.split("\n");
			return timed === "(:TIMED-OUT 200)" && refused.includes(":first-byte-timeout needs the playground's fetch broker")
				&& connected === "200";
		}],
	["a Java program runs on the interpreter", "java", "rontoRunProgram",
		["void main() { IO.println(\"hello \" + (1 + 2)); }", ""], "hello 3\n"],
	["a Java program that starts threads runs compiled, its threads taking turns", "java", "rontoRunProgram",
		[POOL, ""], "{one=3, seven=5, three=5} 8\n"],
	["a thread that sleeps and one that waits for it", "java", "rontoRunProgram",
		[`void main() throws InterruptedException {
    Thread late = new Thread(() -> {
        try { Thread.sleep(20); } catch (InterruptedException e) { }
        IO.println("late");
    });
    late.start();
    IO.println("started");
    late.join();
    IO.println("joined " + IO.readln());
}
`, "in\n"], "started\nlate\njoined in\n"],
	["what a Java program leaves uncaught is shown, not sent to the console", "java", "rontoRunProgram",
		["void main() { throw new IllegalStateException(\"no\"); }", ""],
		(answer) => answer.includes("Exception in thread \"main\" java.lang.IllegalStateException: no")],
	["a program that starts threads ends where it exits: no finally runs, no trap follows", "java", "rontoRunProgram",
		[`void main() throws InterruptedException {
    Thread worker = new Thread(() -> IO.println("worked"));
    worker.start();
    worker.join();
    try {
        System.exit(3);
    }
    finally {
        IO.println("not after the exit");
    }
}
`, ""], "worked\n"],
	["and sends its requests through the page: the client example prints what it prints on the CLI", "java",
		"rontoRunProgram", [CLIENT, ""], (answer) => {
			const sent = SENT.splice(0);
			return answer === "200 application/json\n404\nposted\n"
				&& sent.map((r) => r.method + " " + r.body).join() === "GET null,GET null,POST 255 0 65"
				&& sent.every((r) => r.asynchronous === false && r.responseType === "arraybuffer"
					&& !r.fields.some(([name]) => name === "user-agent"))
				&& sent[0].fields.some(([name, value]) => name === "accept" && value === "application/json");
		}],
	["and it asks the page for the local time zone, as the interpreter does", "java", "rontoRunProgram",
		[`void main() throws InterruptedException {
    Thread zone = new Thread(() -> IO.println(ZoneId.systemDefault() + " "
        + LocalDateTime.ofInstant(Instant.ofEpochSecond(0), ZoneId.systemDefault())));
    zone.start();
    zone.join();
}
`, ""], "+09:00 1970-01-01T09:00\n"],
	["a buffer of the Java session starts no thread, and says so", "java", "rontoEval",
		["new Thread(() -> IO.println(\"task\")).start()"],
		(answer) => answer.includes("a thread is started only by a whole program in the browser")],
	["a wait nothing can end is refused in words, not waited for", "lisp", "rontoEval",
		["(let ((m (rontolisp:make-mutex)) (cv (rontolisp::%condition-variable-new)))"
			+ " (rontolisp:mutex-acquire m) (rontolisp::%condition-wait cv m nil))"], NEVER_ENDS],
	["and so is a join of the thread that joins", "lisp", "rontoEval",
		["(rontolisp:join-thread (rontolisp:current-thread))"], NEVER_ENDS],
	["and a Clojure promise nothing delivers, after one deref that gave up in time", "clojure",
		"rontoRunProgram", ["(def p (promise)) (println (deref p 10 :timeout)) @p", ""], NEVER_ENDS],
	["a Clojure future runs its body, on the one thread", "clojure", "rontoRunProgram",
		["(println @(future (+ 1 2)) (pmap inc [1 2]))", ""], "3 (2 3)\n"],
	["what the image holds no reflection for is said in words, not thrown at the page", "clojure",
		"rontoRunProgram", ["(.get (proxy [java.util.function.Supplier] [] (get [] 1)))", ""],
		(answer) => answer.startsWith("ERROR:") && answer.includes("the browser playground")],
	["the compile buttons run the command line's pipeline: a macro is expanded, a dead definition left out",
		"lisp", "rontoCompileWasm",
		["(defmacro twice (x) `(* 2 ,x)) (defun dead (x) (load x)) (print (twice 21))"],
		(answer) => printed(answer).includes("42") && answer.length < 2000],
	["and what a dead definition has wrong is said", "lisp", "rontoCompileJvm",
		["(defun dead (x) (rontolisp:await x)) (print 1)", "Main"],
		(answer) => answer.startsWith("ERROR:") && answer.includes("AWAIT is only allowed")],
	["a file is uploaded", "java", "rontoPutFile",
		["geo/Place.java", "package geo;\npublic record Place(String name) { }\n"],
		(answer) => answer.split("\n").includes("geo/Place.java")],
	["a resource is uploaded", "java", "rontoPutFile", ["geo/name.txt", " named"],
		(answer) => answer.split("\n").includes("geo/name.txt")],
	["the uploads are a Java program's source tree: a class it names is read from one", "java", "rontoRunProgram",
		[PLACED, ""], "Place[name=x] named\n"],
	["and so on the compile path", "java", "rontoCompileWasm", [PLACED],
		(answer) => printed(answer) === "Place[name=x] named\n"],
];

// What a module the compile button answered prints: it writes through fd_write alone.
function printed(base64) {
	if (base64.startsWith("ERROR:")) return base64;
	let text = "";
	let memory = null;
	const wasi = new Proxy({
		fd_write(fd, iovs, count, written) {
			const view = new DataView(memory.buffer);
			let total = 0;
			for (let i = 0; i < count; i++) {
				const at = view.getUint32(iovs + 8 * i, true);
				const length = view.getUint32(iovs + 8 * i + 4, true);
				text += Buffer.from(memory.buffer, at, length).toString("utf8");
				total += length;
			}
			view.setUint32(written, total, true);
			return 0;
		},
	}, { get: (target, name) => target[name] || (() => 0) });
	try {
		const instance = new WebAssembly.Instance(new WebAssembly.Module(Buffer.from(base64, "base64")),
			{ wasi_snapshot_preview1: wasi });
		memory = instance.exports.memory;
		instance.exports._start();
	} catch (e) {
		text += "\n(the module did not run: " + e.message + ")";
	}
	return text;
}

if (process.argv[3] !== "--child") {
	// the zone the page's Date answers, with no summer time
	const child = spawnSync(process.execPath, ["--stack-size=4000", __filename, dist, "--child"],
		{ stdio: "inherit", timeout: LIMIT_MILLIS, env: { ...process.env, TZ: "Asia/Tokyo" } });
	if (child.error) {
		console.error("FAILED: the checks did not end in " + LIMIT_MILLIS + " ms (" + child.error.message + ")");
		process.exit(1);
	}
	process.exit(child.status === null ? 1 : child.status);
}

const script = path.join(dist, "rontoplayground.js");
const wasm = path.join(dist, "rontoplayground.js.wasm");
globalThis.fetch = async () => new Response(fs.readFileSync(wasm), { headers: { "content-type": "application/wasm" } });
vm.runInThisContext(fs.readFileSync(script, "utf8"), { filename: script });
const config = new GraalVM.Config();
config.wasm_path = wasm;
GraalVM.run([], config).then(() => {
	let failed = 0;
	for (const [what, language, fn, args, expected] of CHECKS) {
		globalThis.rontoSetLanguage(language);
		const answer = String(typeof fn === "function" ? fn(...args) : globalThis[fn](...args));
		const ok = typeof expected === "function" ? expected(answer) : answer === expected;
		console.log((ok ? "ok      " : "FAILED  ") + what);
		if (!ok) {
			failed++;
			console.log("  answered: " + JSON.stringify(answer.slice(0, 600)));
			if (typeof expected === "string") console.log("  expected: " + JSON.stringify(expected));
		}
	}
	process.exit(failed === 0 ? 0 : 1);
}).catch((e) => {
	console.error("FAILED: the runtime did not start: " + e);
	process.exit(1);
});
