package com.marketdesk.pos;

import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class Crm {
    private static final int PAGE = 40;
    private static final String[] TASK_FILTERS = {"Open", "Completed", "All tasks"};
    private final MainActivity a;

    Crm(MainActivity activity) { a = activity; }

    private CrmStore db() { return new CrmStore(a.db); }

    void home(Runnable back) {
        LinearLayout body = a.page("Sales CRM", "", back, false);
        LinearLayout summary = a.card(body, 0xff132414, 0xff324a25);
        a.section(summary, "Sales overview", null, null);
        a.run(() -> db().overview(), counts -> {
            a.pair(summary, "Open deals", Long.toString(counts.open()), true);
            a.pair(summary, "Active leads", Long.toString(counts.leads()), false);
            a.pair(summary, "Overdue tasks", Long.toString(counts.overdue()), counts.overdue() > 0);
        });
        Runnable backHome = () -> home(back);
        a.entry(body, "people", "Leads", "Track prospects and convert qualified leads", () -> people(false, backHome));
        a.entry(body, "people", "Contacts", "Find company and contact details", () -> people(true, backHome));
        a.entry(body, "chart", "Deals", "Track value, owners and closing dates", () -> deals("", backHome));
        a.entry(body, "receipt", "Tasks", "Assign and complete follow-ups", () -> tasks(0, backHome));
        a.entry(body, "chart", "Yamik Market AI", "Review sales and CRM totals with Ollama",
                () -> new MarketAi(a).open(backHome));
        a.entry(body, "chart", "Pipeline Report", "Review deal stages and export totals", () -> pipeline("", backHome));
    }

    private void people(boolean contacts, Runnable home) {
        String title = contacts ? "Contacts" : "Leads";
        LinearLayout body = a.page(title, "Sales CRM", home, false);
        Runnable back = () -> people(contacts, home);
        a.full(body, contacts ? "Add Contact" : "Add Lead", true, () -> personForm(obj(), contacts, back));
        EditText search = a.field(body, "Search name, company or contact details", "", TEXT_INPUT);
        LinearLayout list = a.column();
        body.addView(list);
        loadPeople(list, contacts, "", PAGE, back);
        a.search(search, term -> loadPeople(list, contacts, term, PAGE, back));
    }

    private void loadPeople(LinearLayout list, boolean contacts, String term, int limit, Runnable back) {
        a.run(() -> db().people(contacts, term, limit + 1), rows -> {
            list.removeAllViews();
            if (rows.isEmpty()) a.empty(list, "people", contacts ? "No contacts found" : "No leads found", "Create a record to get started.");
            for (JSONObject row : rows.subList(0, Math.min(limit, rows.size()))) {
                String caption = join(s(row, "company"), s(row, "owner"), contacts ? "" : a.t(s(row, "status")));
                a.entry(list, "people", s(row, "name"), caption, () -> personDetails(row, contacts, back));
            }
            if (rows.size() > limit) a.full(list, "Show more", false, () -> loadPeople(list, contacts, term, limit + PAGE, back));
        });
    }

    private void personDetails(JSONObject person, boolean contact, Runnable back) {
        LinearLayout body = a.page(s(person, "name"), contact ? "Contacts" : "Leads", back, false);
        LinearLayout info = a.card(body);
        detail(info, "Company", s(person, "company"));
        detail(info, "Phone", s(person, "phone"));
        detail(info, "Email address", s(person, "email"));
        detail(info, "Owner", s(person, "owner"));
        detail(info, "Source", s(person, "source"));
        if (!contact) detail(info, "Lead status", a.t(s(person, "status")));
        detail(info, "Notes", s(person, "notes"));
        Runnable refresh = () -> {
            String id = s(person, "id");
            a.run(() -> a.db.one("SELECT * FROM crm_people WHERE id=?", id),
                    saved -> personDetails(saved, n(saved, "kind") == 1, back));
        };
        a.full(body, contact ? "Edit Contact" : "Edit Lead", true, () -> personForm(person, contact, refresh));
        if (!contact) a.full(body, "Convert to Contact", false, () -> a.confirm("Convert to Contact",
                "Move this lead to Contacts and keep its linked deals?", "Convert", () -> a.run(() -> {
                    db().convertLead(s(person, "id"));
                    return true;
                }, done -> refresh.run())));
    }

    private void personForm(JSONObject row, boolean contact, Runnable back) {
        boolean create = row.length() == 0;
        LinearLayout body = a.page(create ? (contact ? "Add Contact" : "Add Lead") : (contact ? "Edit Contact" : "Edit Lead"),
                "Sales CRM", back, false);
        LinearLayout card = a.card(body);
        EditText name = field(card, row, "name", "Name", TEXT_INPUT);
        EditText company = field(card, row, "company", "Company", TEXT_INPUT);
        EditText email = field(card, row, "email", "Email address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText phone = field(card, row, "phone", "Phone", PHONE);
        EditText owner = field(card, row, "owner", "Owner", TEXT_INPUT);
        EditText source = field(card, row, "source", "Source", TEXT_INPUT);
        String[] status = {row.optString("status", "New")};
        if (!contact) select(card, "Lead status", CrmStore.LEAD_STATUS, status);
        EditText notes = field(card, row, "notes", "Notes", TEXT_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        a.full(body, "Save", true, () -> {
            if (!value(email).isEmpty() && !android.util.Patterns.EMAIL_ADDRESS.matcher(value(email)).matches()) {
                a.inform("Enter a valid email address.");
                return;
            }
            JSONObject record = obj("id", create ? Store.id() : s(row, "id"), "kind", contact ? 1 : 0,
                    "name", value(name), "company", value(company), "email", value(email), "phone", value(phone),
                    "owner", value(owner), "source", value(source), "status", status[0], "notes", value(notes), "updated", Store.now());
            a.run(() -> { db().savePerson(record, create); return true; }, saved -> back.run());
        });
    }

    private void deals(String initialStage, Runnable home) {
        LinearLayout body = a.page("Deals", "Sales CRM", home, false);
        String[] stage = {initialStage};
        a.full(body, "Add Deal", true, () -> dealForm(obj(), () -> deals(stage[0], home)));
        EditText search = a.field(body, "Search deal, owner or contact", "", TEXT_INPUT);
        LinearLayout list = a.column();
        Runnable back = () -> deals(stage[0], home);
        var stages = new ArrayList<>(Arrays.asList(CrmStore.STAGES));
        stages.add(0, "All stages");
        String[] options = stages.toArray(new String[0]);
        var filter = a.button(stage[0].isEmpty() ? options[0] : stage[0], false, () -> {});
        filter.setOnClickListener(view -> a.choose("Deal stage", options, selected -> {
            stage[0] = selected == 0 ? "" : options[selected];
            filter.setText(a.t(options[selected]));
            loadDeals(list, stage[0], value(search), PAGE, back);
        }));
        body.addView(filter);
        a.space(body, 6);
        body.addView(list);
        loadDeals(list, stage[0], "", PAGE, back);
        a.search(search, term -> loadDeals(list, stage[0], term, PAGE, back));
    }

    private void loadDeals(LinearLayout list, String stage, String term, int limit, Runnable back) {
        a.run(() -> db().deals(term, stage, limit + 1), rows -> {
            list.removeAllViews();
            if (rows.isEmpty()) a.empty(list, "chart", "No deals found", "Add a deal or change your filters.");
            for (JSONObject row : rows.subList(0, Math.min(limit, rows.size()))) {
                LinearLayout card = a.card(list);
                a.pair(card, s(row, "title"), money(row), true);
                card.addView(a.text(join(a.t(s(row, "stage")), s(row, "person_name"), s(row, "owner")), 13, MUTED, false));
                card.setOnClickListener(view -> dealDetails(row, back));
                card.setFocusable(true);
            }
            if (rows.size() > limit) a.full(list, "Show more", false, () -> loadDeals(list, stage, term, limit + PAGE, back));
        });
    }

    private void dealDetails(JSONObject row, Runnable back) {
        LinearLayout body = a.page(s(row, "title"), "Deals", back, false);
        LinearLayout card = a.card(body, 0xff132414, BORDER);
        a.pair(card, "Deal value", money(row), true);
        a.pair(card, "Deal stage", a.t(s(row, "stage")), false);
        detail(card, "Contact or lead", s(row, "person_name"));
        detail(card, "Owner", s(row, "owner"));
        detail(card, "Expected close", dayText(n(row, "close_date")));
        detail(card, "Notes", s(row, "notes"));
        String id = s(row, "id");
        Runnable refresh = () -> a.run(() -> a.db.one(
                "SELECT d.*,COALESCE(p.name,'') person_name FROM crm_deals d LEFT JOIN crm_people p ON p.id=d.person WHERE d.id=?", id),
                saved -> dealDetails(saved, back));
        a.buttons(body, "Change Stage", () -> a.choose("Deal stage", CrmStore.STAGES, next -> {
            String stage = CrmStore.STAGES[next];
            Runnable move = () -> a.run(() -> { db().moveDeal(id, stage); return true; }, done -> refresh.run());
            if (stage.equals("Won") || stage.equals("Lost")) a.confirm("Close Deal", "Mark this deal as " + a.t(stage) + "?", "Confirm", move);
            else move.run();
        }), "Edit Deal", () -> dealForm(row, refresh));
    }

    private void dealForm(JSONObject row, Runnable back) {
        boolean create = row.length() == 0;
        LinearLayout body = a.page(create ? "Add Deal" : "Edit Deal", "Sales CRM", back, false);
        LinearLayout card = a.card(body);
        EditText title = field(card, row, "title", "Deal name", TEXT_INPUT);
        String currency = row.optString("currency", a.currency());
        EditText amount = a.field(card, a.t("Deal value") + " (" + currency + ")", Money.decimal(n(row, "amount")), DECIMAL);
        EditText owner = field(card, row, "owner", "Owner", TEXT_INPUT);
        String[] stage = {row.optString("stage", CrmStore.STAGES[0])};
        select(card, "Deal stage", CrmStore.STAGES, stage);
        String[] person = {s(row, "person")};
        link(card, "Contact or lead", s(row, "person_name"), person, term -> db().personOptions(term));
        EditText close = dateField(card, "Expected close", n(row, "close_date"));
        EditText notes = field(card, row, "notes", "Notes", TEXT_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        a.full(body, "Save", true, () -> {
            JSONObject record = obj("id", create ? Store.id() : s(row, "id"), "title", value(title), "owner", value(owner),
                    "person", person[0].isEmpty() ? null : person[0], "amount", currencyValue(value(amount)), "currency", currency,
                    "stage", stage[0], "close_date", date(value(close)), "notes", value(notes), "updated", Store.now());
            if (n(record, "amount") < 0 || n(record, "close_date") < 0) return;
            a.run(() -> { db().saveDeal(record, create); return true; }, saved -> back.run());
        });
    }

    private void tasks(int initialFilter, Runnable home) {
        LinearLayout body = a.page("Tasks", "Sales CRM", home, false);
        int[] filter = {initialFilter};
        Runnable back = () -> tasks(filter[0], home);
        a.full(body, "Add Task", true, () -> taskForm(obj(), back));
        EditText search = a.field(body, "Search task, owner or deal", "", TEXT_INPUT);
        LinearLayout list = a.column();
        String[] state = {TASK_FILTERS[filter[0]]};
        select(body, "Task status", TASK_FILTERS, state, selected -> {
            filter[0] = Arrays.asList(TASK_FILTERS).indexOf(selected);
            loadTasks(list, filter[0], value(search), PAGE, back);
        });
        body.addView(list);
        loadTasks(list, filter[0], "", PAGE, back);
        a.search(search, term -> loadTasks(list, filter[0], term, PAGE, back));
    }

    private void loadTasks(LinearLayout list, int filter, String term, int limit, Runnable back) {
        a.run(() -> db().tasks(term, filter, limit + 1), rows -> {
            list.removeAllViews();
            if (rows.isEmpty()) a.empty(list, "receipt", "No tasks found", "Add a task or check a different status.");
            for (JSONObject row : rows.subList(0, Math.min(limit, rows.size()))) {
                boolean overdue = n(row, "completed") == 0 && n(row, "due") > 0 && n(row, "due") < Dates.day(0);
                String state = a.t(n(row, "completed") == 1 ? "Completed" : overdue ? "Overdue" : "Open");
                a.entry(list, "receipt", s(row, "title"), join(state, dayText(n(row, "due")), s(row, "owner")), () -> taskDetails(row, back));
            }
            if (rows.size() > limit) a.full(list, "Show more", false, () -> loadTasks(list, filter, term, limit + PAGE, back));
        });
    }

    private void taskDetails(JSONObject row, Runnable back) {
        LinearLayout body = a.page(s(row, "title"), "Tasks", back, false);
        LinearLayout card = a.card(body);
        boolean done = n(row, "completed") == 1;
        a.pair(card, "Task status", a.t(done ? "Completed" : "Open"), true);
        detail(card, "Owner", s(row, "owner"));
        detail(card, "Due date", dayText(n(row, "due")));
        detail(card, "Linked deal", s(row, "deal_title"));
        detail(card, "Notes", s(row, "notes"));
        Runnable refresh = () -> a.run(() -> a.db.one(
                "SELECT t.*,COALESCE(d.title,'') deal_title FROM crm_tasks t LEFT JOIN crm_deals d ON d.id=t.deal WHERE t.id=?", s(row, "id")),
                saved -> taskDetails(saved, back));
        a.buttons(body, done ? "Reopen Task" : "Complete Task",
                () -> a.run(() -> { db().completeTask(s(row, "id"), !done); return true; }, saved -> refresh.run()),
                "Edit Task", () -> taskForm(row, refresh));
    }

    private void taskForm(JSONObject row, Runnable back) {
        boolean create = row.length() == 0;
        LinearLayout body = a.page(create ? "Add Task" : "Edit Task", "Sales CRM", back, false);
        LinearLayout card = a.card(body);
        EditText title = field(card, row, "title", "Task name", TEXT_INPUT);
        EditText owner = field(card, row, "owner", "Owner", TEXT_INPUT);
        String[] deal = {s(row, "deal")};
        link(card, "Linked deal", s(row, "deal_title"), deal, term -> db().dealOptions(term));
        EditText due = dateField(card, "Due date", n(row, "due"));
        EditText notes = field(card, row, "notes", "Notes", TEXT_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        a.full(body, "Save", true, () -> {
            long when = date(value(due));
            if (when < 0) return;
            JSONObject record = obj("id", create ? Store.id() : s(row, "id"), "title", value(title), "owner", value(owner),
                    "deal", deal[0].isEmpty() ? null : deal[0], "due", when, "notes", value(notes),
                    "completed", n(row, "completed"), "updated", Store.now());
            a.run(() -> { db().saveTask(record, create); return true; }, saved -> back.run());
        });
    }

    private void pipeline(String initialOwner, Runnable home) {
        LinearLayout body = a.page("Pipeline Report", "Sales CRM", home, false);
        String[] owner = {initialOwner};
        String[] period = {"All dates"};
        long[] since = {0};
        LinearLayout list = a.column();
        Runnable refresh = () -> loadPipeline(list, owner[0], since[0]);
        var pickOwner = a.button(owner[0].isEmpty() ? "All owners" : owner[0], false, () -> {});
        pickOwner.setOnClickListener(view -> a.run(() -> db().owners(), rows -> {
            List<String> names = new ArrayList<>();
            names.add("All owners");
            for (JSONObject row : rows) names.add(s(row, "owner"));
            a.choose("Owner", names.toArray(new String[0]), selected -> {
                owner[0] = selected == 0 ? "" : names.get(selected);
                pickOwner.setText(a.t(names.get(selected)));
                refresh.run();
            });
        }));
        body.addView(pickOwner);
        select(body, "Last updated", new String[]{"All dates", "Last 30 days", "Last 90 days"}, period, next -> {
            since[0] = next.equals("Last 30 days") ? Dates.day(-29) : next.equals("Last 90 days") ? Dates.day(-89) : 0;
            refresh.run();
        });
        a.full(body, "Export CSV", false, () -> a.run(() -> {
            List<List<String>> csv = new ArrayList<>();
            csv.add(Arrays.asList("Stage", "Currency", "Deals", "Value", "Owner", "Last updated"));
            for (JSONObject row : db().pipeline(owner[0], since[0])) csv.add(Arrays.asList(s(row, "stage"),
                    s(row, "currency"), Long.toString(n(row, "deals")), Money.decimal(n(row, "value")), owner[0], period[0]));
            return Interchange.csv(csv);
        }, csv -> a.admin.writeText("marketdesk-pipeline.csv", csv)));
        body.addView(list);
        refresh.run();
    }

    private void loadPipeline(LinearLayout list, String owner, long since) {
        a.run(() -> db().pipeline(owner, since), rows -> {
            list.removeAllViews();
            if (rows.isEmpty()) {
                a.empty(list, "chart", "No deals for this report", "Add deals or change your filters.");
                return;
            }
            long total = 0;
            for (JSONObject row : rows) total += n(row, "deals");
            for (String stage : CrmStore.STAGES) {
                long count = 0;
                LinearLayout card = a.card(list);
                for (JSONObject row : rows) if (s(row, "stage").equals(stage)) count += n(row, "deals");
                a.pair(card, stage, Long.toString(count), true);
                LinearProgressIndicator progress = new LinearProgressIndicator(a);
                progress.setMax(100);
                progress.setIndicatorColor(stage.equals("Won") ? EMERALD : stage.equals("Lost") ? MUTED : GREEN);
                progress.setTrackColor(RAISED);
                progress.setProgressCompat((int) (count * 100 / total), false);
                card.addView(progress, new LinearLayout.LayoutParams(-1, a.dp(7)));
                a.space(card, 9);
                for (JSONObject row : rows) if (s(row, "stage").equals(stage))
                    a.pair(card, s(row, "currency"), Money.format(n(row, "value"), s(row, "currency")), false);
            }
        });
    }

    private void link(LinearLayout card, String label, String initial, String[] id, Function<String, List<JSONObject>> lookup) {
        card.addView(a.caption(a.t(label)));
        var button = a.button(initial.isEmpty() ? "Choose Record" : initial, false, () -> {});
        card.addView(button);
        a.space(card, 6);
        button.setOnClickListener(view -> {
            LinearLayout form = a.column();
            EditText search = a.field(form, "Search", "", TEXT_INPUT);
            LinearLayout matches = a.column();
            form.addView(matches);
            JSONObject[] picked = {null};
            var indicator = a.text("", 15, GREEN, true);
            form.addView(indicator, 0);
            Consumer<JSONObject> choose = row -> {
                picked[0] = row;
                indicator.setText(s(row, "label"));
            };
            a.full(form, "Clear Link", false, () -> choose.accept(obj("label", a.t("No linked record"))));
            refreshLookup(matches, "", lookup, choose);
            a.search(search, term -> refreshLookup(matches, term, lookup, choose));
            a.form(label, form, "Done", dialog -> {
                if (picked[0] != null) {
                    id[0] = s(picked[0], "id");
                    button.setText(id[0].isEmpty() ? a.t("Choose Record") : s(picked[0], "label"));
                }
                dialog.dismiss();
            });
        });
    }

    private void refreshLookup(LinearLayout target, String term, Function<String, List<JSONObject>> lookup, Consumer<JSONObject> choose) {
        a.run(() -> lookup.apply(term), rows -> {
            target.removeAllViews();
            for (JSONObject row : rows) a.entry(target, "people", s(row, "label"), s(row, "detail"), () -> choose.accept(row));
        });
    }

    private void select(LinearLayout card, String label, String[] options, String[] value) {
        select(card, label, options, value, selected -> {});
    }

    private void select(LinearLayout card, String label, String[] options, String[] value, Consumer<String> change) {
        card.addView(a.caption(a.t(label)));
        var button = a.button(value[0], false, () -> {});
        button.setOnClickListener(view -> a.choose(label, options, selected -> {
            value[0] = options[selected];
            button.setText(a.t(value[0]));
            change.accept(value[0]);
        }));
        card.addView(button);
        a.space(card, 7);
    }

    private EditText field(LinearLayout card, JSONObject row, String key, String label, int type) {
        return a.field(card, label, s(row, key), type);
    }

    private EditText dateField(LinearLayout card, String label, long when) {
        return a.field(card, a.t(label) + " (YYYY-MM-DD)", when == 0 ? "" : Dates.format(when, "yyyy-MM-dd"), TEXT_INPUT);
    }

    private long date(String input) {
        if (input.isEmpty()) return 0;
        try { return Dates.parse(input); }
        catch (IllegalArgumentException error) { a.inform("Enter a date in YYYY-MM-DD format."); return -1; }
    }

    private long currencyValue(String input) {
        try {
            return Money.parse(input);
        } catch (IllegalArgumentException | ArithmeticException error) {
            a.inform("Enter a valid deal value.");
            return -1;
        }
    }

    private String dayText(long day) { return day > 0 ? Dates.format(day, "dd MMM yyyy") : ""; }

    private String money(JSONObject row) { return Money.format(n(row, "amount"), s(row, "currency")); }

    private void detail(LinearLayout card, String name, String content) {
        if (!content.isEmpty()) a.pair(card, name, content, false);
    }

    private static String join(String... parts) {
        return android.text.TextUtils.join("  ·  ", Arrays.stream(parts).filter(part -> !part.isEmpty()).toArray(String[]::new));
    }
}
