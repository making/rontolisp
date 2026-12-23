package am.ik.rontolisp.web;

import java.util.Base64;

import org.graalvm.webimage.api.JS;
import org.graalvm.webimage.api.JSString;

import am.ik.rontolisp.compiler.FetchResponseShape;

/**
 * Runs a compiled Preview 1 module in the engine the page itself runs on: how the
 * playground runs a Java program that starts threads, whose threads take turns on the
 * module's one stack ({@code .kb/java-frontend.md}, "In the browser"). The host half is
 * here, in the image's own JavaScript, so every host of the image has it -- the
 * playground's worker, the documentation site's, a deck's, node.
 *
 * <p>
 * The imports are {@code wasi_snapshot_preview1}'s, over what a page has: standard output
 * and error are collected in the order they were written, standard input is the text
 * handed over, there is no file, link or preopened directory (what {@code wasmtime run}
 * answers with no {@code --dir}), and a sleep ({@code poll_oneoff} of a clock) blocks the
 * calling thread -- by {@code Atomics.wait} where the page may, by watching the clock
 * otherwise. Beside them come two kinds of the {@code --native} runner's, which a module
 * compiled for the page asks for ({@code CompileFrontend.Options.runnerFetchAndZone}): a
 * fetch ({@code rlhttp}), sent by a synchronous {@code XMLHttpRequest} when the module
 * makes it -- so requests do not overlap, the browser's own user-agent goes in place of
 * the default one, a time limit is refused in the words of the page's interpreter, and
 * the reply's octets are read as they came where the image runs in a worker -- and the
 * local time zone ({@code rltime}), the browser's, in the encoding {@code BrowserTimeZone}
 * answers the interpreter with. A module importing anything else is refused by the
 * import's name.
 *
 * <p>
 * {@code proc_exit} ends a run by throwing, and the module catches what an import throws
 * -- the landing of its entry does, and an {@code unwind-protect} on the way runs its
 * cleanup -- so from then on every import throws again, and the trap the landing ends
 * in is the exit: nothing the cleanups do reaches the page, as nothing of them runs
 * where the host ends the instance at the call.
 */
final class BrowserModule {

	/** What ended a run: the status of an exit, or the text of a trap. */
	record Run(String output, int status, String trap) {
	}

	private BrowserModule() {
	}

	/**
	 * Instantiates the module and runs its {@code _start}.
	 * @param module the module's bytes
	 * @param stdin the whole standard input
	 * @return what it wrote and how it ended
	 * @throws IllegalStateException when the page cannot run the module: the text says
	 * why
	 */
	static Run run(byte[] module, String stdin) {
		String answer = run(JSString.of(Base64.getEncoder().encodeToString(module)), JSString.of(stdin),
				JSString.of(FetchResponseShape.defaultUserAgent()))
			.asString();
		int end = answer.indexOf('\n');
		String head = answer.substring(0, end);
		String output = answer.substring(end + 1);
		if (head.startsWith("refused ")) {
			throw new IllegalStateException(head.substring("refused ".length()));
		}
		if (head.startsWith("trap ")) {
			return new Run(output, 1, head.substring("trap ".length()));
		}
		return new Run(output, Integer.parseInt(head.substring("exit ".length())), "");
	}

