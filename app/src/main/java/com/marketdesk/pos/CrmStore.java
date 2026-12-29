package com.marketdesk.pos;

import org.json.JSONObject;

import java.util.List;

import static com.marketdesk.pos.Json.*;

final class CrmStore {
    static final String[] STAGES = {"Prospecting", "Qualified", "Proposal", "Negotiation", "Won", "Lost"};
    static final String[] LEAD_STATUS = {"New", "Contacted", "Qualified", "Disqualified"};

    record Overview(long open, long overdue, long leads) {}

    private final Store db;
    CrmStore(Store db) { this.db = db; }

    Overview overview() {
        JSONObject row = db.one("SELECT (SELECT COUNT(*) FROM crm_deals WHERE stage NOT IN ('Won','Lost')) open, "
                + "(SELECT COUNT(*) FROM crm_tasks WHERE completed=0 AND due>0 AND due<?) overdue, "
                + "(SELECT COUNT(*) FROM crm_people WHERE kind=0 AND status<>'Disqualified') leads", Dates.day(0));
        return new Overview(n(row, "open"), n(row, "overdue"), n(row, "leads"));
    }

    JSONObject businessCounts() {
        Overview counts = overview();
        return obj("open_deals", counts.open(), "active_leads", counts.leads(), "overdue_tasks", counts.overdue());
    }

    List<JSONObject> people(boolean contact, String search, int limit) {
        return db.query("SELECT * FROM crm_people WHERE kind=? AND instr(lower(name||' '||company||' '||phone||' '||email),lower(?))>0 "
                + "ORDER BY updated DESC,id LIMIT ?", contact ? 1 : 0, search, limit);
    }

    List<JSONObject> personOptions(String search) {
        return db.query("SELECT id,name label,company detail FROM crm_people WHERE instr(lower(name||' '||company),lower(?))>0 "
                + "ORDER BY name COLLATE NOCASE,id LIMIT 40", search);
    }

    List<JSONObject> dealOptions(String search) {
        return db.query("SELECT id,title label,stage detail FROM crm_deals WHERE instr(lower(title),lower(?))>0 "
                + "ORDER BY updated DESC,id LIMIT 40", search);
    }

    List<JSONObject> deals(String search, String stage, int limit) {
        return db.query("SELECT d.*,COALESCE(p.name,'') person_name FROM crm_deals d LEFT JOIN crm_people p ON p.id=d.person "
                + "WHERE (?='' OR d.stage=?) AND instr(lower(d.title||' '||d.owner||' '||COALESCE(p.name,'')),lower(?))>0 "
                + "ORDER BY d.updated DESC,d.id LIMIT ?", stage, stage, search, limit);
    }

    List<JSONObject> tasks(String search, int filter, int limit) {
        return db.query("SELECT t.*,COALESCE(d.title,'') deal_title FROM crm_tasks t LEFT JOIN crm_deals d ON d.id=t.deal "
                + "WHERE (?=2 OR t.completed=?) AND instr(lower(t.title||' '||t.owner||' '||COALESCE(d.title,'')),lower(?))>0 "
                + "ORDER BY t.completed,(t.due=0),t.due,t.updated DESC,t.id LIMIT ?", filter, filter, search, limit);
    }

    void savePerson(JSONObject person, boolean create) {
        need(s(person, "name"), "Enter a person’s name.");
        save("crm_people", person, create);
    }

    void convertLead(String id) {
        db.update("crm_people", id, obj("kind", 1, "updated", Store.now()));
    }

    void saveDeal(JSONObject deal, boolean create) {
        need(s(deal, "title"), "Enter a deal name.");
        if (n(deal, "amount") < 0) throw new IllegalArgumentException("Deal value must be zero or more.");
        save("crm_deals", deal, create);
    }

    void moveDeal(String id, String stage) {
        db.update("crm_deals", id, obj("stage", stage, "updated", Store.now()));
    }

    void saveTask(JSONObject task, boolean create) {
        need(s(task, "title"), "Enter a task name.");
        save("crm_tasks", task, create);
    }

    void completeTask(String id, boolean done) {
        db.update("crm_tasks", id, obj("completed", done ? 1 : 0, "updated", Store.now()));
    }

    List<JSONObject> owners() {
        return db.query("SELECT DISTINCT owner FROM crm_deals WHERE owner<>'' ORDER BY owner COLLATE NOCASE");
    }

    List<JSONObject> pipeline(String owner, long since) {
        return db.query("SELECT stage,currency,COUNT(*) deals,COALESCE(SUM(amount),0) value FROM crm_deals "
                + "WHERE (?='' OR owner=? COLLATE NOCASE) AND updated>=? GROUP BY stage,currency ORDER BY currency",
                owner, owner, since);
    }

    private void save(String table, JSONObject entry, boolean create) {
        if (create) db.insert(table, entry);
        else db.update(table, s(entry, "id"), entry);
    }

    private static void need(String value, String message) {
        if (value.isEmpty()) throw new IllegalArgumentException(message);
    }
}
