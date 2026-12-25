import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public class NoHost {
	public static void main(String[] args) throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		for (String url : new String[] { "http://no-such-host.invalid/", "http://127.0.0.1:1/", "https://127.0.0.1:1/" }) {
			try {
				System.out.println(url + " " + client.send(HttpRequest.newBuilder(URI.create(url)).build(),
						HttpResponse.BodyHandlers.ofString()).body());
			}
			catch (IOException e) {
				System.out.println(url + " " + e);
			}
		}
	}
}
