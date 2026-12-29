package com.marketdesk.pos;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

final class Dates {
    static long day(int offset) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        calendar.add(Calendar.DATE, offset);
        return calendar.getTimeInMillis();
    }

    static String format(long time, String pattern) {
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(time));
    }

    static long parse(String date) {
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException("Use YYYY-MM-DD for dates.");
        SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        formatter.setLenient(false);
        ParsePosition position = new ParsePosition(0);
        Date parsed = formatter.parse(date, position);
        if (parsed == null || position.getIndex() != date.length()) throw new IllegalArgumentException("Enter a valid calendar date.");
        return parsed.getTime();
    }

    static String optional(String date) {
        String value = date.trim();
        if (!value.isEmpty()) parse(value);
        return value;
    }

    static long after(long date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(date);
        calendar.add(Calendar.DATE, 1);
        return calendar.getTimeInMillis();
    }
}
