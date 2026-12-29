package com.marketdesk.pos;

import android.graphics.Bitmap;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class Catalog {
    private final MainActivity a;
    private String inventorySearch = "", category = "";
    private int sort = 0;
    private boolean grid = true, archived;
    private static final int PAGE = 50;

    Catalog(MainActivity activity) { a = activity; }

    private record ProductCard(JSONObject item, Bitmap photo) {}

    private List<ProductCard> products(String search, String category, int sort, boolean archived, int limit) {
        String order = switch (sort) { case 1 -> "price ASC"; case 2 -> "price DESC"; case 3 -> "stock ASC"; default -> "name COLLATE NOCASE"; };
        List<ProductCard> result = new ArrayList<>();
        for (JSONObject p : a.db.query("SELECT p.* FROM products p WHERE archived=? AND (?='' OR category=?) "
                        + "AND (instr(lower(name),lower(?))>0 OR instr(lower(COALESCE(barcode,'')),lower(?))>0 "
                        + "OR EXISTS (SELECT 1 FROM alternate_barcodes b WHERE b.product=p.id AND instr(lower(b.barcode),lower(?))>0)) ORDER BY "
                        + order + ",id LIMIT ?", archived ? 1 : 0, category, category, search, search, search, limit)) {
            result.add(new ProductCard(p, Photo.thumbnail(s(read(s(p, "data")), "photo"))));
        }
        return result;
    }

    void inventory() {
        LinearLayout body = a.page("Inventory", "CATALOG", null, true);
        a.buttons(body, "Add Product", () -> editProduct(obj(), "", () -> a.go(2), null),
                "Manage inventory", this::inventoryMenu);
        a.full(body, "Link Existing Barcode", false, () -> linkExistingBarcode(this::inventory));
        a.space(body, 9);
        EditText search = a.field(body, "Search name or barcode", inventorySearch, TEXT_INPUT);
        a.buttons(body, category.isEmpty() ? "All categories" : category, () -> {
            a.run(() -> a.db.query("SELECT name FROM categories ORDER BY name COLLATE NOCASE"), records -> {
                List<String> options = new ArrayList<>();
                options.add("All categories");
                for (JSONObject row : records) options.add(s(row, "name"));
                a.choose("Category", options.toArray(new String[0]), n -> { category = n == 0 ? "" : options.get(n); inventory(); });
            });
        }, grid ? "List view" : "Grid view", () -> { grid = !grid; inventory(); });
        a.space(body, 9);
        LinearLayout list = a.column();
        body.addView(list);
        loadInventory(list, PAGE);
        a.search(search, newValue -> { inventorySearch = newValue; loadInventory(list, PAGE); });
    }

    private void loadInventory(LinearLayout list, int limit) {
        String search = inventorySearch;
        a.run(() -> products(search, category, sort, archived, limit + 1), result -> {
            if (!search.equals(inventorySearch)) return;
            list.removeAllViews();
            if (result.isEmpty()) {
                a.empty(list, "box", "No products found", "Add a product or change the search filters.");
                return;
            }
            int columns = a.wide() ? 3 : 2;
            LinearLayout row = null;
            for (int i = 0; i < Math.min(limit, result.size()); i++) {
                ProductCard product = result.get(i);
                if (grid) {
                    if (i % columns == 0) {
                        row = a.row();
                        row.setGravity(android.view.Gravity.TOP);
                        list.addView(row);
                    } else a.gap(row, 9);
                    productTile(row, product, true, () -> productDetail(s(product.item(), "id")));
                } else productTile(list, product, false, () -> productDetail(s(product.item(), "id")));
            }
            if (grid) for (int i = Math.min(limit, result.size()) % columns; i > 0 && i < columns; i++) {
                a.gap(row, 9);
                a.expand(row, new android.view.View(a));
            }
            if (result.size() > limit) a.full(list, "Show more", false, () -> loadInventory(list, limit + PAGE));
        });
    }

    private void inventoryMenu() {
        a.choose("Manage inventory", new String[]{"Sort products", archived ? "Show active products" : "Show archived products",
                "Adjustment history", "Export inventory CSV", "Import inventory CSV"}, which -> {
            switch (which) {
                case 0 -> a.choose("Sort products", new String[]{"Name", "Price low to high", "Price high to low", "Lowest stock"}, index -> {
                    sort = index; inventory();
                });
                case 1 -> { archived = !archived; inventory(); }
                case 2 -> adjustments("", () -> a.go(2));
                case 3 -> a.run(() -> Interchange.products(a.db.query("SELECT * FROM products WHERE archived=0 ORDER BY name")),
                        csv -> a.admin.writeText("marketdesk-inventory.csv", csv));
                case 4 -> a.selectFile("*/*", uri -> a.confirm("Import inventory", "Add products from this CSV? Duplicate barcodes will cancel the import.",
                        "Import", () -> a.run(() -> {
                            try (InputStream input = a.getContentResolver().openInputStream(uri)) {
                                List<JSONObject> imported = Interchange.products(input);
                                a.db.importProducts(imported);
                                return imported.size();
                            }
                        }, count -> { a.inform(count + " products imported."); inventory(); })));
                default -> { }
            }
        });
    }

    private void productTile(LinearLayout parent, ProductCard record, boolean grid, Runnable click) {
        JSONObject item = record.item();
        LinearLayout tile = a.card(parent);
        String name = s(item, "name");
        ImageView image = a.picture(record.photo(), name, true);
        if (record.photo() == null) {
            image.setImageResource(com.marketdesk.pos.R.drawable.ic_marketdesk);
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        }
        LinearLayout info = a.column();
        if (grid) {
            tile.addView(image, new LinearLayout.LayoutParams(-1, a.dp(a.wide() ? 140 : 98)));
            a.space(tile, 10);
            tile.addView(info);
        } else {
            LinearLayout horizontal = a.row();
            horizontal.addView(image, new LinearLayout.LayoutParams(a.dp(64), a.dp(64)));
            a.gap(horizontal, 12);
            a.expand(horizontal, info);
            tile.addView(horizontal);
        }
        info.addView(a.text(name, 16, TEXT, true));
        a.space(info, 4);
        info.addView(a.text(s(item, "category"), 12, MUTED, false));
        if (!item.isNull("barcode")) {
            a.space(info, 3);
            var barcode = a.mono(s(item, "barcode"), 10, MUTED);
            barcode.setMaxLines(1);
            barcode.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(barcode);
        }
        a.space(info, 8);
        info.addView(a.text(a.money(n(item, "price")), 17, GREEN, true));
        a.space(info, 4);
        info.addView(a.text(status(item), 12, statusColor(item), true));
        String expiry = s(read(s(item, "data")), "expiry");
        if (!expiry.isEmpty() && Dates.parse(expiry) < Dates.day(31)) {
            a.space(info, 4);
            info.addView(a.text(a.t(Dates.parse(expiry) < Dates.day(0) ? "Expired" : "Expiring soon") + " · " + expiry, 11, WARN, true));
        }
        tile.setOnClickListener(v -> click.run());
        tile.setFocusable(true);
    }

    private String stockLabel(JSONObject item) {
        if (n(item, "archived") == 1) return a.t("Archived");
        if (n(item, "stock") == 0) return a.t("Out of stock");
        if (n(item, "stock") <= n(item, "threshold")) return a.t("Low stock");
        return a.t("In stock");
    }

    private String status(JSONObject item) {
        return stockLabel(item) + " · " + n(item, "stock");
    }

    private int statusColor(JSONObject item) {
        return n(item, "stock") == 0 ? RED : n(item, "stock") <= n(item, "threshold") ? WARN : EMERALD;
    }

    void productDetail(String id) { productDetail(id, () -> a.go(2)); }

    void productDetail(String id, Runnable back) {
        LinearLayout body = a.page("Product details", "INVENTORY", back, false);
        a.run(() -> {
            JSONObject p = a.db.product(id);
            return new ProductCard(p, Photo.thumbnail(s(read(s(p, "data")), "photo")));
        }, product -> {
            JSONObject p = product.item(), data = read(s(p, "data"));
            productTile(body, product, false, () -> editProduct(p, "", () -> productDetail(id, back), null));
            LinearLayout details = a.card(body);
            a.pair(details, "Purchase price", a.money(n(p, "cost")), false);
            a.pair(details, "Tax", Money.decimal(n(p, "tax")) + "%", false);
            a.pair(details, "Unit type", s(data, "unit"), false);
            a.pair(details, "Low-stock threshold", "" + n(p, "threshold"), false);
            if (!s(data, "manufactured").isEmpty()) a.pair(details, "Manufacturing date", s(data, "manufactured"), false);
            if (!s(data, "expiry").isEmpty()) a.pair(details, "Expiry date", s(data, "expiry"), false);
            if (!s(data, "description").isEmpty()) details.addView(a.text(s(data, "description"), 14, MUTED, false));
            a.buttons(body, "Edit Product", () -> editProduct(p, "", () -> productDetail(id, back), null),
                    "Adjust stock", () -> adjust(p, back));
            a.buttons(body, "Product Barcodes", () -> productBarcodes(id, () -> productDetail(id, back)),
                    "Barcode labels", () -> a.admin.labels(p, () -> productDetail(id, back)));
            a.full(body, "Adjustment history", false, () -> adjustments(id, () -> productDetail(id, back)));
            boolean isArchived = n(p, "archived") != 0;
            String action = isArchived ? "Restore product" : "Archive product";
            a.full(body, action, false, () -> a.confirm(action,
                    isArchived ? "Make this product available for sales again?" : "Hide this product from active inventory and new sales?",
                    action, () -> a.run(() -> { a.db.update("products", id, obj("archived", isArchived ? 0 : 1)); return true; },
                            ok -> back.run())));
        });
    }

    private void adjust(JSONObject p, Runnable back) {
        a.choose("Adjust stock", new String[]{"Increase stock", "Decrease stock"}, direction -> {
            LinearLayout form = a.column();
            EditText quantity = a.field(form, "Quantity", "", INTEGER);
            EditText reason = a.field(form, "Reason", "", TEXT_INPUT);
            a.form("Adjust stock", form, "Save", dialog -> {
                long amount = Long.parseLong(MainActivity.value(quantity));
                if (amount <= 0 || MainActivity.value(reason).isEmpty()) { a.inform("Enter a quantity and reason."); return; }
                String note = MainActivity.value(reason), id = s(p, "id");
                dialog.dismiss();
                a.run(() -> { a.db.adjust(id, direction == 0 ? amount : -amount, note); return true; }, ok -> productDetail(id, back));
            });
        });
    }

    void adjustments(String product, Runnable back) {
        LinearLayout body = a.page("Adjustment history", "INVENTORY", back, false);
        adjustmentRows(body, product, 50);
    }

    private void adjustmentRows(LinearLayout body, String product, int limit) {
        a.run(() -> a.db.query("SELECT * FROM adjustments WHERE (?='' OR product=?) ORDER BY time DESC LIMIT ?", product, product, limit + 1), data -> {
            body.removeAllViews();
            if (data.isEmpty()) a.empty(body, "box", "No adjustments", "Stock changes will appear here.");
            for (JSONObject row : data.subList(0, Math.min(limit, data.size()))) {
                LinearLayout card = a.card(body);
                long delta = n(row, "change_amount");
                a.pair(card, s(row, "name"), (delta > 0 ? "+" : "") + delta, true);
                a.pair(card, s(row, "reason"), "Stock " + n(row, "balance"), false);
                card.addView(a.text(Dates.format(n(row, "time"), "dd MMM yyyy, HH:mm"), 12, MUTED, false));
            }
            if (data.size() > limit) a.full(body, "Show more", false, () -> adjustmentRows(body, product, limit + 50));
        });
    }

    void editProduct(JSONObject p, String barcodeValue, Runnable back, Consumer<JSONObject> saved) {
        boolean adding = p.length() == 0;
        JSONObject data = adding ? obj() : read(s(p, "data"));
        LinearLayout body = a.page(adding ? "Add Product" : "Edit Product", "INVENTORY", back, false);
        ImageField photo = imageField(body, s(data, "photo"), "Product photo");
        LinearLayout fields = a.card(body);
        EditText name = a.field(fields, "Product name", s(p, "name"), TEXT_INPUT);
        EditText category = a.field(fields, "Category", s(p, "category"), TEXT_INPUT);
        EditText cost = a.field(fields, "Purchase price", adding ? "" : Money.decimal(n(p, "cost")), DECIMAL);
        EditText price = a.field(fields, "Selling price", adding ? "" : Money.decimal(n(p, "price")), DECIMAL);
        EditText stock = a.field(fields, "Available stock", adding ? "0" : "" + n(p, "stock"), INTEGER);
        EditText unit = a.field(fields, "Unit type", data.optString("unit", "each"), TEXT_INPUT);
        EditText barcode = a.field(fields, "Barcode number", adding ? barcodeValue : p.isNull("barcode") ? "" : s(p, "barcode"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        barcode.setMaxLines(4);
        fields.addView(a.text(a.t("Use the barcode printed on the product package."), 13, MUTED, false));
        a.buttons(fields, "Scan Barcode", () -> a.launchCamera(true, result -> barcode.setText(result.getStringExtra("code"))),
                "Generate barcode", () -> a.run(a.db::newBarcode, barcode::setText));
        a.space(fields, 10);
        EditText manufactured = a.field(fields, "Manufacturing date (YYYY-MM-DD)", s(data, "manufactured"), InputType.TYPE_CLASS_DATETIME);
        EditText expiry = a.field(fields, "Expiry date (YYYY-MM-DD)", s(data, "expiry"), InputType.TYPE_CLASS_DATETIME);
        EditText tax = a.field(fields, "Tax percentage", Money.decimal(n(p, "tax")), DECIMAL);
        EditText threshold = a.field(fields, "Low-stock threshold", adding ? "5" : "" + n(p, "threshold"), INTEGER);
        EditText description = a.field(fields, "Product description", s(data, "description"), TEXT_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        MaterialSwitch loyalty = switchControl(fields, "Eligible for loyalty discount", child(data, "options").optBoolean("loyalty", true));
        String id = adding ? Store.id() : s(p, "id");
        a.full(body, "Save product", true, () -> {
            try {
                String start = Dates.optional(MainActivity.value(manufactured)), end = Dates.optional(MainActivity.value(expiry));
                if (!start.isEmpty() && !end.isEmpty() && start.compareTo(end) > 0) throw new IllegalArgumentException("Expiry must follow manufacturing.");
                if (MainActivity.value(name).isEmpty() || MainActivity.value(price).isEmpty() || MainActivity.value(cost).isEmpty())
                    throw new IllegalArgumentException("Enter a product name, purchase price and selling price.");
                JSONObject info = obj("photo", photo.encoded, "unit", MainActivity.value(unit), "manufactured", start, "expiry", end,
                        "description", MainActivity.value(description), "options", obj("loyalty", loyalty.isChecked()));
                JSONObject product = obj("id", id, "name", MainActivity.value(name), "category", MainActivity.value(category),
                        "barcode", MainActivity.value(barcode), "cost", Money.parse(MainActivity.value(cost)), "price", Money.parse(MainActivity.value(price)),
                        "stock", Long.parseLong(MainActivity.value(stock)), "tax", Money.parse(MainActivity.value(tax)),
                        "threshold", Long.parseLong(MainActivity.value(threshold)), "archived", n(p, "archived"), "data", info.toString());
                a.run(() -> { a.db.productSave(product, adding); return product; }, result -> {
                    a.inform("Product saved.");
                    if (saved == null) back.run(); else saved.accept(result);
                });
            } catch (NumberFormatException | ArithmeticException error) { a.inform("Check the stock, threshold and prices."); }
            catch (IllegalArgumentException error) { a.inform(error.getMessage()); }
        });
    }

    MaterialSwitch switchControl(LinearLayout body, String label, boolean value) {
        MaterialSwitch control = new MaterialSwitch(a);
        control.setText(a.t(label));
        control.setChecked(value);
        control.setMinHeight(a.dp(48));
        body.addView(control);
        return control;
    }

    final class ImageField {
        String encoded;
        ImageView image;
        ImageField(String value) { encoded = value; }
    }

    ImageField imageField(LinearLayout body, String value, String description) {
        ImageField state = new ImageField(value);
        LinearLayout block = a.card(body, DEEP, BORDER);
        state.image = a.picture(null, description, false);
        block.addView(state.image, new LinearLayout.LayoutParams(-1, a.dp(170)));
        a.space(block, 8);
        a.buttons(block, "Take Photo", () -> capture(state), "Choose from Gallery", () ->
                a.selectFile("image/*", uri -> selectPhoto(state, uri, "")));
        a.full(block, "Edit or remove photo", false, () -> {
            if (state.encoded.isEmpty()) { a.inform("Add a photo first."); return; }
            a.run(() -> Photo.full(state.encoded), bitmap -> photoReview(state, bitmap));
        });
        refreshPhoto(state);
        return state;
    }

    private void refreshPhoto(ImageField state) {
        if (state.encoded.isEmpty()) state.image.setImageResource(com.marketdesk.pos.R.drawable.ic_marketdesk);
        else a.run(() -> Photo.thumbnail(state.encoded), state.image::setImageBitmap);
    }

    private void capture(ImageField target) {
        a.launchCamera(false, result -> selectPhoto(target, result.getData(), result.getStringExtra("temporary")));
    }

    private void selectPhoto(ImageField target, Uri uri, String temporary) {
        a.run(() -> {
            try { return Photo.read(a, uri); } finally {
                if (temporary != null && !temporary.isEmpty()) new File(a.getCacheDir(), "exports/" + temporary).delete();
            }
        }, bitmap -> photoReview(target, bitmap));
    }

    private void photoReview(ImageField target, Bitmap source) {
        Bitmap[] bitmap = {source};
        LinearLayout form = a.column();
        ImageView preview = a.picture(source, "Photo preview", false);
        form.addView(preview, new LinearLayout.LayoutParams(-1, a.dp(250)));
        a.buttons(form, "Rotate", () -> { bitmap[0] = Photo.rotate(bitmap[0]); preview.setImageBitmap(bitmap[0]); },
                "Crop square", () -> { bitmap[0] = Photo.crop(bitmap[0]); preview.setImageBitmap(bitmap[0]); });
        var dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setTitle(a.t("Photo preview"))
                .setView(form).setPositiveButton(a.t("Use photo"), (d, which) -> a.run(() -> Photo.encode(bitmap[0]), encoded -> {
                    target.encoded = encoded; refreshPhoto(target);
                })).setNegativeButton(a.t("Retake"), (d, which) -> capture(target))
                .setNeutralButton(a.t("Remove"), (d, which) -> { target.encoded = ""; refreshPhoto(target); }).create();
        a.shown(dialog);
    }

    void linkExistingBarcode(Runnable back) {
        linkBarcodeScreen(obj(), back, id -> productBarcodes(id, back));
    }

    private void linkBarcodeScreen(JSONObject product, Runnable back, Consumer<String> done) {
        LinearLayout body = a.page("Link Existing Barcode", "INVENTORY", back, false);
        LinearLayout card = a.card(body, 0xff152417, BORDER);
        String id = s(product, "id");
        if (!id.isEmpty()) {
            card.addView(a.text(s(product, "name"), 20, TEXT, true));
            a.space(card, 8);
        }
        card.addView(a.text(a.t("Use the barcode printed on the product package."), 14, TEXT, false));
        a.space(card, 12);
        EditText barcode = a.field(card, "Barcode number", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        barcode.setMaxLines(4);
        a.full(card, "Scan Barcode", false,
                () -> a.launchCamera(true, result -> barcode.setText(result.getStringExtra("code"))));
        a.full(body, id.isEmpty() ? "Choose Product" : "Save Barcode", true, () -> {
            String code = MainActivity.value(barcode);
            if (code.isEmpty() || code.length() > ProductCode.MAX_LENGTH) {
                a.inform(code.isEmpty() ? "Enter a barcode number." : ProductCode.TOO_LONG);
                return;
            }
            if (!id.isEmpty()) {
                saveLinkedBarcode(id, code, linked -> done.accept(s(linked, "id")));
                return;
            }
            a.run(() -> a.db.barcodeOwner(code), owner -> {
                if (owner.length() > 0) {
                    a.inform(a.t("Barcode is already linked to") + " " + s(owner, "name"));
                    done.accept(s(owner, "id"));
                } else {
                    chooseProductForBarcode(code, linked -> done.accept(s(linked, "id")),
                            () -> linkBarcodeScreen(product, back, done));
                }
            });
        });
    }

    void chooseProductForBarcode(String code, Consumer<JSONObject> done, Runnable back) {
        pickProduct("Choose Product", "INVENTORY", code, selected -> {
            String name = s(selected, "name");
            a.confirm("Link Existing Barcode", a.t("Link barcode to") + " " + name + "?\n" + code,
                    "Save Barcode", () -> saveLinkedBarcode(s(selected, "id"), code, done));
        }, back);
    }

    private void saveLinkedBarcode(String product, String code, Consumer<JSONObject> done) {
        a.run(() -> {
            boolean added = a.db.linkBarcode(product, code);
            return obj("added", added, "product", a.db.product(product));
        }, result -> {
            a.inform(result.optBoolean("added") ? "Barcode linked." : "This barcode is already linked to this product.");
            done.accept(child(result, "product"));
        });
    }

    private record ProductBarcodes(JSONObject product, List<JSONObject> alternates) {}

    private void productBarcodes(String id, Runnable back) {
        LinearLayout body = a.page("Product Barcodes", "INVENTORY", back, false);
        Runnable refresh = () -> productBarcodes(id, back);
        a.run(() -> new ProductBarcodes(a.db.product(id), a.db.alternateBarcodes(id)), state -> {
            JSONObject product = state.product();
            body.addView(a.text(s(product, "name"), 22, TEXT, true));
            a.space(body, 10);
            if (n(product, "archived") == 0) a.full(body, "Link Existing Barcode", true,
                    () -> linkBarcodeScreen(product, refresh, ignored -> refresh.run()));
            else a.entry(body, "box", "Archived", "", () -> productDetail(id, back));
            a.space(body, 10);
            if (s(product, "barcode").isEmpty() && state.alternates().isEmpty()) {
                a.empty(body, "scan", "No barcodes linked", "Scan the packaging or enter its number to link a barcode.");
            }
            if (!s(product, "barcode").isEmpty()) barcodeTile(body, id, s(product, "barcode"), true, refresh);
            for (JSONObject row : state.alternates()) barcodeTile(body, id, s(row, "barcode"), false, refresh);
        });
    }

    private void barcodeTile(LinearLayout body, String id, String code, boolean primary, Runnable refresh) {
        LinearLayout item = a.card(body);
        item.addView(a.caption(a.t(primary ? "Primary Barcode" : "Alternate Barcode")));
        a.space(item, 8);
        item.addView(a.mono(code, 16, TEXT));
        a.full(item, "Remove Barcode", false, () -> a.confirm("Remove Barcode", "Remove this barcode from the product?",
                "Remove", () -> a.run(() -> {
                    a.db.removeBarcode(id, code);
                    return true;
                }, removed -> refresh.run())));
    }

    void pickProduct(Consumer<JSONObject> select, Runnable back) {
        pickProduct("Find products", "BILLING", "", select, back);
    }

    private void pickProduct(String title, String eyebrow, String barcode, Consumer<JSONObject> select, Runnable back) {
        LinearLayout body = a.page(title, eyebrow, back, false);
        if (!barcode.isEmpty()) {
            LinearLayout code = a.card(body, 0xff152417, BORDER);
            code.addView(a.caption(a.t("Barcode number")));
            a.space(code, 7);
            code.addView(a.mono(barcode, 16, GREEN));
        }
        EditText search = a.field(body, "Search name or barcode", "", TEXT_INPUT);
        LinearLayout list = a.column();
        body.addView(list);
        productOptions(list, "", select, PAGE);
        a.search(search, value -> productOptions(list, value, select, PAGE));
    }

    private void productOptions(LinearLayout list, String search, Consumer<JSONObject> pick, int limit) {
        a.run(() -> products(search, "", 0, false, limit + 1), found -> {
            list.removeAllViews();
            if (found.isEmpty()) a.empty(list, "box", "No products found", "Add products in Inventory.");
            for (ProductCard row : found.subList(0, Math.min(limit, found.size()))) productTile(list, row, false, () -> pick.accept(row.item()));
            if (found.size() > limit) a.full(list, "Show more", false, () -> productOptions(list, search, pick, limit + PAGE));
        });
    }

    void newCustomer(Runnable back) { editCustomer(obj(), back, null); }

    void customers() {
        LinearLayout body = a.page("Customers", "CUSTOMER DIRECTORY", null, true);
        a.full(body, "Add Customer", true, () -> editCustomer(obj(), () -> a.go(3), null));
        a.full(body, "Create Customer Card", false, () -> new Membership(a).choose(() -> a.go(3), null));
        a.space(body, 9);
        customerList(body, "", false, id -> customerDetail(id), () -> a.go(3));
    }

    void selectCustomer(Consumer<String> pick, Runnable back) {
        LinearLayout body = a.page("Select customer", "CUSTOMERS", back, false);
        customerList(body, "", true, pick, back);
    }

    private void customerList(LinearLayout body, String query, boolean picking, Consumer<String> pick, Runnable back) {
        EditText search = a.field(body, "Search name, mobile or Customer Card", query, TEXT_INPUT);
        LinearLayout list = a.column();
        body.addView(list);
        loadCustomers(list, query, picking, pick, PAGE);
        a.search(search, text -> loadCustomers(list, text, picking, pick, PAGE));
    }

    private void loadCustomers(LinearLayout list, String query, boolean picking, Consumer<String> pick, int limit) {
        a.run(() -> a.db.query("SELECT c.*, (SELECT COUNT(*) FROM sales s WHERE s.customer=c.id AND s.refunded=0) visits "
                + "FROM customers c WHERE instr(lower(name),lower(?))>0 OR instr(phone,?)>0 "
                + "OR instr(lower(COALESCE(membership,'')),lower(?))>0 ORDER BY name COLLATE NOCASE LIMIT ?", query, query, query, limit + 1), customers -> {
            list.removeAllViews();
            if (customers.isEmpty()) a.empty(list, "people", "No customers found", "Add a customer with their permission.");
            for (JSONObject c : customers.subList(0, Math.min(limit, customers.size())))
                a.entry(list, "people", s(c, "name"), picking ? s(c, "phone") : n(c, "visits") + " " + a.t("completed purchases"),
                        () -> pick.accept(s(c, "id")));
            if (customers.size() > limit) a.full(list, "Show more", false, () -> loadCustomers(list, query, picking, pick, limit + PAGE));
        });
    }

    void editCustomer(JSONObject customer, Runnable back, Consumer<String> saved) {
        boolean fresh = customer.length() == 0;
        LinearLayout body = a.page(fresh ? "Add Customer" : "Edit customer", "CUSTOMERS", back, false);
        LinearLayout fields = a.card(body);
        EditText phone = a.field(fields, saved == null ? "Mobile number (optional)" : "Mobile number", s(customer, "phone"), PHONE);
        EditText name = a.field(fields, "Customer name", s(customer, "name"), TEXT_INPUT);
        EditText email = a.field(fields, "Email (optional)", s(customer, "email"), TEXT_INPUT);
        EditText address = a.field(fields, "Address (optional)", s(customer, "address"), TEXT_INPUT);
        String[] matchedId = {s(customer, "id")};
        if (fresh && saved != null) {
            Consumer<Boolean> match = explicit -> {
                String value = MainActivity.value(phone);
                a.run(() -> a.db.customerByMobile(value), existing -> {
                    if (!value.equals(MainActivity.value(phone))) return;
                    matchedId[0] = s(existing, "id");
                    if (existing.length() == 0) {
                        if (explicit) a.inform("No customer found for that mobile number.");
                        return;
                    }
                    name.setText(s(existing, "name"));
                    email.setText(s(existing, "email"));
                    address.setText(s(existing, "address"));
                });
            };
            a.full(fields, "Find by mobile", false, () -> match.accept(true));
            phone.setOnFocusChangeListener((view, focused) -> {
                if (!focused && MainActivity.value(phone).replaceAll("[^0-9]", "").length() >= 7) match.accept(false);
            });
        }
        MaterialSwitch consent = switchControl(fields, "Customer agrees to save their information", !fresh);
        a.full(body, "Save customer", true, () -> {
            String label = MainActivity.value(name), mobile = MainActivity.value(phone);
            if (label.isEmpty() || label.length() > 100 || !consent.isChecked()) { a.inform("Enter a customer name and confirm consent."); return; }
            if (!mobile.isEmpty() && !mobile.matches("\\+?[0-9 ()-]{7,24}")) { a.inform("Check the mobile number."); return; }
            if (saved != null && mobile.replaceAll("[^0-9]", "").length() < 7) { a.inform("Enter a mobile number."); return; }
            String id = fresh ? Store.id() : s(customer, "id");
            JSONObject profile = obj("name", label, "phone", mobile, "email", MainActivity.value(email),
                    "address", MainActivity.value(address));
            String matched = matchedId[0];
            a.run(() -> a.db.transaction(() -> {
                JSONObject existing = fresh ? a.db.customerByMobile(mobile) : obj();
                if (existing.length() > 0) {
                    String existingId = s(existing, "id");
                    if (existingId.equals(matched)) a.db.update("customers", existingId, profile);
                    return existingId;
                }
                if (fresh) {
                    put(profile, "id", id);
                    a.db.insert("customers", profile);
                } else a.db.update("customers", id, profile);
                return id;
            }), value -> { if (saved != null) saved.accept(value); else if (fresh) back.run(); else customerDetail(value); });
        });
    }

    private record CustomerInfo(JSONObject customer, JSONObject profile, JSONObject card, long rewardPurchases) {}

    void customerDetail(String id) {
        LinearLayout body = a.page("Customer profile", "CUSTOMERS", () -> a.go(3), false);
        a.run(() -> new CustomerInfo(a.db.customer(id), a.db.one("SELECT COUNT(*) visits, COALESCE(SUM(CASE WHEN currency=? THEN total ELSE 0 END),0) spent,"
                + " MAX(time) last FROM sales WHERE customer=? AND refunded=0", a.currency(), id), a.db.customerCard(id), a.db.rewardPurchases(id)), info -> {
            JSONObject customer = info.customer(), profile = info.profile(), card = info.card();
            LinearLayout hero = a.card(body, 0xff152417, BORDER);
            hero.addView(a.text(s(customer, "name"), 27, TEXT, true));
            a.space(hero, 7);
            hero.addView(a.mono(id, 11, MUTED));
            a.space(hero, 7);
            if (!s(customer, "phone").isEmpty()) hero.addView(a.text(s(customer, "phone"), 14, MUTED, false));
            a.space(hero, 13);
            long visits = n(profile, "visits");
            a.pair(hero, "Completed purchases", "" + visits, false);
            a.pair(hero, "Total spending", a.money(n(profile, "spent")), true);
            a.pair(hero, "Last visit", n(profile, "last") == 0 ? "—" : Dates.format(n(profile, "last"), "dd MMM yyyy"), false);
            LinearLayout loyalty = a.card(body);
            int required = (int) n(a.settings, "loyaltyCount");
            a.pair(loyalty, "Loyalty discount", n(a.settings, "loyalty") == 0 ? a.t("Disabled")
                    : visits >= required ? a.t("Eligible") : visits + " / " + required, true);
            var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(a);
            progress.setIndicatorColor(GREEN);
            progress.setTrackColor(RAISED);
            progress.setMax(Math.max(1, required));
            progress.setProgressCompat((int) Math.min(visits, required), true);
            loyalty.addView(progress, new LinearLayout.LayoutParams(-1, a.dp(12)));
            a.space(loyalty, 9);
            a.pair(loyalty, "Reward card", card.length() == 0 ? Math.min(info.rewardPurchases(), 15) + " / 15"
                    : n(card, "frozen") == 1 ? a.t("Frozen") : a.t("Active"), false);
            if (card.length() > 0) a.full(loyalty, "View reward card", false, () -> a.admin.rewardDetail(s(card, "id"), () -> customerDetail(id)));
            a.full(body, s(customer, "membership").isEmpty() ? "Create Customer Card" : "View Customer Card", false,
                    () -> new Membership(a).open(id, () -> customerDetail(id), null));
            a.buttons(body, "Purchase history", () -> a.register.history(id, () -> customerDetail(id)),
                    "Edit customer", () -> editCustomer(customer, () -> customerDetail(id), null));
            a.full(body, "Delete customer information", false, () -> a.admin.authorize("Delete customer information", () ->
                    a.confirm("Delete customer information", "Remove this profile, saved phone number and reward card? Sales totals and items are kept.",
                            "Delete", () -> a.run(() -> { a.db.deleteCustomer(id); return true; }, ok -> a.go(3)))));
        });
    }
}
