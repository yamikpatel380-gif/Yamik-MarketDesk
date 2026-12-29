package com.marketdesk.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

final class Money {
    static final long LIMIT = 100_000_000_000_000L;

    static long parse(String value) {
        if (value.trim().isEmpty()) return 0;
        long result = new BigDecimal(value.trim()).movePointRight(2).longValueExact();
        if (result < 0 || result > LIMIT) throw new IllegalArgumentException("Enter an amount within the supported range.");
        return result;
    }

    static long percent(long base, long basisPoints) {
        return BigDecimal.valueOf(base).multiply(BigDecimal.valueOf(basisPoints))
                .divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP).longValueExact();
    }

    static String decimal(long value) {
        return BigDecimal.valueOf(value, 2).toPlainString();
    }

    static String format(long value, String currency) {
        String symbol = switch (currency) {
            case "USD" -> "$";
            case "EUR" -> "€";
            case "GBP" -> "£";
            default -> "₹";
        };
        return (value < 0 ? "−" : "") + symbol + String.format(Locale.ENGLISH, "%,.2f", BigDecimal.valueOf(Math.abs(value), 2));
    }
}
