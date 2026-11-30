package am.ik.rontolisp.eval;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispStream;

/**
 * Reads the reply string {@code BrowserHttp} answers (the synchronous XHR and the
 * main-thread fetch broker answer the same format) and completes a future with it. Lives
 * outside {@code Target_HttpSupport} because a substitution class may only contain
 * annotated members.
 */
final class BrowserHttpResponses {

	private BrowserHttpResponses() {
	}

	/**
	 * Completes the future from a reply: the status, its fields as {@code name: value}
	 * lines, an empty line (each line ending in CR LF) and the body's octets, one
	 * character each below 256 -- or {@code ERR}, {@code U+0001} and the words of a
	 * failure. The body is the one settled chunk of the reply's octet stream, the shape
	 * {@code HttpSupport.BodyPump} fills on the other backends.
	 */
	static void complete(CompletableFuture<HttpSupport.Start> future, String raw) {
		int end = raw.indexOf("\r\n\r\n");
		if (raw.startsWith("ERR\u0001") || end < 0) {
			future.completeExceptionally(
					new IllegalStateException(raw.startsWith("ERR\u0001") ? raw.substring(4) : "request failed"));
			return;
		}
		String[] head = raw.substring(0, end).split("\r\n");
		List<HttpSupport.Header> headers = new ArrayList<>();
		for (int i = 1; i < head.length; i++) {
			int colon = head[i].indexOf(':');
			if (colon > 0) {
				headers.add(new HttpSupport.Header(head[i].substring(0, colon).trim(), head[i].substring(colon + 1).trim()));
			}
		}
		byte[] body = raw.substring(end + 4).getBytes(StandardCharsets.ISO_8859_1);
		future.complete(new HttpSupport.Start(Integer.parseInt(head[0].trim()), headers,
				LispStream.settled(LispIntVector.wrapOctets(body))));
	}

}
