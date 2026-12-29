package com.marketdesk.pos;

import java.util.ArrayList;
import java.util.List;

final class HidBarcode {
    private static final String PLAIN = "-=[]\\;'`,./";
    private static final String SHIFTED = "_+{}|:\"~<>?";
    private static final int[] SYMBOLS = {45, 46, 47, 48, 49, 51, 52, 53, 54, 55, 56};
    private static final String DIGIT_SHIFT = "!@#$%^&*()";

    private HidBarcode() {}

    static List<byte[]> reports(String code, boolean capsLock) {
        if (code == null || code.trim().isEmpty() || code.length() > 256)
            throw new IllegalArgumentException("Scan a barcode containing 1 to 256 characters.");
        List<byte[]> reports = new ArrayList<>(code.length() + 1);
        for (int i = 0; i < code.length(); i++) {
            char value = code.charAt(i);
            int key;
            boolean shift = false;
            if (value >= 'a' && value <= 'z') {
                key = 4 + value - 'a';
                shift = capsLock;
            } else if (value >= 'A' && value <= 'Z') {
                key = 4 + value - 'A';
                shift = !capsLock;
            } else if (value >= '0' && value <= '9') {
                key = 30 + (value - '0' + 9) % 10;
            } else if (value == ' ') {
                key = 44;
            } else if (PLAIN.indexOf(value) >= 0) {
                key = SYMBOLS[PLAIN.indexOf(value)];
            } else if (SHIFTED.indexOf(value) >= 0) {
                key = SYMBOLS[SHIFTED.indexOf(value)];
                shift = true;
            } else if (DIGIT_SHIFT.indexOf(value) >= 0) {
                key = 30 + DIGIT_SHIFT.indexOf(value);
                shift = true;
            } else {
                throw new IllegalArgumentException("Bluetooth scanning supports printable English keyboard characters.");
            }
            reports.add(key(key, shift));
        }
        reports.add(key(40, false));
        return reports;
    }

    private static byte[] key(int code, boolean shift) {
        return new byte[]{(byte) (shift ? 2 : 0), 0, (byte) code, 0, 0, 0, 0, 0};
    }
}
