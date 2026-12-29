package com.marketdesk.pos;

import org.junit.Test;

import java.util.Arrays;
import java.util.OptionalLong;

import static org.junit.Assert.*;

public class RestockForecastTest {
    @Test public void stableSalesProduceAWeeklyEstimate() {
        long[] history = new long[42];
        Arrays.fill(history, 5);
        OptionalLong prediction = RestockForecast.predict(history);
        assertEquals(35, prediction.getAsLong());
        assertEquals(25, RestockForecast.reorder(10, 3, prediction));
        assertEquals(0, RestockForecast.reorder(40, 3, prediction));
    }

    @Test public void findsRecurringHighDemandOnTheSameDays() {
        long[] history = new long[42];
        for (int i = 0; i < history.length; i++) if (i % 7 == 5) history[i] = 25;
        assertEquals(25, RestockForecast.predict(history).getAsLong());
    }

    @Test public void risingSalesCanRaiseTheForecastBeyondLastWeek() {
        long[] history = new long[42];
        Arrays.setAll(history, index -> index + 1L);
        long previousWeek = Arrays.stream(history, 35, 42).sum();
        assertTrue(RestockForecast.predict(history).getAsLong() > previousWeek);
    }

    @Test public void sparseAndNewProductsUseOnlyTheirThreshold() {
        long[] history = new long[42];
        history[4] = 10;
        history[18] = 15;
        OptionalLong prediction = RestockForecast.predict(history);
        assertFalse(prediction.isPresent());
        assertEquals(4, RestockForecast.reorder(1, 5, prediction));

        Arrays.fill(history, 38, 42, 10);
        Arrays.fill(history, 0, 38, 0);
        assertFalse(RestockForecast.predict(history).isPresent());
    }
}
