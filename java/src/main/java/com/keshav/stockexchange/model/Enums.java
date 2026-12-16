package com.keshav.stockexchange.model;

/** Small enums shared by orders and the matching engine. */
public final class Enums {

    private Enums() {
    }

    public enum Side {
        BUY, SELL;

        public Side opposite() {
            return this == BUY ? SELL : BUY;
        }
    }

    public enum OrderType {
        LIMIT, MARKET
    }

    public enum OrderStatus {
        OPEN, PARTIALLY_FILLED, FILLED, CANCELLED;

        public boolean isResting() {
            return this == OPEN || this == PARTIALLY_FILLED;
        }
    }
}
