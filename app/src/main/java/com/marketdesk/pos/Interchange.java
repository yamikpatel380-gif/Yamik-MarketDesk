package com.marketdesk.pos;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PushbackReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static com.marketdesk.pos.Json.*;

final class Interchange {
    private static final byte[] MAGIC = {'M', 'D', 'B', 'K', 1};
    private static final int MAX_BACKUP = 96 * 1024 * 1024;

    static void backup(OutputStream output, JSONObject data, String password) throws Exception {
        byte[] salt = Secrets.random(16), iv = Secrets.random(12);
        Cipher cipher = cipher(Cipher.ENCRYPT_MODE, salt, iv, password);
        output.write(MAGIC);
        output.write(salt);
        output.write(iv);
        try (GZIPOutputStream gzip = new GZIPOutputStream(new CipherOutputStream(output, cipher))) {
            gzip.write(data.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    static JSONObject restore(InputStream input, String password) throws Exception {
        if (!java.util.Arrays.equals(MAGIC, read(input, MAGIC.length))) throw new IllegalArgumentException("Choose an encrypted MarketDesk backup.");
        byte[] salt = read(input, 16), iv = read(input, 12);
        try (CipherInputStream encrypted = new CipherInputStream(input, cipher(Cipher.DECRYPT_MODE, salt, iv, password));
             GZIPInputStream gzip = new GZIPInputStream(encrypted)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[32768];
            int size;
            while ((size = gzip.read(buffer)) != -1) {
                if (data.size() + size > MAX_BACKUP) throw new IllegalArgumentException("Backup is too large for this restore operation.");
                data.write(buffer, 0, size);
            }
            while (encrypted.read(buffer) != -1) { /* Read through the authentication tag. */ }
            return Json.read(data.toString("UTF-8"));
        }
    }

    private static byte[] read(InputStream input, int size) throws Exception {
        byte[] bytes = new byte[size];
        new java.io.DataInputStream(input).readFully(bytes);
        return bytes;
    }

    private static Cipher cipher(int mode, byte[] salt, byte[] iv, String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(Secrets.derive(password, salt), "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(MAGIC);
        return cipher;
    }

    static String csv(List<List<String>> rows) {
        StringBuilder result = new StringBuilder();
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) result.append(',');
                String field = row.get(i);
                if (field.trim().matches("(?s)^[=+@].*") || field.startsWith("\t") || field.startsWith("\r")) field = "'" + field;
                result.append('"').append(field.replace("\"", "\"\"")).append('"');
            }
            result.append("\r\n");
        }
        return result.toString();
    }

    static List<List<String>> csv(InputStream stream) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, closed = false;
        int characters = 0;
        try (PushbackReader input = new PushbackReader(new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)))) {
            int symbol;
            while ((symbol = input.read()) != -1) {
                if (++characters > 8_000_000) throw new IllegalArgumentException("CSV exceeds the import size limit.");
                if (characters == 1 && symbol == 0xfeff) continue;
                if (symbol == '"') {
                    if (quoted) {
                        int next = input.read();
                        if (next == '"') field.append('"');
                        else {
                            quoted = false;
                            closed = true;
                            if (next != -1) input.unread(next);
                        }
                    } else if (field.length() == 0 && !closed) quoted = true;
                    else throw new IllegalArgumentException("Invalid CSV quotes.");
                } else if (!quoted && (symbol == ',' || symbol == '\r' || symbol == '\n')) {
                    row.add(field.toString());
                    field.setLength(0);
                    closed = false;
                    if (symbol != ',') {
                        if (symbol == '\r') {
                            int next = input.read();
                            if (next != '\n' && next != -1) input.unread(next);
                        }
                        rows.add(row);
                        row = new ArrayList<>();
                    }
                } else {
                    if (closed) throw new IllegalArgumentException("Invalid CSV separator.");
                    field.append((char) symbol);
                }
            }
            if (quoted) throw new IllegalArgumentException("Unclosed CSV field.");
            if (field.length() > 0 || !row.isEmpty() || closed) {
                row.add(field.toString());
                rows.add(row);
            }
        }
        return rows;
    }

    static final List<String> PRODUCT_HEADER = java.util.Arrays.asList("name", "category", "barcode", "cost", "price", "stock",
            "unit", "manufactured", "expiry", "tax_percent", "threshold", "description", "loyalty");

    static String products(List<JSONObject> products) {
        List<List<String>> output = new ArrayList<>();
        output.add(PRODUCT_HEADER);
        for (JSONObject product : products) {
            JSONObject data = Json.read(s(product, "data"));
            output.add(java.util.Arrays.asList(s(product, "name"), s(product, "category"), product.isNull("barcode") ? "" : s(product, "barcode"),
                    Money.decimal(n(product, "cost")), Money.decimal(n(product, "price")), "" + n(product, "stock"),
                    s(data, "unit"), s(data, "manufactured"), s(data, "expiry"), Money.decimal(n(product, "tax")),
                    "" + n(product, "threshold"), s(data, "description"), "" + child(data, "options").optBoolean("loyalty", true)));
        }
        return csv(output);
    }

    static List<JSONObject> products(InputStream stream) throws Exception {
        List<List<String>> table = csv(stream);
        if (table.isEmpty()) throw new IllegalArgumentException("CSV is empty.");
        List<String> headers = table.get(0);
        if (!headers.containsAll(PRODUCT_HEADER)) throw new IllegalArgumentException("Use the columns from the inventory CSV export.");
        List<JSONObject> products = new ArrayList<>();
        for (int i = 1; i < table.size(); i++) {
            List<String> row = table.get(i);
            if (row.size() == 1 && row.get(0).trim().isEmpty()) continue;
            if (row.size() != headers.size()) throw new IllegalArgumentException("Incorrect column count on CSV row " + (i + 1));
            Map<String, String> f = new LinkedHashMap<>();
            for (int j = 0; j < headers.size(); j++) f.put(headers.get(j), row.get(j));
            JSONObject details = obj("unit", f.get("unit"), "manufactured", Dates.optional(f.get("manufactured")),
                    "expiry", Dates.optional(f.get("expiry")), "description", f.get("description"),
                    "options", obj("loyalty", Boolean.parseBoolean(f.get("loyalty"))));
            try {
                products.add(obj("id", Store.id(), "name", f.get("name").trim(), "barcode", f.get("barcode"),
                        "category", f.get("category"), "cost", Money.parse(f.get("cost")), "price", Money.parse(f.get("price")),
                        "stock", Long.parseLong(f.get("stock")), "tax", Money.parse(f.get("tax_percent")),
                        "threshold", Long.parseLong(f.get("threshold")), "archived", 0, "data", details.toString()));
            } catch (NumberFormatException | ArithmeticException e) {
                throw new IllegalArgumentException("Invalid amount or quantity on CSV row " + (i + 1));
            }
        }
        return products;
    }
}
