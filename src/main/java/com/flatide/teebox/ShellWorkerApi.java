package com.flatide.teebox;

import com.google.gson.JsonParseException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** Outbound workers use the coordinator's existing HTTP listener. No client/admin token fallback. */
final class ShellWorkerApi implements HttpHandler {
    private static final int MAX_UPDATE_BYTES = 256 * 1024;
    private final ShellDispatch dispatch;
    private final Map<String, String> tokens;
    private final Map<String, Semaphore> polls = new ConcurrentHashMap<>();

    ShellWorkerApi(ShellDispatch dispatch, Map<String, String> tokens) {
        this.dispatch = dispatch;
        this.tokens = Map.copyOf(tokens);
    }

    @Override public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String[] parts = exchange.getRequestURI().getRawPath().split("/", -1);
            if (parts.length != 5 || !parts[1].equals("api") || !parts[2].equals("worker")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            String host = parts[3];
            String token = tokens.get(host);
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (token == null || token.isBlank() || auth == null || !MessageDigest.isEqual(
                    ("Bearer " + token).getBytes(StandardCharsets.UTF_8), auth.getBytes(StandardCharsets.UTF_8))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            try {
                switch (parts[4]) {
                    case "claim" -> {
                        // Each short long poll occupies one HTTP thread. Bound concurrent waits per host.
                        Semaphore waiting = polls.computeIfAbsent(host, key -> new Semaphore(4));
                        if (!waiting.tryAcquire()) {
                            exchange.sendResponseHeaders(429, -1);
                            return;
                        }
                        try {
                            ShellProtocol.Job job = dispatch.claim(host);
                            if (job == null) exchange.sendResponseHeaders(204, -1);
                            else send(exchange, job);
                        } finally {
                            waiting.release();
                        }
                    }
                    case "update" -> {
                        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_UPDATE_BYTES + 1);
                        if (bytes.length > MAX_UPDATE_BYTES) {
                            exchange.sendResponseHeaders(413, -1);
                            return;
                        }
                        var update = ShellProtocol.JSON.fromJson(new String(bytes, StandardCharsets.UTF_8),
                                ShellProtocol.Update.class);
                        var reply = dispatch.update(host, update);
                        if (reply == null) exchange.sendResponseHeaders(410, -1);
                        else send(exchange, reply);
                    }
                    default -> exchange.sendResponseHeaders(404, -1);
                }
            } catch (JsonParseException | IllegalArgumentException e) {
                exchange.sendResponseHeaders(400, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exchange.sendResponseHeaders(503, -1);
            }
        }
    }

    private static void send(HttpExchange exchange, Object reply) throws IOException {
        byte[] bytes = ShellProtocol.JSON.toJson(reply).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
