package com.marketdesk.pos;

import java.math.BigDecimal;

final class SalesMath {
    record Line(long gross, long itemDiscount, long afterItem, long cost) {}
    record Cash(long remaining, long change) {}

    static Line line(long price, long cost, long quantity, long discountPoints) {
        if (quantity <= 0 || discountPoints < 0 || discountPoints > 10_000)
            throw new IllegalArgumentException("Invalid quantity or discount.");
        long gross = Math.multiplyExact(price, quantity);
        long discount = Money.percent(gross, discountPoints);
        return new Line(gross, discount, gross - discount, Math.multiplyExact(cost, quantity));
    }

    static long allocate(long amount, long runningBase, long eligibleBase) {
        if (eligibleBase == 0) return 0;
        return BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(runningBase))
                .divideToIntegralValue(BigDecimal.valueOf(eligibleBase)).longValueExact();
    }

    static Cash cash(long due, long received) {
        return new Cash(Math.max(0, due - received), Math.max(0, received - due));
    }
}
