package com.keshav.stockexchange.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Client for the C++ matching engine's JSON-lines protocol
 * (cpp/include/protocol.hpp). Spawns the engine binary as a child process
 * via ProcessBuilder and exchanges one JSON object per line on its
 * stdin/stdout. All prices cross the wire as integer cents.
 *
 * One client owns one engine process and one order book. Calls are
 * synchronised (request/response, no pipelining) and each reply must
 * arrive within the timeout; a timeout is a protocol failure, because
 * the engine may already have acted on the command.
 */
public class CppEngineClient implements AutoCloseable {

    /** One executed trade reported by the engine. Ids are engine ids. */
    public record TradeLine(String symbol, long priceCents, long quantity,
                            long buyEngineId, long sellEngineId) {
    }

    /** Result of a new-order command. */
    public record Ack(long clientId, long engineId, long filled, long remaining,
                      boolean resting, List<TradeLine> trades) {
    }

    /** The engine could not be started or died before a command was sent. */
    public static class EngineUnavailableException extends RuntimeException {
        public EngineUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * A command was sent but its reply was missing, malformed or late.
     * The engine may already have acted on it, so callers must not retry
     * the same order elsewhere (that could double-match).
     */
    public static class EngineProtocolException extends RuntimeException {
        public EngineProtocolException(String message) {
            super(message);
        }

        public EngineProtocolException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Process process;
    private final BufferedWriter stdin;
    private final BufferedReader stdout;
    private final ObjectMapper json = new ObjectMapper();
    private final long timeoutMs;
    private final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "cpp-engine-reader");
        thread.setDaemon(true);
        return thread;
    });

    public CppEngineClient(List<String> command, long timeoutMs) {
        this.timeoutMs = timeoutMs;
        try {
            this.process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
        } catch (IOException e) {
            throw new EngineUnavailableException(
                    "Could not start C++ matching engine: " + String.join(" ", command), e);
        }
        this.stdin = new BufferedWriter(
                new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        this.stdout = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    }

    public synchronized boolean ping() {
        return "pong".equals(send(request("ping")).path("type").asText());
    }

    /**
     * Submit an order. {@code clientId} is echoed back in the ack so the
     * caller can correlate it with its own records; the returned engine
     * id is what trades and cancels refer to.
     */
    public synchronized Ack submit(long clientId, String owner, String symbol, String side,
                                   String type, Long priceCents, long quantity) {
        ObjectNode req = request("new");
        req.put("client_id", clientId);
        req.put("owner", owner == null ? "" : owner);
        req.put("symbol", symbol);
        req.put("side", side);
        req.put("type", type);
        if (priceCents != null) {
            req.put("price_cents", priceCents);
        }
        req.put("quantity", quantity);
        return parseAck(send(req));
    }

    /** Cancel a resting order by engine id. True if one was removed. */
    public synchronized boolean cancel(long engineId) {
        ObjectNode req = request("cancel");
        req.put("engine_id", engineId);
        JsonNode reply = send(req);
        if (!reply.path("ok").asBoolean(false)) {
            throw new EngineProtocolException("Engine cancel failed: " + reply);
        }
        return reply.path("removed").asBoolean(false);
    }

    /** Aggregated book for a symbol as raw JSON (bids/asks, best first). */
    public synchronized JsonNode book(String symbol) {
        ObjectNode req = request("book");
        req.put("symbol", symbol);
        return send(req);
    }

    private ObjectNode request(String cmd) {
        ObjectNode req = json.createObjectNode();
        req.put("cmd", cmd);
        return req;
    }

    private JsonNode send(ObjectNode req) {
        if (!process.isAlive()) {
            throw new EngineUnavailableException("C++ matching engine process is not running",
                    null);
        }
        try {
            stdin.write(json.writeValueAsString(req));
            stdin.newLine();
            stdin.flush();
        } catch (IOException e) {
            throw new EngineUnavailableException("Could not write to C++ matching engine", e);
        }
        Future<String> pending = reader.submit(stdout::readLine);
        String line;
        try {
            line = pending.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new EngineProtocolException(
                    "C++ matching engine did not reply within " + timeoutMs + " ms to: " + req, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EngineProtocolException("Interrupted waiting for C++ engine reply", e);
        } catch (ExecutionException e) {
            throw new EngineProtocolException("Lost C++ matching engine reply to: " + req,
                    e.getCause());
        }
        if (line == null) {
            throw new EngineProtocolException(
                    "C++ matching engine closed stdout after: " + req);
        }
        try {
            return json.readTree(line);
        } catch (IOException e) {
            throw new EngineProtocolException("Malformed C++ engine reply: " + line, e);
        }
    }

    static Ack parseAck(JsonNode reply) {
        if (!reply.path("ok").asBoolean(false)) {
            throw new EngineProtocolException("Engine rejected order: " + reply);
        }
        List<TradeLine> trades = new ArrayList<>();
        for (JsonNode t : reply.path("trades")) {
            trades.add(new TradeLine(t.path("symbol").asText(), t.path("price_cents").asLong(),
                    t.path("quantity").asLong(), t.path("buy_engine_id").asLong(),
                    t.path("sell_engine_id").asLong()));
        }
        return new Ack(reply.path("client_id").asLong(), reply.path("engine_id").asLong(),
                reply.path("filled").asLong(), reply.path("remaining").asLong(),
                reply.path("resting").asBoolean(false), trades);
    }

    @Override
    public void close() {
        reader.shutdownNow();
        try {
            if (process.isAlive()) {
                stdin.write("{\"cmd\":\"quit\"}");
                stdin.newLine();
                stdin.flush();
            }
        } catch (IOException ignored) {
            // Process is going away either way.
        }
        process.destroy();
    }
}
