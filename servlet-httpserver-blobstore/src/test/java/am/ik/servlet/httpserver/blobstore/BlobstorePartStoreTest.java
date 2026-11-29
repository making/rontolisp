package am.ik.servlet.httpserver.blobstore;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.wasi.blobstore.Containers;
import am.ik.rontolisp.wasi.blobstore.FileBlobstore;
import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.http.Part;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BlobstorePartStoreTest {

	/**
	 * The server finds the store with no call of the application's, and a part written is
	 * the object of its name in the container its configuration's location names -- here
	 * a directory of {@code BLOBSTORE_DIR} (the pom's), as {@code FileBlobstore} keeps
	 * one. A part past the threshold waits in {@code java.io.tmpdir}, not below the
	 * location, which names no directory; it is still the request's after it was written.
	 * No location and an absolute name are refused.
	 */
	@Test
	void aPartIsTheObjectOfItsNameInTheContainerItsLocationNames() throws Exception {
		String location = "uploads-" + Long.toString(System.nanoTime(), 36);
		FileBlobstore blobstore = new FileBlobstore();
		blobstore.deleteContainer(location);
		try (ServletHttpServer server = ServletHttpServer.builder()
			.address(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
			.servlet("upload", (request, response) -> {
				for (Part part : request.getParts()) {
					String name = request.getParameter(part.getName() + "-as");
					if (part.getSubmittedFileName() != null) {
						try {
							part.write(name == null ? part.getSubmittedFileName() : name);
							response.getWriter()
								.println(part.getName() + " written, then "
										+ new String(part.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
						}
						catch (IOException ex) {
							response.getWriter().println(part.getName() + " " + ex.getMessage());
						}
					}
				}
			}, servlet -> servlet.urlPatterns("/upload/*")
				.multipartConfig(new MultipartConfigElement(location, -1, -1, 16)))
			.servlet("unplaced", (request, response) -> {
				try {
					request.getPart("f").write("f.txt");
				}
				catch (IOException ex) {
					response.getWriter().print(ex.getMessage());
				}
			}, servlet -> servlet.urlPatterns("/unplaced").multipartConfig(new MultipartConfigElement("")))
			.start()) {
			String base = "http://127.0.0.1:" + server.port();
			assertThat(post(base + "/upload",
					part("small-as", null, "notes/a b.txt") + part("small", "s.txt", "small")
							+ part("large", "l.txt", "a part of more than sixteen octets")
							+ part("absolute-as", null, "/etc/x.txt") + part("absolute", "x.txt", "x")))
				.isEqualTo("small written, then small\n" + "large written, then a part of more than sixteen octets\n"
						+ "absolute '/etc/x.txt' names no " + "object of the container " + location
						+ ": a part is written to the name it is given, relative to its container\n");
			assertThat(post(base + "/unplaced", part("f", "f.txt", "f"))).isEqualTo(
					"the multipart configuration names no location, the container of the blob store f.txt would be written to");
		}
		try (Containers.Container container = blobstore.getContainer(location)) {
			List<String> objects = new ArrayList<>();
			try (Containers.StreamObjectNames names = container.listObjects()) {
				objects.addAll(names.readStreamObjectNames(10).names());
			}
			assertThat(objects).containsExactlyInAnyOrder("notes/a b.txt", "l.txt");
			assertThat(text(blobstore, container, "notes/a b.txt")).isEqualTo("small");
			assertThat(text(blobstore, container, "l.txt")).isEqualTo("a part of more than sixteen octets");
		}
		blobstore.deleteContainer(location);
	}

	private static String text(FileBlobstore blobstore, Containers.Container container, String name) {
		return new String(blobstore.incomingValueIncomingValueConsumeSync(container.getData(name, 0, Long.MAX_VALUE)),
				StandardCharsets.UTF_8);
	}

	private static String part(String name, String fileName, String text) {
		return "--XyZ\r\nContent-Disposition: form-data; name=\"" + name + "\""
				+ (fileName == null ? "" : "; filename=\"" + fileName + "\"") + "\r\n\r\n" + text + "\r\n";
	}

	private static String post(String uri, String parts) throws Exception {
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client
				.send(HttpRequest.newBuilder(URI.create(uri))
					.header("Content-Type", "multipart/form-data; boundary=XyZ")
					.POST(HttpRequest.BodyPublishers.ofString(parts + "--XyZ--\r\n"))
					.build(), HttpResponse.BodyHandlers.ofString())
				.body();
		}
	}

}
