package am.ik.rontolisp.eval;

import org.graalvm.webimage.api.JS;
import org.graalvm.webimage.api.JSString;

/**
 * Browser-side HTTP for the playground, used by the Web Image substitution of
 * {@code HttpSupport} (see {@code src/web/java/.../eval/Target_HttpSupport.java}).
 *
 * <p>
 * A WebAssembly guest cannot {@code await} the Promise returned by the browser
 * {@code fetch()} API (Web Image has neither JS Promise Integration nor threads), so two
 * strategies are used:
 * <ul>
 * <li><strong>Async path</strong> ({@link #start} / {@link #awaitResponse}): when the
 * runtime is inside a Web Worker on a cross-origin-isolated page and the worker's host
 * has declared a fetch broker ({@code self.rontoFetchBroker = true}), {@code start} posts
 * the request (with a growable {@code SharedArrayBuffer}) to the main thread -- which
 * runs the real {@code fetch()} concurrently (see {@code brokerFetch} in
 * {@code playground.html} / {@code ronto-worker.js}, and lispresen's player) -- and
 * returns a request id immediately, so multiple requests overlap. {@code awaitResponse}
 * then blocks the worker with {@code Atomics.wait} until the response bytes land in the
 * buffer. The declaration is required because nothing else answers the message: a host
 * that runs the runtime in a worker without a broker would leave {@code awaitResponse}
 * waiting forever.</li>
 * <li><strong>Sync fallback</strong> ({@link #request}): on the main thread, without
 * cross-origin isolation or without a declared broker, a <strong>synchronous</strong>
 * {@code XMLHttpRequest} at fetch time (no overlap).</li>
 * </ul>
 * Either way the reply reaches the image as one string: the status, each field as a
 * {@code name: value} line, an empty line (every line ending in {@code CR LF}), then the
 * body's octets as they came, one character each below 256; a failed request (in a
 * browser that includes same-origin-policy / CORS rejections) is {@code ERR},
 * {@code U+0001} and its words.
 */
public final class BrowserHttp {

	private BrowserHttp() {
	}

	/**
	 * Start an asynchronous HTTP request via the main-thread fetch broker.
	 * @param method the HTTP method
	 * @param url the request URL
	 * @param reqHeaders request headers as alternating {@code name\nvalue\n...} lines
	 * @param body the request body (used only when {@code hasBody} is {@code "1"} or
	 * {@code "2"})
	 * @param hasBody {@code "1"} for a text body, {@code "2"} for an octet body (one
	 * character each below 256), {@code "0"} for none
	 * @param firstByte the milliseconds the reply's head is due within, counted from now,
	 * or {@code ""} for no limit; the broker aborts the fetch and answers
	 * {@code request timed out} once they pass
	 * @return the request id to pass to {@link #awaitResponse}, or {@code "sync"} when
	 * the async path is unavailable (not in a worker, no cross-origin isolation, or no
	 * {@code rontoFetchBroker} declared by the worker's host) and the caller must fall
	 * back to {@link #request}
	 */
	@JS(args = { "method", "url", "reqHeaders", "body", "hasBody", "firstByte" },
			value = """
					try {
					  if (typeof importScripts !== 'function' || globalThis.rontoFetchBroker !== true
					      || typeof SharedArrayBuffer !== 'function'
					      || typeof SharedArrayBuffer.prototype.grow !== 'function') {
					    return 'sync';
					  }
					  var sab = new SharedArrayBuffer(65536, { maxByteLength: 268435456 });
					  globalThis.__rontoFetchSeq = (globalThis.__rontoFetchSeq || 0) + 1;
					  var id = '' + globalThis.__rontoFetchSeq;
					  (globalThis.__rontoFetches = globalThis.__rontoFetches || {})[id] = sab;
					  postMessage({ type: 'ronto-fetch', sab: sab, method: method, url: url, reqHeaders: reqHeaders,
					                body: hasBody === '1' ? body
					                  : hasBody === '2' ? Uint8Array.from(body, function (c) { return c.charCodeAt(0); })
					                  : null,
					                firstByteTimeout: firstByte === '' ? undefined : Number(firstByte) });
					  return id;
					} catch (e) {
					  return 'sync';
					}
					""")
	public static native JSString start(JSString method, JSString url, JSString reqHeaders, JSString body,
			JSString hasBody, JSString firstByte);

