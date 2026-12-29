package com.marketdesk.pos;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ProductCode {
    static final int MAX_LENGTH = 4096;
    static final String TOO_LONG = "Use a product code with up to 4,096 characters.";
    private static final Pattern DIGITAL_LINK = Pattern.compile("(?i)^https?://[^/?#]+/(?:[^?#]*/)?01/([0-9]{14})(?=[/?#]|$)");
    private static final Pattern GS1_TEXT = Pattern.compile("^(?:\\(01\\)|\\]Q301|\\]d201|\\u001d01)([0-9]{14})");

    private ProductCode() {}

    static String clean(String value) {
        String code = value == null ? "" : value.trim();
        if (code.startsWith("\uFEFF")) code = code.substring(1).trim();
        return code;
    }

    static String gtin(String value) {
        String digits = value;
        if (!digits.matches("(?:[0-9]{8}|[0-9]{12,14})")) {
            Matcher link = DIGITAL_LINK.matcher(value);
            Matcher gs1 = GS1_TEXT.matcher(value);
            if (link.find()) digits = link.group(1);
            else if (gs1.find()) digits = gs1.group(1);
            else return "";
        }

        int sum = 0, weight = 1;
        for (int i = digits.length() - 1; i >= 0; i--) {
            sum += (digits.charAt(i) - '0') * weight;
            weight = 4 - weight;
        }
        if (sum == 0 || sum % 10 != 0) return "";
        return "00000000000000".substring(digits.length()) + digits;
    }
}
