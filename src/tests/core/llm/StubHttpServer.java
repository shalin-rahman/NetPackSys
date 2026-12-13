package core.llm;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Local HTTP stub for provider-client tests: records every request, answers via a per-call function. */
final class StubHttpServer implements AutoCloseable {

    record Captured(String path, String body, com.sun.net.httpserver.Headers headers) {
    }

    record Reply(int status, String body, String retryAfter) {
        static Reply ok(String body) {
            return new Reply(200, body, null);
        }
    }

    final List<Captured> requests = new ArrayList<>();
    private final HttpServer server;

    /** @param replies maps the 0-based call index to the reply */
    StubHttpServer(Function<Integer, Reply> replies) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> handle(exchange, replies));
        server.start();
    }

    private synchronized void handle(HttpExchange exchange, Function<Integer, Reply> replies) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Captured(exchange.getRequestURI().getPath(), body, exchange.getRequestHeaders()));
        Reply reply = replies.apply(requests.size() - 1);
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (reply.retryAfter() != null) {
            exchange.getResponseHeaders().add("Retry-After", reply.retryAfter());
        }
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    String url(String path) {
        return "http://localhost:" + server.getAddress().getPort() + path;
    }

    Captured last() {
        return requests.get(requests.size() - 1);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
