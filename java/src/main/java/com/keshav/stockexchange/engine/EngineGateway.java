package com.keshav.stockexchange.engine;

import com.keshav.stockexchange.engine.CppEngineClient.Ack;
import com.keshav.stockexchange.engine.CppEngineClient.EngineUnavailableException;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.OrderEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional bridge to the C++ matching engine.
 *
 * Default is {@code matching.engine=java}: the Java app matches orders
 * itself and this gateway does nothing. With {@code matching.engine=cpp}
 * (env MATCHING_ENGINE=cpp) the app spawns the C++ binary in
 * {@code --serve} mode on first use, replays every resting database order
 * into it (oldest first, so time priority is preserved), and from then on
 * sends each new demo order to the engine and settles the trades it
 * reports back into the database. Cash/share reservations, settlement,
 * portfolio and persistence stay in Java either way; only the matching
 * decision moves.
 *
 * Failure behaviour is fail-closed: in cpp mode, if the engine cannot
 * be started, times out, or dies, the order is rejected cleanly (the
 * transaction rolls back, so no reservation or trade is left behind) and
 * later orders keep being rejected until the app is restarted. There is
 * deliberately no silent fallback to Java matching in cpp mode: the two
 * books could disagree, and retrying an order the engine may already
 * have matched could double-match. Engine state is in-memory only:
 * restarting the app replays the resting book from the database, which
 * is the source of truth.
 */
@Component
public class EngineGateway {

    private static final Logger log = LoggerFactory.getLogger(EngineGateway.class);

    private final boolean cppMode;
    private final List<String> command;
    private final long timeoutMs;

    private CppEngineClient client;
    private boolean broken;
    private boolean synced;
    private final Map<Long, Long> engineIdByDbId = new HashMap<>();
    private final Map<Long, Long> dbIdByEngineId = new HashMap<>();

    public EngineGateway(
            @Value("${matching.engine:java}") String mode,
            @Value("${matching.engine.cpp-command:../cpp/build/stock_exchange --serve}")
            String command,
            @Value("${matching.engine.timeout-ms:5000}") long timeoutMs) {
        this.cppMode = "cpp".equalsIgnoreCase(mode.trim());
        this.command = Arrays.stream(command.trim().split("\\s+")).toList();
        this.timeoutMs = timeoutMs;
    }

    public boolean enabled() {
        return cppMode && !broken;
    }

    /**
     * Start the engine (once) and replay the resting book into it.
     * Throws EngineUnavailableException if cpp mode is on but the engine
     * cannot be used; the caller must reject the order (fail closed).
     */
    public synchronized void ensureSynced(List<OrderEntity> restingOldestFirst) {
        if (synced) {
            return;
        }
        if (broken) {
            throw new EngineUnavailableException(
                    "C++ matching engine already failed; restart the app to retry", null);
        }
        try {
            client = new CppEngineClient(command, timeoutMs);
            if (!client.ping()) {
                throw new EngineUnavailableException("C++ engine did not answer PING", null);
            }
            for (OrderEntity resting : restingOldestFirst) {
                Ack ack = client.submit(resting.getId(), resting.getOwner(),
                        resting.getSymbol(), resting.getSide().name(), "LIMIT",
                        toCents(resting.getLimitPrice()), resting.remainingQuantity());
                engineIdByDbId.put(resting.getId(), ack.engineId());
                dbIdByEngineId.put(ack.engineId(), resting.getId());
                if (!ack.trades().isEmpty()) {
                    // A resting book should not cross (except against own
                    // orders, which self-trade prevention skips). If it
                    // does, the database and engine now disagree; say so
                    // loudly rather than settling trades nobody asked for.
                    log.warn("Replay of resting order {} produced {} trade(s); "
                            + "book was crossing in the database", resting.getId(),
                            ack.trades().size());
                }
            }
            synced = true;
            log.info("C++ matching engine connected ({}), replayed {} resting order(s)",
                    String.join(" ", command), restingOldestFirst.size());
        } catch (RuntimeException e) {
            log.warn("C++ matching engine unavailable; orders will be rejected: {}",
                    e.getMessage());
            broken = true;
            closeQuietly();
            throw e instanceof EngineUnavailableException unavailable ? unavailable
                    : new EngineUnavailableException(e.getMessage(), e);
        }
    }

    /** Send one new order to the engine and remember its engine id. */
    public synchronized Ack submit(OrderEntity order, long quantity) {
        try {
            return doSubmit(order, quantity);
        } catch (RuntimeException e) {
            // Fail closed from here on: engine and database may disagree.
            broken = true;
            throw e;
        }
    }

    private Ack doSubmit(OrderEntity order, long quantity) {
        Long priceCents = order.getType() == OrderType.LIMIT
                ? toCents(order.getLimitPrice()) : null;
        Ack ack = client.submit(order.getId(), order.getOwner(), order.getSymbol(),
                order.getSide().name(), order.getType().name(), priceCents, quantity);
        engineIdByDbId.put(order.getId(), ack.engineId());
        dbIdByEngineId.put(ack.engineId(), order.getId());
        return ack;
    }

    /** Best-effort cancel in the engine; the database cancel still stands. */
    public synchronized void cancelQuietly(Long dbOrderId) {
        if (!synced || client == null) {
            return;
        }
        Long engineId = engineIdByDbId.get(dbOrderId);
        if (engineId == null) {
            return;
        }
        try {
            client.cancel(engineId);
        } catch (RuntimeException e) {
            log.warn("Engine cancel for order {} failed (database cancel stands): {}",
                    dbOrderId, e.getMessage());
        }
    }

    public Long dbIdForEngineId(long engineId) {
        return dbIdByEngineId.get(engineId);
    }

    static long toCents(BigDecimal price) {
        return price.movePointRight(2).longValueExact();
    }

    static BigDecimal fromCents(long cents) {
        return BigDecimal.valueOf(cents, 2);
    }

    private void closeQuietly() {
        if (client != null) {
            client.close();
            client = null;
        }
    }
}
