import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;

// How a request body is framed on its way out, as the echoing origin saw it: a string, an
// array, a stream, and a publisher with and without a length.
public class Framing {

    static Flow.Publisher<ByteBuffer> once(String text) {
        return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
            boolean done;

            public void request(long n) {
                if (!done) {
                    done = true;
                    subscriber.onNext(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
                    subscriber.onComplete();
                }
            }

            public void cancel() {
                done = true;
            }
        });
    }

    static void send(HttpClient client, String origin, String name, HttpRequest.BodyPublisher body) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(origin + "/echo")).POST(body).build(),
                HttpResponse.BodyHandlers.ofString());
        System.out.println(name + ": " + response.body());
    }

    public static void main(String[] args) throws Exception {
        String origin = "http://127.0.0.1:52441";
        HttpClient client = HttpClient.newHttpClient();
        send(client, origin, "ofString", HttpRequest.BodyPublishers.ofString("abc"));
        send(client, origin, "ofByteArray", HttpRequest.BodyPublishers.ofByteArray(new byte[] { 97, 98, 99 }));
        send(client, origin, "ofInputStream",
                HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream("abc".getBytes())));
        send(client, origin, "fromPublisher", HttpRequest.BodyPublishers.fromPublisher(once("abc")));
        send(client, origin, "fromPublisher, 3", HttpRequest.BodyPublishers.fromPublisher(once("abc"), 3));
    }
}