	/**
	 * Block until the response for the given request id arrives, and return it. The
	 * buffer the main-thread broker writes is {@code [i32 state, i32 length]} and the
	 * payload at byte offset 8; {@code state} turns non-zero (with {@code Atomics.notify})
	 * once the payload is complete. State 2 is a reply: its head as UTF-8 text through the
	 * empty line, then the body's octets. State 1 is UTF-8 text: a failure, or the reply of
	 * a broker that reads the body as text ({@code status U+0001 fields U+0001 text}, the
	 * broker of a deck rendered before octets crossed), whose text's UTF-8 octets are then
	 * the body. The bytes are copied out of the shared buffer before decoding
	 * ({@code TextDecoder} rejects {@code SharedArrayBuffer}-backed views).
	 * @param id the request id returned by {@link #start}
	 * @return the reply (same format as {@link #request})
	 */
	@JS(args = { "id" }, value = """
			var sab = globalThis.__rontoFetches[id];
			delete globalThis.__rontoFetches[id];
			var i32 = new Int32Array(sab, 0, 2);
			Atomics.wait(i32, 0, 0);
			var state = Atomics.load(i32, 0);
			var len = i32[1];
			var bytes = new Uint8Array(len);
			bytes.set(new Uint8Array(sab, 8, len));
			var chars = function (octets) {
			  var out = '';
			  for (var i = 0; i < octets.length; i += 32768) {
			    out += String.fromCharCode.apply(null, octets.subarray(i, i + 32768));
			  }
			  return out;
			};
			if (state === 2) {
			  for (var at = 0; at + 3 < len; at++) {
			    if (bytes[at] === 13 && bytes[at + 1] === 10 && bytes[at + 2] === 13 && bytes[at + 3] === 10) {
			      return new TextDecoder().decode(bytes.subarray(0, at + 4)) + chars(bytes.subarray(at + 4));
			    }
			  }
			}
			var text = new TextDecoder().decode(bytes);
			var first = text.indexOf('\\u0001');
			var second = text.indexOf('\\u0001', first + 1);
			if (text.slice(0, first) === 'ERR' || second < 0) {
			  return text;
			}
			return text.slice(0, first) + '\\r\\n' + text.slice(first + 1, second) + '\\r\\n'
			  + chars(new TextEncoder().encode(text.slice(second + 1)));
			""")
	public static native JSString awaitResponse(JSString id);

	/**
	 * Perform a synchronous HTTP request from the browser.
	 * @param method the HTTP method
	 * @param url the request URL
	 * @param reqHeaders request headers as alternating {@code name\nvalue\n...} lines
	 * @param body the request body (used only when {@code hasBody} is {@code "1"} or
	 * {@code "2"})
	 * @param hasBody {@code "1"} for a text body, {@code "2"} for an octet body (one
	 * character each below 256), {@code "0"} for none
	 * @return the status, the fields and the body's octets, or {@code ERR} and the
	 * words of a failure (see the class comment)
	 */
	@JS(args = { "method", "url", "reqHeaders", "body", "hasBody" },
			value = """
					try {
					  var xhr = new XMLHttpRequest();
					  xhr.open(method, url, false);
					  // The reply's octets: a worker reads a synchronous request's as they
					  // came; a page's own thread may not, and reads them as characters of no
					  // charset, which a byte order mark at the start of the body still decodes.
					  var whole = true;
					  try {
					    xhr.responseType = 'arraybuffer';
					  } catch (e) {
					    whole = false;
					    xhr.overrideMimeType('text/plain; charset=x-user-defined');
					  }
					  var hs = reqHeaders.split('\\n');
					  for (var i = 0; i + 1 < hs.length; i += 2) {
					    if (hs[i].length > 0) { try { xhr.setRequestHeader(hs[i], hs[i + 1]); } catch (e) {} }
					  }
					  xhr.send(hasBody === '1' ? body
					    : hasBody === '2' ? Uint8Array.from(body, function (c) { return c.charCodeAt(0); })
					    : null);
					  // The browser decodes a content coding it knows: the octets are the decoded
					  // ones, so the head drops the field naming the coding and the length.
					  var coding = xhr.getResponseHeader('content-encoding');
					  var decoded = coding !== null && coding.split(',').every(function (c) {
					    return /^\\s*(x-gzip|gzip|deflate|br)\\s*$/i.test(c);
					  });
					  var fields = xhr.getAllResponseHeaders().split('\\r\\n').filter(function (line) {
					    var name = line.split(':')[0].trim().toLowerCase();
					    return line.length > 0 && (!decoded || (name !== 'content-encoding' && name !== 'content-length'));
					  }).map(function (line) { return line + '\\r\\n'; }).join('');
					  var octets;
					  if (whole) {
					    octets = new Uint8Array(xhr.response || new ArrayBuffer(0));
					  } else {
					    var text = xhr.responseText;
					    octets = new Uint8Array(text.length);
					    for (var j = 0; j < text.length; j++) { octets[j] = text.charCodeAt(j) & 0xff; }
					  }
					  var chars = '';
					  for (var k = 0; k < octets.length; k += 32768) {
					    chars += String.fromCharCode.apply(null, octets.subarray(k, k + 32768));
					  }
					  return '' + xhr.status + '\\r\\n' + fields + '\\r\\n' + chars;
					} catch (e) {
					  return 'ERR\\u0001' + ((e && e.message) ? e.message : 'request failed');
					}
					""")
	public static native JSString request(JSString method, JSString url, JSString reqHeaders, JSString body,
			JSString hasBody);

}
