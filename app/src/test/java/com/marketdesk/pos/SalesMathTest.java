package com.marketdesk.pos;

import org.junit.Test;
import static org.junit.Assert.*;

public class SalesMathTest {
    @Test public void cashChangeIsExact() {
        SalesMath.Cash pay = SalesMath.cash(Money.parse("110"), Money.parse("500"));
        assertEquals(0, pay.remaining());
        assertEquals(39_000, pay.change());
        assertEquals(1_001, SalesMath.cash(11_001, 10_000).remaining());
    }

    @Test public void roundsHalfUpAndAllocatesEveryPaise() {
        assertEquals(1, Money.percent(5, 1000));
        assertEquals(25, SalesMath.line(1000, 400, 1, 250).itemDiscount());
        long first = SalesMath.allocate(11, 58, 100);
        assertEquals(6, first);
        assertEquals(5, SalesMath.allocate(11, 100, 100) - first);
    }

    @Test(expected = ArithmeticException.class) public void rejectsFractionsOfPaise() {
        Money.parse("0.001");
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsNegativeInput() {
        Money.parse("-10");
    }
}
