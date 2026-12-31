import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import org.junit.jupiter.api.Test;

public class LoopTest {
  @Test void all() throws Exception { main(new String[0]); }

  static void p(Object s) { System.out.println(s); }
  static String norm(String s, int port) { return s.replace(":" + port, ":PORT"); }
  static void show(String what, HttpClient c, HttpRequest r, int port) {
    try {
      HttpResponse<String> a = c.send(r, HttpResponse.BodyHandlers.ofString());
      Map<String, List<String>> h = new TreeMap<>(a.headers().map());
      p(what + " " + a.statusCode() + " [" + norm(a.body(), port) + "] " + h.keySet() + " " + h.get("content-length") + " " + h.get("transfer-encoding") + " " + h.get("connection") + " " + a.version());
    } catch (Throwable e) { p(what + " " + norm(e.toString(), port) + " / " + e.getCause()); }
  }
  public static void main(String[] args) throws Exception {
    HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
    p("bound any " + s.getAddress().getAddress() + " " + s.getAddress().getAddress().isAnyLocalAddress() + " " + (s.getAddress().getPort() > 0) + " host " + s.getAddress().getHostString());
    int port = s.getAddress().getPort();
    s.createContext("/echo", x -> {
      StringBuilder b = new StringBuilder();
      b.append(x.getRequestMethod()).append(' ').append(x.getRequestURI()).append(' ').append(x.getProtocol());
      for (Map.Entry<String, List<String>> e : new TreeMap<>(x.getRequestHeaders()).entrySet()) b.append("\n  ").append(e.getKey()).append(": ").append(e.getValue());
      b.append("\n  local ").append(x.getLocalAddress().getAddress()).append(" ").append(x.getLocalAddress().getPort() == port);
      b.append("\n  remote ").append(x.getRemoteAddress().getAddress()).append(" ").append(x.getRemoteAddress().getPort() > 0);
      b.append("\n  body ").append(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      b.append("\n  thread ").append(Thread.currentThread().getName().replaceAll("[0-9]+", "N"));
      byte[] o = b.toString().getBytes(StandardCharsets.UTF_8);
      x.getResponseHeaders().add("X-One", "1"); x.getResponseHeaders().add("x-two", "a"); x.getResponseHeaders().add("X-Two", "b");
      x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); x.close();
    });
    s.createContext("/chunks", x -> { x.sendResponseHeaders(200, 0); x.getResponseBody().write("one ".getBytes()); x.getResponseBody().flush(); x.getResponseBody().write("two".getBytes()); x.close(); });
    s.createContext("/none", x -> { x.sendResponseHeaders(204, -1); x.close(); });
    s.createContext("/empty", x -> { x.sendResponseHeaders(200, -1); x.close(); });
    s.createContext("/throws", x -> { throw new IOException("handler"); });
    s.createContext("/cut", x -> { x.sendResponseHeaders(200, 0); x.getResponseBody().write("part".getBytes()); x.getResponseBody().flush(); throw new IOException("cut"); });
    s.createContext("/slow", x -> { try { Thread.sleep(1500); } catch (InterruptedException e) { } x.sendResponseHeaders(200, 2); x.getResponseBody().write("ok".getBytes()); x.close(); });
    s.createContext("/moved", x -> { x.getResponseHeaders().add("Location", "/echo?moved=1"); x.sendResponseHeaders(302, -1); x.close(); });
    s.start();
    String at = "http://localhost:" + port;
    HttpClient c = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    show("get", c, HttpRequest.newBuilder(URI.create(at + "/echo?q=a%20b&r=%E3%81%82")).header("X-Q", "1").header("x-q", "2").build(), port);
    show("post", c, HttpRequest.newBuilder(URI.create(at + "/echo")).header("Content-Type", "text/plain; charset=utf-8").POST(HttpRequest.BodyPublishers.ofString("h\u00e9llo")).build(), port);
    show("postempty", c, HttpRequest.newBuilder(URI.create(at + "/echo")).POST(HttpRequest.BodyPublishers.noBody()).build(), port);
    show("head", c, HttpRequest.newBuilder(URI.create(at + "/echo")).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), port);
    show("ip", c, HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/echo")).build(), port);
    show("chunks", c, HttpRequest.newBuilder(URI.create(at + "/chunks")).build(), port);
    show("none", c, HttpRequest.newBuilder(URI.create(at + "/none")).build(), port);
    show("empty", c, HttpRequest.newBuilder(URI.create(at + "/empty")).build(), port);
    show("404", c, HttpRequest.newBuilder(URI.create(at + "/nowhere")).build(), port);
    show("moved", c, HttpRequest.newBuilder(URI.create(at + "/moved")).build(), port);
    show("throws", c, HttpRequest.newBuilder(URI.create(at + "/throws")).build(), port);
    show("cut", c, HttpRequest.newBuilder(URI.create(at + "/cut")).build(), port);
    show("late", c, HttpRequest.newBuilder(URI.create(at + "/slow")).timeout(Duration.ofMillis(300)).build(), port);
    show("slow", c, HttpRequest.newBuilder(URI.create(at + "/slow")).build(), port);
    CompletableFuture<HttpResponse<String>> f = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/chunks")).build(), HttpResponse.BodyHandlers.ofString());
    CompletableFuture<HttpResponse<String>> g = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/empty")).build(), HttpResponse.BodyHandlers.ofString());
    p("async " + f.get().body() + " " + g.get().statusCode());
    try { HttpServer t = HttpServer.create(new InetSocketAddress(port), 0); p("second bound"); t.stop(0); } catch (Throwable e) { p("second " + e); }
    s.stop(0);
    show("stopped", c, HttpRequest.newBuilder(URI.create(at + "/echo")).build(), port);
    HttpServer u = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    p("bound localhost " + u.getAddress().getAddress() + " " + u.getAddress().getHostString());
    ExecutorService pool = Executors.newFixedThreadPool(2);
    u.setExecutor(pool);
    u.createContext("/", x -> { byte[] o = ("root " + x.getRequestURI().getPath()).getBytes(); x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); x.close(); });
    int q = u.getAddress().getPort();
    p("not started " + (q != port));
    u.start();
    show("pool", c, HttpRequest.newBuilder(URI.create("http://localhost:" + q + "/x")).build(), q);
    u.stop(0); pool.shutdown();
    more(c);
    p("done");
  }

  static void more(HttpClient c) throws Exception {
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    int port = s.getAddress().getPort();
    String at = "http://localhost:" + port;
    s.createContext("/len", x -> {
      x.getResponseHeaders().set("Content-length", "7");
      x.getResponseHeaders().set("Date", "never");
      if (x.getRequestMethod().equals("HEAD")) { x.sendResponseHeaders(200, -1); }
      else { x.sendResponseHeaders(200, 3); x.getResponseBody().write("abc".getBytes()); }
      x.close();
    });
    s.createContext("/fields", x -> {
      StringBuilder b = new StringBuilder(x.getRequestMethod());
      for (Map.Entry<String, List<String>> e : new TreeMap<>(x.getRequestHeaders()).entrySet())
        if (e.getKey().equals("Content-length") || e.getKey().equals("Host") || e.getKey().equals("Transfer-encoding")) b.append(" ").append(e.getKey()).append(": ").append(e.getValue());
      byte[] o = b.toString().getBytes();
      x.getRequestBody().readAllBytes();
      if (x.getRequestMethod().equals("HEAD")) x.sendResponseHeaders(200, -1); else { x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); }
      x.close();
    });
    s.createContext("/wait", x -> {
      p("waiting " + x.getRequestURI());
      try { Thread.sleep(400); } catch (InterruptedException e) { p("handler interrupted"); }
      byte[] o = "late".getBytes(); x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); x.close();
    });
    s.createContext("/status", x -> { int n = Integer.parseInt(x.getRequestURI().getQuery()); x.sendResponseHeaders(n, -1); x.close(); });
    // sent before the server has started
    CompletableFuture<HttpResponse<String>> early = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/fields")).build(), HttpResponse.BodyHandlers.ofString());
    Thread.sleep(200);
    p("early " + early.isDone());
    s.start();
    p("early " + norm(early.get().body(), port));
    for (String m : List.of("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")) {
      show(m + " none", c, HttpRequest.newBuilder(URI.create(at + "/fields")).method(m, HttpRequest.BodyPublishers.noBody()).build(), port);
      if (!m.equals("HEAD")) show(m + " body", c, HttpRequest.newBuilder(URI.create(at + "/fields")).method(m, HttpRequest.BodyPublishers.ofString("x")).build(), port);
    }
    show("len", c, HttpRequest.newBuilder(URI.create(at + "/len")).build(), port);
    show("len head", c, HttpRequest.newBuilder(URI.create(at + "/len")).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), port);
    for (int n : new int[] { 200, 201, 204, 205, 304, 404, 500, 503 }) show("status " + n, c, HttpRequest.newBuilder(URI.create(at + "/status?" + n)).build(), port);
    show("query", c, HttpRequest.newBuilder(URI.create(at + "?a=b#frag")).build(), port);
    // no executor: one request at a time
    long from = System.nanoTime();
    CompletableFuture<HttpResponse<String>> one = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/wait?1")).build(), HttpResponse.BodyHandlers.ofString());
    CompletableFuture<HttpResponse<String>> two = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/wait?1")).build(), HttpResponse.BodyHandlers.ofString());
    p("two " + one.get().body() + two.get().body() + " " + ((System.nanoTime() - from) / 1000000 >= 780));
    // stopped with a request in hand, given time and none
    CompletableFuture<HttpResponse<String>> held = c.sendAsync(HttpRequest.newBuilder(URI.create(at + "/wait?held")).build(), HttpResponse.BodyHandlers.ofString());
    Thread.sleep(100);
    s.stop(5);
    try { p("held " + held.get().body()); } catch (ExecutionException e) { p("held " + e.getCause()); }
    HttpServer t = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    int q = t.getAddress().getPort();
    t.setExecutor(Executors.newCachedThreadPool());
    t.createContext("/wait", x -> {
      try { Thread.sleep(600); } catch (InterruptedException e) { p("handler interrupted"); }
      try { byte[] o = "late".getBytes(); x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); x.close(); } catch (IOException e) { p("handler failed"); }
    });
    t.createContext("/inner", x -> {
      try {
        String in = c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + q + "/wait")).build(), HttpResponse.BodyHandlers.ofString()).body();
        byte[] o = ("inner " + in).getBytes(); x.sendResponseHeaders(200, o.length); x.getResponseBody().write(o); x.close();
      } catch (InterruptedException e) { p("inner interrupted"); }
    });
    t.start();
    show("inner", c, HttpRequest.newBuilder(URI.create("http://localhost:" + q + "/inner")).build(), q);
    from = System.nanoTime();
    ArrayList<CompletableFuture<HttpResponse<String>>> many = new ArrayList<>();
    for (int i = 0; i < 5; i++) many.add(c.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + q + "/wait")).build(), HttpResponse.BodyHandlers.ofString()));
    StringBuilder all = new StringBuilder();
    for (CompletableFuture<HttpResponse<String>> f : many) all.append(f.get().body());
    p("many " + all + " " + ((System.nanoTime() - from) / 1000000 < 2000));
    CompletableFuture<HttpResponse<String>> cut = c.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + q + "/wait")).build(), HttpResponse.BodyHandlers.ofString());
    Thread.sleep(100);
    t.stop(0);
    try { p("cut " + cut.get().body()); } catch (ExecutionException e) { p("cut " + e.getCause()); }
    show("elsewhere", c, HttpRequest.newBuilder(URI.create("http://localhost:1/")).build(), 1);
    ((ExecutorService) t.getExecutor()).shutdown();
  }
}