	// Answers "exit N", "trap TEXT" or "refused TEXT", a newline, then the output. agent:
	// the user-agent the module sends where the program set none.
	@JS(args = { "module", "stdin", "agent" },
			value = """
					var chunks = [];
					var size = 0;
					function output() {
					  var all = new Uint8Array(size);
					  var at = 0;
					  for (var i = 0; i < chunks.length; i++) { all.set(chunks[i], at); at += chunks[i].length; }
					  return new TextDecoder().decode(all);
					}
					try {
					  var text = atob(module);
					  var bytes = new Uint8Array(text.length);
					  for (var i = 0; i < text.length; i++) { bytes[i] = text.charCodeAt(i); }
					  var input = new TextEncoder().encode(stdin);
					  var read = 0;
					  var memory = null;
					  var instance = null;
					  var view = function () { return new DataView(memory.buffer); };
					  var exit = { status: 0, done: false };
					  var sleep = function (millis) {
					    if (millis <= 0) { return; }
					    try {
					      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, millis);
					    } catch (e) {
					      var until = performance.now() + millis;
					      while (performance.now() < until) { }
					    }
					  };
					  var sizes = function (count, bytes) {
					    view().setUint32(count, 0, true);
					    view().setUint32(bytes, 0, true);
					    return 0;
					  };
					  var wasi = {
					    fd_write: function (fd, iovs, count, written) {
					      var total = 0;
					      for (var i = 0; i < count; i++) {
					        var at = view().getUint32(iovs + 8 * i, true);
					        var length = view().getUint32(iovs + 8 * i + 4, true);
					        if (fd === 1 || fd === 2) {
					          chunks.push(new Uint8Array(memory.buffer, at, length).slice());
					          size += length;
					        }
					        total += length;
					      }
					      view().setUint32(written, total, true);
					      return fd === 1 || fd === 2 ? 0 : 8;
					    },
					    fd_read: function (fd, iovs, count, got) {
					      if (fd !== 0) { return 8; }
					      var total = 0;
					      for (var i = 0; i < count; i++) {
					        var at = view().getUint32(iovs + 8 * i, true);
					        var length = Math.min(view().getUint32(iovs + 8 * i + 4, true), input.length - read);
					        new Uint8Array(memory.buffer, at, length).set(input.subarray(read, read + length));
					        read += length;
					        total += length;
					      }
					      view().setUint32(got, total, true);
					      return 0;
					    },
					    clock_time_get: function (id, precision, result) {
					      var nanos = id === 0 ? BigInt(Date.now()) * 1000000n
					        : BigInt(Math.round(performance.now() * 1000)) * 1000n;
					      view().setBigUint64(result, nanos, true);
					      return 0;
					    },
					    poll_oneoff: function (subscriptions, events, count, got) {
					      // One clock subscription is all a compiled module asks: its sleep.
					      var nanos = view().getBigUint64(subscriptions + 24, true);
					      var absolute = (view().getUint16(subscriptions + 40, true) & 1) !== 0;
					      var millis = Number(nanos) / 1000000;
					      sleep(absolute ? millis - performance.now() : millis);
					      view().setBigUint64(events, view().getBigUint64(subscriptions, true), true);
					      view().setUint16(events + 8, 0, true);
					      view().setUint8(events + 10, 0);
					      view().setUint32(got, 1, true);
					      return 0;
					    },
					    random_get: function (at, length) {
					      crypto.getRandomValues(new Uint8Array(memory.buffer, at, length));
					      return 0;
					    },
					    environ_sizes_get: sizes,
					    environ_get: function () { return 0; },
					    args_sizes_get: sizes,
					    args_get: function () { return 0; },
					    path_open: function () { return 44; },
					    path_readlink: function () { return 44; },
					    // no directory is preopened, as under wasmtime run with no --dir
					    fd_prestat_get: function () { return 8; },
					    fd_prestat_dir_name: function () { return 8; },
					    fd_close: function () { return 0; },
					    fd_readdir: function () { return 52; },
					    proc_exit: function (status) { exit.status = status; exit.done = true; throw exit; }
					  };
					  // One octet a character, each below 256.
					  var octets = function (chars) {
					    var out = new Uint8Array(chars.length);
					    for (var i = 0; i < chars.length; i++) { out[i] = chars.charCodeAt(i) & 0xff; }
					    return out;
					  };
					  // The request the module made (FetchResponseShape's request record) and the
					  // octets of its body, sent at once; the reply is the handle the module holds,
					  // its head the JSON the runner answers, the fields lowercased and in order of
					  // name. The browser makes the connection under its own limits, so a connect
					  // timeout has no effect; a synchronous request answers when its body is in, so
					  // it cannot time the head alone.
					  var send = function (request, body) {
					    if (request['first-byte-timeout'] !== undefined) {
					      throw new Error('fetch: :first-byte-timeout is not supported by a compiled module in the browser playground, whose requests are synchronous');
					    }
					    var xhr = new XMLHttpRequest();
					    xhr.open(request.method, request.url, false);
					    // The reply's octets: a worker reads a synchronous request's as they
					    // came; a page's own thread may not, and reads them as characters of no
					    // charset, which a byte order mark at the start of the body still
					    // decodes.
					    var whole = true;
					    try {
					      xhr.responseType = 'arraybuffer';
					    } catch (e) {
					      whole = false;
					      xhr.overrideMimeType('text/plain; charset=x-user-defined');
					    }
					    var fields = request.headers || [];
					    for (var i = 0; i < fields.length; i++) {
					      // the browser owns the field: the module's default stays out
					      if (String(fields[i][0]).toLowerCase() === 'user-agent' && fields[i][1] === agent) { continue; }
					      try { xhr.setRequestHeader(fields[i][0], fields[i][1]); } catch (e) { }
					    }
					    xhr.send(request.body ? body : null);
					    // The browser decodes a content coding it knows: the octets are the decoded
					    // ones, so the head drops the field naming the coding and the length.
					    var coding = xhr.getResponseHeader('content-encoding');
					    var decoded = coding !== null && coding.split(',').every(function (c) {
					      return /^\\s*(x-gzip|gzip|deflate|br)\\s*$/i.test(c);
					    });
					    var pairs = [];
					    xhr.getAllResponseHeaders().split('\\r\\n').forEach(function (line) {
					      var colon = line.indexOf(':');
					      var name = line.substring(0, colon).trim().toLowerCase();
					      if (colon > 0 && !(decoded && (name === 'content-encoding' || name === 'content-length'))) {
					        pairs.push([name, line.substring(colon + 1).trim()]);
					      }
					    });
					    pairs.sort(function (a, b) { return a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0; });
					    var reply = whole ? new Uint8Array(xhr.response || new ArrayBuffer(0)) : octets(xhr.responseText);
					    return { head: JSON.stringify({ status: xhr.status, headers: pairs }), body: reply, at: 0 };
					  };
					  var rlhttp = {
					    start: function (at, length, body, size) {
					      try {
					        return send(JSON.parse(new TextDecoder().decode(new Uint8Array(memory.buffer, at, length))),
					          new Uint8Array(memory.buffer, body, size));
					      } catch (e) {
					        var failure = String(e && e.message ? e.message : e).split('\\n')[0];
					        return { head: JSON.stringify({ error: failure }), body: new Uint8Array(0), at: 0 };
					      }
					    },
					    // a :string result: written where the module's allocator says
					    head: function (reply) {
					      var head = new TextEncoder().encode(reply.head);
					      var at = instance.exports.__ronto_alloc(head.length);
					      new Uint8Array(memory.buffer, at, head.length).set(head);
					      return [at, head.length];
					    },
					    readResponseBody: function (reply, at, cap) {
					      var n = Math.min(cap, reply.body.length - reply.at);
					      new Uint8Array(memory.buffer, at, n).set(reply.body.subarray(reply.at, reply.at + n));
					      reply.at += n;
					      return n;
					    }
					  };
					  var rltime = {
					    local_offset: function (seconds) {
					      var d = new Date(Number(seconds) * 1000);
					      var east = -d.getTimezoneOffset();
					      var year = d.getFullYear();
					      var standard = Math.min(-new Date(year, 0, 1).getTimezoneOffset(),
					                              -new Date(year, 6, 1).getTimezoneOffset());
					      return BigInt(east * 120 + (east > standard ? 1 : 0));
					    }
					  };
					  var hosts = { wasi_snapshot_preview1: wasi, rlhttp: rlhttp, rltime: rltime };
					  // once the program exited, an import ends the run again
					  var ended = function (f) {
					    return function () {
					      if (exit.done) { throw exit; }
					      return f.apply(null, arguments);
					    };
					  };
					  var compiled = new WebAssembly.Module(bytes);
					  var needed = WebAssembly.Module.imports(compiled);
					  var imports = {};
					  for (var i = 0; i < needed.length; i++) {
					    var host = hosts[needed[i].module];
					    if (host === undefined || !Object.prototype.hasOwnProperty.call(host, needed[i].name)) {
					      return 'refused the program needs ' + needed[i].module + ' ' + needed[i].name
					        + ', which a page does not have\\n';
					    }
					    imports[needed[i].module] = imports[needed[i].module] || {};
					    imports[needed[i].module][needed[i].name] = ended(host[needed[i].name]);
					  }
					  instance = new WebAssembly.Instance(compiled, imports);
					  memory = instance.exports.memory;
					  try {
					    instance.exports._start();
					  } catch (e) {
					    if (e !== exit && !exit.done) { return 'trap ' + String(e && e.message ? e.message : e).split('\\n')[0] + '\\n' + output(); }
					  }
					  return 'exit ' + exit.status + '\\n' + output();
					} catch (e) {
					  return 'refused ' + String(e && e.message ? e.message : e).split('\\n')[0] + '\\n';
					}
					""")
	private static native JSString run(JSString module, JSString stdin, JSString agent);

}
