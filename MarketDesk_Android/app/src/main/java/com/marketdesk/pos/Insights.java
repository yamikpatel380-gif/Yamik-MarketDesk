package com.marketdesk.pos;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.List;

import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class Insights {
    private final MainActivity a;
    private boolean monthly;
    private int period;
    private long from, through;
    private static final String[] PERIODS = {"Today", "Last 7 days", "This month", "This year", "Custom range"};

    Insights(MainActivity activity) { a = activity; }

    private record SalesData(JSONObject totals, List<JSONObject> methods, List<JSONObject> products,
                             List<JSONObject> customers, long refunded, long rewards) {}
    private record HomeData(SalesData sales, JSONObject count, List<JSONObject> recent, List<JSONObject> adjustments, Series graph) {}
    private record Series(String[] names, long[] values) {}

    void dashboard() {
        LinearLayout body = a.page("Dashboard", "YAMIK MARKETDESK  /  STORE OVERVIEW", null, true);
        long today = Dates.day(0), tomorrow = Dates.day(1);
        boolean month = monthly;
        String currency = a.currency();
        LinearLayout store = a.card(body, 0xff0d150f, BORDER);
        LinearLayout identity = a.row();
        LinearLayout heading = a.column();
        heading.addView(a.text(s(a.settings, "name"), 20, TEXT, true));
        a.space(heading, 6);
        heading.addView(a.text(Dates.format(today, "EEEE, dd MMMM"), 13, MUTED, false));
        a.expand(identity, heading);
        a.gap(identity, 12);
        identity.addView(Brand.image(a), new LinearLayout.LayoutParams(a.dp(66), a.dp(66)));
        store.addView(identity);
        LinearLayout main = a.column();
        body.addView(main);
        loading(main);
        a.run(() -> new HomeData(sales(today, tomorrow, currency), a.db.one("SELECT "
                        + "(SELECT COUNT(*) FROM products WHERE archived=0) products,"
                        + "(SELECT COUNT(*) FROM customers) customers,"
                        + "(SELECT COUNT(*) FROM products WHERE archived=0 AND stock>0 AND stock<=threshold) low,"
                        + "(SELECT COUNT(*) FROM products WHERE archived=0 AND stock=0) out,"
                        + "(SELECT COUNT(*) FROM cards WHERE frozen=0) cards"),
                a.db.query("SELECT id,number,name,time,total,currency,refunded FROM sales ORDER BY time DESC LIMIT 4"),
                a.db.query("SELECT * FROM adjustments ORDER BY time DESC LIMIT 4"), daySeries(month ? 30 : 7, tomorrow, currency)), data -> {
            main.removeAllViews();
            JSONObject totals = data.sales().totals();
            LinearLayout hero = a.card(main, 0xff111d12, 0xff324a25);
            var surface = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{0xff182b16, 0xff0a110b});
            surface.setCornerRadius(a.dp(24));
            surface.setStroke(a.dp(1), 0xff39502d);
            hero.setBackground(surface);
            hero.setPadding(a.dp(21), a.dp(20), a.dp(21), a.dp(18));
            LinearLayout top = a.row();
            TextView now = a.caption(a.t("TODAY’S REVENUE"));
            now.setTextColor(GREEN);
            a.expand(top, now);
            top.addView(a.mono(Dates.format(today, "dd MMM"), 12, MUTED));
            hero.addView(top);
            a.space(hero, 8);
            TextView value = a.text(a.money(n(totals, "total")), 42, TEXT, true);
            value.setLetterSpacing(-.04f);
            hero.addView(value);
            a.space(hero, 14);
            a.buttons(hero, "New Sale", a.register::newSale, "Scan Barcode", a.register::openScanner);
            LinearLayout half = a.row();
            half.setGravity(android.view.Gravity.TOP);
            main.addView(half);
            metric(half, "Completed bills", "" + n(totals, "bills"), "receipt", GREEN);
            a.gap(half, 10);
            metric(half, "Estimated profit", a.money(n(totals, "profit")), "chart", EMERALD);
            LinearLayout chart = a.card(main);
            a.section(chart, "Revenue trend", month ? "30 days" : "7 days", () -> { monthly = !monthly; dashboard(); });
            trend(chart, data.graph(), currency);
            LinearLayout count = a.row();
            count.setGravity(android.view.Gravity.TOP);
            main.addView(count);
            metric(count, "Products", "" + n(data.count(), "products"), "box", GREEN);
            a.gap(count, 8);
            metric(count, "Customers", "" + n(data.count(), "customers"), "people", GREEN);
            a.gap(count, 8);
            metric(count, "Active cards", "" + n(data.count(), "cards"), "card", EMERALD);
            LinearLayout health = a.card(main);
            a.pair(health, "Low-stock products", "" + n(data.count(), "low"), false);
            a.pair(health, "Out-of-stock products", "" + n(data.count(), "out"), false);
            a.buttons(health, "Add Product", () -> a.catalog.editProduct(obj(), "", () -> a.go(0), null),
                    "Add Customer", () -> a.catalog.newCustomer(() -> a.go(0)));
            a.entry(main, "people", "Sales CRM", "Leads, contacts, deals and follow-ups", () -> a.crm.home(() -> a.go(0)));
            a.entry(main, "chart", "AI Stock Forecast", "7-day demand and reorder suggestions",
                    () -> stockForecast(() -> a.go(0)));
            a.section(main, "Recent sales", "Bill History", () -> a.register.history("", () -> a.go(0)));
            if (data.recent().isEmpty()) a.empty(main, "receipt", "No completed sales", "Your receipts and payment totals will appear after the first sale.");
            for (JSONObject sale : data.recent()) a.entry(main, "receipt", s(sale, "name") + " · " + Money.format(n(sale, "total"), s(sale, "currency")),
                    Dates.format(n(sale, "time"), "dd MMM, HH:mm") + (n(sale, "refunded") == 1 ? "  ·  " + a.t("Refunded") : ""),
                    () -> a.register.receipt(s(sale, "id"), () -> a.go(0)));
            a.section(main, "Sales breakdown", "Reports", () -> reports(() -> a.go(0)));
            breakdown(main, data.sales().methods(), data.sales().products());
            a.section(main, "Recent inventory adjustments", "View all", () -> a.catalog.adjustments("", () -> a.go(0)));
            if (data.adjustments().isEmpty()) a.empty(main, "box", "No stock changes", "Inventory changes will appear here.");
            for (JSONObject adjustment : data.adjustments()) {
                LinearLayout card = a.card(main);
                a.pair(card, s(adjustment, "name"), Long.toString(n(adjustment, "change_amount")), false);
                card.addView(a.text(s(adjustment, "reason") + " · " + Dates.format(n(adjustment, "time"), "dd MMM, HH:mm"), 12, MUTED, false));
            }
        });
    }

    private record StockPlan(String product, String name, long stock, OptionalLong demand, long reorder) {}

    void stockForecast(Runnable back) {
        LinearLayout body = a.page("AI Stock Forecast", "INVENTORY", back, false);
        LinearLayout intro = a.card(body, 0xff152417, BORDER);
        intro.addView(a.text(a.t("Next 7 days"), 22, GREEN, true));
        a.space(intro, 8);
        intro.addView(a.text(a.t("MarketDesk learns from up to 42 completed days of local sales and estimates what to reorder."),
                14, TEXT, false));
        a.space(intro, 8);
        intro.addView(a.text(a.t("Estimates need 14 days of history and sales on at least 3 different days."),
                13, MUTED, false));
        LinearLayout list = a.column();
        body.addView(list);
        loading(list);
        a.run(this::stockPlans, plans -> showStockPlans(list, plans, 40, back), error -> {
            list.removeAllViews();
            list.addView(a.text(a.t(error), 14, RED, false));
            a.full(list, "Try again", true, () -> stockForecast(back));
        });
    }

    private List<StockPlan> stockPlans() {
        int length = RestockForecast.HISTORY_DAYS;
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(Dates.day(-length));
        long[] boundaries = new long[length + 1];
        for (int i = 0; i <= length; i++) {
            boundaries[i] = day.getTimeInMillis();
            day.add(Calendar.DATE, 1);
        }

        Map<String, long[]> sold = new HashMap<>();
        for (JSONObject daySales : a.db.dailyProductSales(boundaries)) {
            long[] history = sold.computeIfAbsent(s(daySales, "product"), product -> new long[length]);
            history[(int) n(daySales, "day_index")] = n(daySales, "units");
        }

        List<StockPlan> plans = new ArrayList<>();
        for (JSONObject item : a.db.query("SELECT id,name,stock,threshold FROM products WHERE archived=0")) {
            String id = s(item, "id");
            long[] history = sold.get(id);
            OptionalLong estimate = history == null ? OptionalLong.empty() : RestockForecast.predict(history);
            long stock = n(item, "stock");
            plans.add(new StockPlan(id, s(item, "name"), stock, estimate,
                    RestockForecast.reorder(stock, n(item, "threshold"), estimate)));
        }
        plans.sort(Comparator.comparingLong(StockPlan::reorder).reversed()
                .thenComparing(plan -> !plan.demand().isPresent())
                .thenComparing(StockPlan::name, String.CASE_INSENSITIVE_ORDER));
        return plans;
    }

    private void showStockPlans(LinearLayout list, List<StockPlan> plans, int limit, Runnable back) {
        list.removeAllViews();
        if (plans.isEmpty()) {
            a.empty(list, "box", "No products found", "Add products in Inventory.");
            return;
        }
        for (StockPlan plan : plans.subList(0, Math.min(limit, plans.size()))) {
            LinearLayout tile = a.card(list);
            tile.addView(a.text(plan.name(), 18, TEXT, true));
            a.space(tile, 10);
            a.pair(tile, "Available stock", Long.toString(plan.stock()), false);
            a.pair(tile, "Estimated demand", plan.demand().isPresent() ? Long.toString(plan.demand().getAsLong()) : "—", false);
            a.pair(tile, "Units to reorder", Long.toString(plan.reorder()), plan.reorder() > 0);
            if (!plan.demand().isPresent()) {
                tile.addView(a.text(a.t("Waiting for more sales history. Reorder uses your stock threshold."),
                        12, MUTED, false));
            }
            tile.setOnClickListener(view -> a.catalog.productDetail(plan.product(), () -> stockForecast(back)));
            tile.setFocusable(true);
        }
        if (plans.size() > limit) a.full(list, "Show more", false, () -> showStockPlans(list, plans, limit + 40, back));
    }

    private void loading(LinearLayout body) {
        var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(a);
        progress.setIndeterminate(true);
        progress.setIndicatorColor(GREEN);
        progress.setTrackColor(RAISED);
        body.addView(progress, new LinearLayout.LayoutParams(-1, a.dp(8)));
    }

    private void metric(LinearLayout row, String title, String value, String icon, int color) {
        LinearLayout tile = a.card(row);
        var glyph = new MainActivity.Glyph(a, icon, color);
        glyph.setBackground(a.shape(0xff1d2c17, 12, 0));
        tile.addView(glyph, new LinearLayout.LayoutParams(a.dp(33), a.dp(33)));
        a.space(tile, 10);
        tile.addView(a.text(value, 21, TEXT, true));
        a.space(tile, 5);
        tile.addView(a.text(a.t(title), 12, MUTED, false));
    }

    private SalesData sales(long start, long end, String currency) {
        String predicate = "s.time>=? AND s.time<? AND s.currency=? AND s.refunded=0";
        JSONObject stats = a.db.one("SELECT COUNT(*) bills, COALESCE(SUM(total),0) total, COALESCE(SUM(subtotal),0) gross,"
                + " COALESCE(SUM(total-tax-cost),0) profit, COALESCE(SUM(discount),0) discounts, COALESCE(SUM(tax),0) tax"
                + " FROM sales s WHERE " + predicate, start, end, currency);
        List<JSONObject> methods = a.db.query("SELECT method name, SUM(amount) value FROM payments p JOIN sales s ON s.id=p.sale WHERE "
                + predicate + " GROUP BY method ORDER BY value DESC", start, end, currency);
        List<JSONObject> products = a.db.query("SELECT i.name, SUM(quantity) value, SUM(i.total) amount FROM items i JOIN sales s ON s.id=i.sale WHERE "
                + predicate + " GROUP BY i.product ORDER BY value DESC LIMIT 12", start, end, currency);
        List<JSONObject> customers = a.db.query("SELECT s.name, SUM(total) value FROM sales s WHERE " + predicate
                + " AND customer<>'' GROUP BY customer ORDER BY value DESC LIMIT 12", start, end, currency);
        long refunds = a.db.count("SELECT COALESCE(SUM(r.amount),0) value FROM refunds r JOIN sales s ON s.id=r.sale "
                + "WHERE r.time>=? AND r.time<? AND s.currency=?", start, end, currency);
        long rewards = a.db.count("SELECT COALESCE(SUM(reward),0) value FROM sales s WHERE " + predicate, start, end, currency);
        return new SalesData(stats, methods, products, customers, refunds, rewards);
    }

    private Series daySeries(int days, long end, String currency) {
        String[] dates = new String[days];
        long[] values = new long[days];
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(end);
        cal.add(Calendar.DATE, -days);
        long start = cal.getTimeInMillis();
        for (int i = 0; i < days; i++) {
            long lower = cal.getTimeInMillis();
            dates[i] = Dates.format(lower, days <= 7 ? "EEE" : "dd MMM");
            cal.add(Calendar.DATE, 1);
            values[i] = a.db.count("SELECT COALESCE(SUM(total),0) value FROM sales WHERE time>=? AND time<? AND refunded=0 AND currency=?",
                    lower, cal.getTimeInMillis(), currency);
        }
        return new Series(dates, values);
    }

    private Series groupedSeries(long start, long end, String currency) {
        int days = (int) Math.min(36600, Math.max(1, Math.ceil((end - start) / 86_400_000d)));
        if (days <= 31) return daySeries(days, end, currency);
        List<String> labels = new ArrayList<>();
        List<Long> amounts = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(start);
        int step = Math.max(1, (days + 11) / 12);
        while (cal.getTimeInMillis() < end) {
            long lower = cal.getTimeInMillis();
            labels.add(Dates.format(lower, "dd MMM"));
            cal.add(Calendar.DATE, step);
            amounts.add(a.db.count("SELECT COALESCE(SUM(total),0) value FROM sales WHERE time>=? AND time<? AND refunded=0 AND currency=?",
                    lower, Math.min(end, cal.getTimeInMillis()), currency));
        }
        return new Series(labels.toArray(new String[0]), amounts.stream().mapToLong(Long::longValue).toArray());
    }

    private record Report(SalesData sales, Series graph, List<JSONObject> low, long valuation) {}

    void reports(Runnable back) {
        LinearLayout body = a.page("Reports", "ANALYTICS", back, false);
        resolveRange();
        a.buttons(body, PERIODS[period], () -> a.choose("Report period", PERIODS, selected -> {
            if (selected == 4) custom(back);
            else { period = selected; reports(back); }
        }), "Export CSV", () -> export(from, through));
        a.space(body, 9);
        LinearLayout content = a.column();
        body.addView(content);
        loading(content);
        long start = from, end = through;
        String currency = a.currency();
        a.run(() -> new Report(sales(start, end, currency), groupedSeries(start, end, currency),
                a.db.query("SELECT name, stock FROM products WHERE archived=0 AND stock<=threshold ORDER BY stock,name LIMIT 20"),
                a.db.count("SELECT COALESCE(SUM(stock*cost),0) value FROM products WHERE archived=0")), report -> {
            content.removeAllViews();
            SalesData result = report.sales();
            JSONObject totals = result.totals();
            LinearLayout card = a.card(content, 0xff152417, BORDER);
            card.addView(a.caption(Dates.format(start, "dd MMM yyyy") + " — " + Dates.format(end - 1, "dd MMM yyyy")));
            a.space(card, 14);
            a.pair(card, "Revenue collected", a.money(n(totals, "total")), true);
            a.pair(card, "Gross revenue before discounts and tax", a.money(n(totals, "gross")), false);
            a.pair(card, "Estimated gross profit", a.money(n(totals, "profit")), false);
            a.pair(card, "Completed bills", "" + n(totals, "bills"), false);
            a.pair(card, "Total discounts", a.money(n(totals, "discounts")), false);
            a.pair(card, "Tax collected", a.money(n(totals, "tax")), false);
            a.pair(card, "Refunds recorded", a.money(result.refunded()), false);
            a.pair(card, "Rewards redeemed", a.money(result.rewards()), false);
            LinearLayout chart = a.card(content);
            a.section(chart, "Revenue trend", null, null);
            trend(chart, report.graph(), currency);
            breakdown(content, result.methods(), result.products());
            LinearLayout inventory = a.card(content);
            a.pair(inventory, "Inventory valuation at cost", a.money(report.valuation()), true);
            a.section(inventory, "Low-stock report", null, null);
            if (report.low().isEmpty()) inventory.addView(a.text(a.t("No low-stock products"), 13, MUTED, false));
            for (JSONObject row : report.low()) a.pair(inventory, s(row, "name"), "" + n(row, "stock"), false);
            LinearLayout customers = a.card(content);
            a.section(customers, "Customer spending", null, null);
            if (result.customers().isEmpty()) customers.addView(a.text(a.t("No customer sales in this period"), 13, MUTED, false));
            for (JSONObject row : result.customers()) a.pair(customers, s(row, "name"), a.money(n(row, "value")), false);
        });
    }

    private void resolveRange() {
        if (period == 4) return;
        through = Dates.day(1);
        from = switch (period) {
            case 1 -> Dates.day(-6);
            case 2, 3 -> {
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(Dates.day(0));
                if (period == 3) cal.set(Calendar.DAY_OF_YEAR, 1);
                else cal.set(Calendar.DAY_OF_MONTH, 1);
                yield cal.getTimeInMillis();
            }
            default -> Dates.day(0);
        };
    }

    private void custom(Runnable back) {
        LinearLayout form = a.column();
        EditText start = a.field(form, "From (YYYY-MM-DD)", Dates.format(from, "yyyy-MM-dd"), TEXT_INPUT);
        EditText end = a.field(form, "Through (YYYY-MM-DD)", Dates.format(through - 1, "yyyy-MM-dd"), TEXT_INPUT);
        a.form("Custom range", form, "Apply", dialog -> {
            long lower = Dates.parse(MainActivity.value(start)), upper = Dates.after(Dates.parse(MainActivity.value(end)));
            if (lower >= upper || upper - lower > 3_163_680_000_000L) { a.inform("Check the date range."); return; }
            period = 4; from = lower; through = upper;
            dialog.dismiss();
            reports(back);
        });
    }

    private void export(long start, long end) {
        String currency = a.currency();
        a.run(() -> {
            SalesData data = sales(start, end, currency);
            List<List<String>> rows = new ArrayList<>();
            rows.add(java.util.Arrays.asList("section", "name", "value", "currency"));
            for (String key : java.util.Arrays.asList("total", "gross", "profit", "discounts", "tax")) rows.add(java.util.Arrays.asList("summary", key, Money.decimal(n(data.totals(), key)), currency));
            rows.add(java.util.Arrays.asList("summary", "completed_bills", "" + n(data.totals(), "bills"), ""));
            rows.add(java.util.Arrays.asList("summary", "refunds", Money.decimal(data.refunded()), currency));
            rows.add(java.util.Arrays.asList("summary", "rewards", Money.decimal(data.rewards()), currency));
            for (JSONObject r : data.methods()) rows.add(java.util.Arrays.asList("payment", s(r, "name"), Money.decimal(n(r, "value")), currency));
            for (JSONObject r : data.products()) rows.add(java.util.Arrays.asList("units_sold", s(r, "name"), "" + n(r, "value"), ""));
            for (JSONObject r : data.customers()) rows.add(java.util.Arrays.asList("customer", s(r, "name"), Money.decimal(n(r, "value")), currency));
            rows.add(java.util.Arrays.asList("inventory", "valuation_at_cost", Money.decimal(a.db.count("SELECT COALESCE(SUM(stock*cost),0) value FROM products WHERE archived=0")), currency));
            for (JSONObject r : a.db.query("SELECT name,stock FROM products WHERE archived=0 AND stock<=threshold ORDER BY stock,name"))
                rows.add(java.util.Arrays.asList("low_stock", s(r, "name"), "" + n(r, "stock"), ""));
            Series trend = groupedSeries(start, end, currency);
            for (int i = 0; i < trend.names().length; i++) rows.add(java.util.Arrays.asList("revenue_trend", trend.names()[i], Money.decimal(trend.values()[i]), currency));
            return Interchange.csv(rows);
        }, csv -> a.admin.writeText("marketdesk-sales-report.csv", csv));
    }

    private void breakdown(LinearLayout body, List<JSONObject> methods, List<JSONObject> products) {
        LinearLayout payments = a.card(body);
        a.section(payments, "Payment methods", null, null);
        long max = methods.stream().mapToLong(r -> n(r, "value")).max().orElse(1);
        if (methods.isEmpty()) payments.addView(a.text(a.t("No payments in this period"), 13, MUTED, false));
        for (JSONObject method : methods) {
            a.pair(payments, s(method, "name"), a.money(n(method, "value")), false);
            var bar = new com.google.android.material.progressindicator.LinearProgressIndicator(a);
            bar.setIndicatorColor(EMERALD);
            bar.setTrackColor(RAISED);
            bar.setProgressCompat(max == 0 ? 0 : (int) ((double) n(method, "value") * 100 / max), true);
            payments.addView(bar, new LinearLayout.LayoutParams(-1, a.dp(6)));
            a.space(payments, 10);
        }
        LinearLayout best = a.card(body);
        a.section(best, "Best-selling products", null, null);
        if (products.isEmpty()) best.addView(a.text(a.t("No products sold in this period"), 13, MUTED, false));
        for (JSONObject product : products) a.pair(best, s(product, "name"), n(product, "value") + " " + a.t("sold"), false);
    }

    private void trend(LinearLayout body, Series series, String currency) {
        TextView detail = a.mono(series.names()[series.names().length - 1] + "  ·  " + Money.format(series.values()[series.values().length - 1], currency), 12, MUTED);
        body.addView(new Chart(a, series, index -> detail.setText(series.names()[index] + "  ·  " + Money.format(series.values()[index], currency))),
                new LinearLayout.LayoutParams(-1, a.dp(155)));
        a.space(body, 11);
        body.addView(detail);
    }

    private static final class Chart extends View {
        private final Series series;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final java.util.function.IntConsumer select;
        private final ValueAnimator reveal = ValueAnimator.ofFloat(0, 1);
        private float progress;
        private int active = -1;

        Chart(Context context, Series series, java.util.function.IntConsumer select) {
            super(context);
            this.series = series;
            this.select = select;
            setContentDescription("Revenue chart. Tap a column for the amount.");
            setClickable(true);
            reveal.setDuration(470);
            reveal.addUpdateListener(update -> { progress = (float) update.getAnimatedValue(); invalidate(); });
            reveal.start();
        }

        @Override protected void onDetachedFromWindow() {
            reveal.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight();
            float floor = height * .84f, step = width / series.values().length;
            long maximum = 1;
            for (long value : series.values()) maximum = Math.max(maximum, value);
            paint.setStrokeWidth(1f);
            paint.setColor(BORDER);
            for (int i = 0; i < 4; i++) canvas.drawLine(0, floor * (i + 1) / 4, width, floor * (i + 1) / 4, paint);
            for (int i = 0; i < series.values().length; i++) {
                float x = step * i, y = floor - (float) series.values()[i] / maximum * floor * .86f * progress;
                paint.setColor(active == i ? GREEN : series.values()[i] == 0 ? BORDER : EMERALD);
                float inset = step * .17f;
                canvas.drawRoundRect(x + inset, Math.min(floor - 2, y), x + step - inset, floor, 5, 5, paint);
            }
            paint.setColor(MUTED);
            paint.setTextSize(height * .076f);
            paint.setTypeface(Typeface.MONOSPACE);
            int interval = Math.max(1, (series.names().length + 6) / 7);
            for (int i = 0; i < series.names().length; i += interval)
                canvas.drawText(series.names()[i], i * step + 2, height - 3, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (event.getAction() == MotionEvent.ACTION_UP) {
                active = Math.max(0, Math.min(series.values().length - 1, (int) (event.getX() / getWidth() * series.values().length)));
                select.accept(active);
                invalidate();
                performClick();
                return true;
            }
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
