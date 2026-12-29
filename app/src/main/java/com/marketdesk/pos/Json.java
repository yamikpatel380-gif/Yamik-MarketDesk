package com.marketdesk.pos;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.util.ArrayList;
import java.util.List;

final class Json {
    static JSONObject obj(Object... fields) {
        JSONObject result = new JSONObject();
        for (int i = 0; i < fields.length; i += 2) put(result, (String) fields[i], fields[i + 1]);
        return result;
    }

    static void put(JSONObject result, String key, Object value) {
        try { result.put(key, value == null ? JSONObject.NULL : value); }
        catch (JSONException e) { throw new IllegalArgumentException(e); }
    }

    static JSONObject read(String data) {
        try { return new JSONObject(data); }
        catch (JSONException e) { throw new IllegalArgumentException("Invalid data.", e); }
    }

    static JSONArray array(JSONObject row, String key) {
        JSONArray array = row.optJSONArray(key);
        return array == null ? new JSONArray() : array;
    }

    static JSONObject child(JSONObject row, String key) {
        JSONObject child = row.optJSONObject(key);
        return child == null ? obj() : child;
    }

    static List<JSONObject> rows(JSONArray array) {
        List<JSONObject> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject row = array.optJSONObject(i);
            if (row == null) throw new IllegalArgumentException("Invalid record.");
            result.add(row);
        }
        return result;
    }

    static String s(JSONObject row, String key) { return row.isNull(key) ? "" : row.optString(key, ""); }
    static long n(JSONObject row, String key) { return row.optLong(key); }
}
