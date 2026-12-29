package com.marketdesk.pos;

import java.util.Arrays;
import java.util.OptionalLong;

final class RestockForecast {
    static final int HISTORY_DAYS = 42;
    static final int FORECAST_DAYS = 7;
    private static final int MIN_DAYS = 14;
    private static final int MIN_SELLING_DAYS = 3;

    private interface Model {
        double[] predict(long[] sales);
    }

    private static final Model[] MODELS = {
        sales -> smooth(sales, .25, false),
        sales -> smooth(sales, .65, false),
        sales -> smooth(sales, .55, true),
        RestockForecast::weekdays
    };

    private RestockForecast() {}

    static OptionalLong predict(long[] sales) {
        int firstSale = 0;
        while (firstSale < sales.length && sales[firstSale] == 0) firstSale++;
        if (sales.length - firstSale < MIN_DAYS) return OptionalLong.empty();

        long[] history = Arrays.copyOfRange(sales, firstSale, sales.length);
        long sellingDays = Arrays.stream(history).filter(units -> units > 0).count();
        if (sellingDays < MIN_SELLING_DAYS) return OptionalLong.empty();

        int split = history.length - FORECAST_DAYS;
        long[] training = Arrays.copyOf(history, split);
        long[] validation = Arrays.copyOfRange(history, split, history.length);
        Model best = MODELS[0];
        double bestError = Double.POSITIVE_INFINITY;
        for (Model model : MODELS) {
            double error = validationError(model.predict(training), validation);
            if (error < bestError) {
                bestError = error;
                best = model;
            }
        }

        double nextWeek = Arrays.stream(best.predict(history)).sum();
        return OptionalLong.of(Math.round(nextWeek));
    }

    static long reorder(long inStock, long threshold, OptionalLong estimate) {
        long target = Math.max(threshold, estimate.orElse(0));
        return Math.max(0, target - inStock);
    }

    private static double validationError(double[] predictions, long[] actual) {
        double dailyError = 0, weeklyError = 0;
        for (int i = 0; i < actual.length; i++) {
            double error = predictions[i] - actual[i];
            dailyError += Math.abs(error);
            weeklyError += error;
        }
        return (dailyError + Math.abs(weeklyError)) / 2;
    }

    private static double[] smooth(long[] history, double alpha, boolean useTrend) {
        double level = history[0], trend = 0;
        double damping = .85;
        for (int i = 1; i < history.length; i++) {
            double previous = level;
            level = alpha * history[i] + (1 - alpha) * (level + damping * trend);
            if (useTrend) trend = .3 * (level - previous) + .7 * damping * trend;
        }

        double[] forecast = new double[FORECAST_DAYS];
        double trendMultiplier = 0, damped = 1;
        for (int day = 0; day < forecast.length; day++) {
            damped *= damping;
            trendMultiplier += damped;
            forecast[day] = Math.max(0, level + trendMultiplier * trend);
        }
        return forecast;
    }

    private static double[] weekdays(long[] history) {
        double[] forecast = new double[FORECAST_DAYS];
        for (int day = 0; day < forecast.length; day++) {
            double units = 0, weight = 0, recency = 1;
            for (int week = 1; week <= 4; week++) {
                int index = history.length + day - FORECAST_DAYS * week;
                if (index < 0) break;
                units += history[index] * recency;
                weight += recency;
                recency *= .65;
            }
            forecast[day] = units / weight;
        }
        return forecast;
    }
}
