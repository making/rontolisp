package am.ik.rontolisp.eval;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import org.graalvm.webimage.api.JSString;

/**
 * Web Image substitution for {@link HttpSupport}. The browser playground compiles the
 * interpreter to WebAssembly with GraalVM Web Image, where {@code java.net.http.HttpClient}
 * cannot be compiled (it pulls in the TLS/security provider stack and host sockets that the
 * browser sandbox does not provide). This substitution routes {@code rontolisp:fetch} to
 * the browser instead (subject to the browser same-origin policy / CORS). It is compiled
 * only under the {@code web} Maven profile (it lives in {@code src/web/java}); the JVM and
 * regular native-image builds use the real {@link HttpSupport}.
 *
 * <p>
 * Two paths preserve the future API:
 * <ul>
 * <li><strong>Async</strong> (worker + cross-origin isolation + a fetch broker the
 * worker's host declares): {@code BrowserHttp.start}
 * hands the request to the main-thread fetch broker and returns immediately, so multiple
 * requests genuinely overlap; the returned future is a pending {@link BrowserFuture}
 * whose {@code join()} (reached from {@code rontolisp:await}) blocks the worker via
 * {@code Atomics.wait} until the response arrives and then completes the root.</li>
 * <li><strong>Sync fallback</strong> (main thread, no cross-origin isolation, or no
 * declared broker):
 * {@code BrowserHttp.start} returns {@code "sync"} and the XHR is performed synchronously
 * at fetch time, yielding an already-settled future -- programs behave the same, requests
 * simply do not overlap.</li>
 * </ul>
 * Either way a failed request fails the future rather than throwing, preserving the
 * await-rejection timing of the other backends. A first-byte timeout is the broker's (an
 * {@code AbortController} aborted unless the head is in by then, as the {@code --host-fetch}
 * glue's); the sync fallback refuses it at the await.
 */
@TargetClass(HttpSupport.class)
final class Target_HttpSupport {

	@Substitute
	static CompletableFuture<HttpSupport.Start> requestAsync(String method, String url,
			List<HttpSupport.Header> requestHeaders, Object requestBody, HttpSupport.Timeouts timeouts) {
		// The browser makes the connection under its own limits: a connect timeout is
		// kept and has no effect, as on a --host-fetch reactor. The first byte's is the
		// broker's, which aborts the fetch unless the head is in by then.
		String firstByte = timeouts.firstByteMillis() > 0 ? Long.toString(timeouts.firstByteMillis()) : "";
		StringBuilder encoded = new StringBuilder();
		for (HttpSupport.Header header : requestHeaders) {
			encoded.append(header.name()).append('\n').append(header.value()).append('\n');
		}
		String headerLines = encoded.toString();
		// An octet body crosses as the string of its octets, one character each below
		// 256 ("2"), which the JavaScript side turns back into a Uint8Array.
		String bodyOrEmpty = switch (requestBody) {
			case String text -> text;
			case byte[] octets -> new String(octets, java.nio.charset.StandardCharsets.ISO_8859_1);
			case null, default -> "";
		};
		String hasBody = (requestBody instanceof String) ? "1" : (requestBody instanceof byte[]) ? "2" : "0";
		String id = BrowserHttp
			.start(JSString.of(method), JSString.of(url), JSString.of(headerLines), JSString.of(bodyOrEmpty),
					JSString.of(hasBody), JSString.of(firstByte))
			.asString();
		if ("sync".equals(id)) {
			// a synchronous request answers when its body is in: it cannot time the head alone
			if (!firstByte.isEmpty()) {
				return CompletableFuture.failedFuture(new IllegalStateException(
						"fetch: :first-byte-timeout needs the playground's fetch broker (a cross-origin isolated page)"));
			}
			CompletableFuture<HttpSupport.Start> settled = new CompletableFuture<>();
			BrowserHttpResponses.complete(settled,
					BrowserHttp
						.request(JSString.of(method), JSString.of(url), JSString.of(headerLines), JSString.of(bodyOrEmpty),
								JSString.of(hasBody))
						.asString());
			return settled;
		}
		BrowserFuture<HttpSupport.Start> root = new BrowserFuture<>();
		root.settler(() -> {
			if (root.isDone()) {
				return;
			}
			BrowserHttpResponses.complete(root, BrowserHttp.awaitResponse(JSString.of(id)).asString());
		});
		return root;
	}

}
