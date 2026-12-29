package org.madatalk.examples;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * The library behind HTTP with nothing but the JDK: {@code POST /check?lang=pl} (or {@code mg}) with a UTF-8 text in
 * the body answers with the report of {@link CheckText}. One classifier per language serves every request (they are
 * thread-safe); each request runs on a virtual thread.
 *
 * <pre>
 * java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar org.madatalk.examples.HttpCheck 8090
 * curl --data-binary @letter.txt "http://127.0.0.1:8090/check?lang=pl"
 * </pre>
 */
public final class HttpCheck {

    /** Largest body accepted: a 2 MiB document keeps the process well under 500 MB. */
    static final int MAX_BODY = 2 * 1024 * 1024;

    private HttpCheck() {
    }

    /** Starts the server on {@code port} (0 = any free port) of the loopback address. */
    public static HttpServer start(int port) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/check", HttpCheck::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return server;
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "POST a UTF-8 text\n");
                return;
            }
            String query = exchange.getRequestURI().getQuery();
            String lang = query != null && query.startsWith("lang=") ? query.substring(5) : "pl";
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) {
                send(exchange, 413, "the text is larger than " + MAX_BODY + " bytes\n");
                return;
            }
            try {
                send(exchange, 200, CheckText.run(lang, new String(body, StandardCharsets.UTF_8)));
            } catch (IllegalArgumentException e) {
                send(exchange, 400, e.getMessage() + "\n");
            }
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8090;
        CheckText.polish();   // load before the first request
        var server = start(port);
        System.out.println("POST a text to http://127.0.0.1:" + server.getAddress().getPort() + "/check?lang=pl (or mg)");
    }
}
