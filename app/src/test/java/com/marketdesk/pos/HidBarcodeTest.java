package com.marketdesk.pos;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class HidBarcodeTest {
    @Test public void numericBarcodeEndsWithOneEnterKey() {
        var reports = HidBarcode.reports("0123456789", false);
        assertEquals(11, reports.size());
        assertReport(reports.get(0), 0, 39);
        for (int digit = 1; digit <= 9; digit++) assertReport(reports.get(digit), 0, 29 + digit);
        assertReport(reports.get(10), 0, 40);
    }

    @Test public void customerCardUsesExpectedKeysAndCaseWithCapsLock() {
        var reports = HidBarcode.reports("MEMBER:a-2", true);
        assertReport(reports.get(0), 0, 16);
        assertReport(reports.get(6), 2, 51);
        assertReport(reports.get(7), 2, 4);
        assertReport(reports.get(8), 0, 45);
        assertReport(reports.get(9), 0, 31);
    }

    @Test public void supportsPrintablePunctuationAndRejectsControlKeys() {
        var reports = HidBarcode.reports("~!@\\", false);
        assertReport(reports.get(0), 2, 53);
        assertReport(reports.get(1), 2, 30);
        assertReport(reports.get(2), 2, 31);
        assertReport(reports.get(3), 0, 49);
        assertThrows(IllegalArgumentException.class, () -> HidBarcode.reports("abc\n123", false));
        assertThrows(IllegalArgumentException.class, () -> HidBarcode.reports("ગુજરાતી", false));
        assertThrows(IllegalArgumentException.class, () -> HidBarcode.reports(" ", false));
    }

    private static void assertReport(byte[] report, int modifier, int key) {
        assertArrayEquals(new byte[]{(byte) modifier, 0, (byte) key, 0, 0, 0, 0, 0}, report);
    }
}
