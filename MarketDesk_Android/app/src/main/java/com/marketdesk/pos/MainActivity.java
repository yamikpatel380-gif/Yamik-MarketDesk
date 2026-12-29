package com.marketdesk.pos;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static com.marketdesk.pos.Json.*;

public final class MainActivity extends AppCompatActivity {
    static final int BG = 0xff050706, DEEP = 0xff0b100d, CARD = 0xff111612, RAISED = 0xff172019,
            GREEN = 0xffb4fa55, EMERALD = 0xff10b981, TEXT = 0xfff5fff7, MUTED = 0xff94a098,
            BORDER = 0xff26382b, RED = 0xffff6262, WARN = 0xfffbbf24;
    static final int TEXT_INPUT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final int INTEGER = InputType.TYPE_CLASS_NUMBER;
    static final int DECIMAL = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    static final int PASSWORD = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    static final int PHONE = InputType.TYPE_CLASS_PHONE;
    static final String[] TABS = {"Dashboard", "Billing", "Inventory", "Customers", "More"};
    static final String[] GLYPHS = {"dash", "bag", "box", "people", "more"};

    interface Task<T> { T run() throws Exception; }

    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final Handler handler = new Handler();
    Store db;
    JSONObject settings = obj();
    JSONObject draft = freshDraft();
    private MarketDb room;
    private boolean unlocked;
    private long lastTouch = SystemClock.elapsedRealtime();
    private long screen;
    private Runnable back;
    private int tab;
    private LinearLayout root;
    LinearLayout body;
    LinearLayout footer;
    private Consumer<Intent> cameraResult;
    private Consumer<Uri> openResult;
    private Consumer<Uri> saveResult;
    private ActivityResultLauncher<Intent> camera;
    private ActivityResultLauncher<String[]> openFile;
    private ActivityResultLauncher<Intent> createFile;
    private ActivityResultLauncher<String[]> bluetoothPermissions;

    private final Runnable inactivity = new Runnable() {
        @Override public void run() {
            lockIfIdle();
            handler.postDelayed(this, 1000);
        }
    };
    Catalog catalog;
    Register register;
    Insights insights;
    Crm crm;
    Admin admin;
    AutomaticBackup automaticBackup;
    WindowsScan windowsScan;
    private BluetoothScan bluetoothScan;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (back != null) back.run();
                else if (unlocked && tab != 0) go(0);
                else finish();
            }
        });
        camera = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Consumer<Intent> callback = cameraResult;
            cameraResult = null;
            if (result.getResultCode() == RESULT_OK && callback != null && result.getData() != null) callback.accept(result.getData());
        });
        openFile = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            Consumer<Uri> callback = openResult;
            openResult = null;
            if (uri != null && callback != null) callback.accept(uri);
        });
        createFile = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Consumer<Uri> callback = saveResult;
            saveResult = null;
            if (result.getResultCode() == RESULT_OK && result.getData() != null && callback != null)
                callback.accept(result.getData().getData());
        });
        catalog = new Catalog(this);
        register = new Register(this);
        insights = new Insights(this);
        crm = new Crm(this);
        admin = new Admin(this);
        windowsScan = new WindowsScan(this);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            bluetoothScan = new BluetoothScan(this);
            bluetoothPermissions = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> bluetoothScan.afterPermissions());
        }
        automaticBackup = new AutomaticBackup(this);
        splash();
        room = MarketDb.open(getApplicationContext(), "marketdesk.db");
        run(() -> {
            db = new Store(room);
            return db.settings();
        }, result -> {
            settings = result;
            if (s(settings, "pin").isEmpty()) admin.onboard();
            else admin.login();
        });
        handler.postDelayed(inactivity, 1000);
    }

    @Override protected void onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 28) bluetoothScan.close();
        handler.removeCallbacksAndMessages(null);
        worker.execute(() -> { if (room != null) room.close(); });
        worker.shutdown();
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        lockIfIdle();
        if (unlocked) checkAutomaticBackup();
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        lastTouch = SystemClock.elapsedRealtime();
    }

    private void lockIfIdle() {
        long minutes = n(settings, "autolock");
        if (unlocked && minutes > 0 && SystemClock.elapsedRealtime() - lastTouch > minutes * 60_000L) lock();
    }

    void lock() {
        unlocked = false;
        windowsScan.clear();
        if (android.os.Build.VERSION.SDK_INT >= 28) bluetoothScan.close();
        hideKeyboard();
        cameraResult = null;
        openResult = null;
        saveResult = null;
        for (var dialog : dialogs.toArray(new android.app.Dialog[0])) dialog.dismiss();
        admin.login();
    }

    void unlock() {
        unlocked = true;
        lastTouch = SystemClock.elapsedRealtime();
        go(0);
        checkAutomaticBackup();
    }

    private void checkAutomaticBackup() {
        if (automaticBackup.enabled()) run(() -> { automaticBackup.runIfDue(db); return true; },
                done -> {}, error -> inform("Automatic backup failed. Check Backup and Restore."));
    }

    void go(int destination) {
        if (!unlocked) return;
        hideKeyboard();
        tab = destination;
        switch (destination) {
            case 0 -> insights.dashboard();
            case 1 -> register.billing();
            case 2 -> catalog.inventory();
            case 3 -> catalog.customers();
            case 4 -> admin.more();
            default -> throw new IllegalArgumentException("Unknown screen.");
        }
    }

    static JSONObject freshDraft() { return obj("id", Store.id(), "cart", obj(), "customer", ""); }

    int dp(float count) { return Math.round(count * getResources().getDisplayMetrics().density); }
    boolean wide() { return getResources().getConfiguration().screenWidthDp >= 640; }
    long screenToken() { return screen; }
    boolean current(long token) { return screen == token && !isDestroyed(); }
    String t(String value) { return Labels.get(s(settings, "language"), value); }
    String currency() { return settings.optString("currency", "INR"); }
    String money(long value) { return Money.format(value, currency()); }

    <T> void run(Task<T> task, Consumer<T> success) {
        run(task, success, this::inform);
    }

    <T> void run(Task<T> task, Consumer<T> success, Consumer<String> failure) {
        long token = screen;
        worker.execute(() -> {
            try {
                T data = task.run();
                runOnUiThread(() -> { if (current(token)) success.accept(data); });
            } catch (Exception error) {
                android.util.Log.w("MarketDesk", "Operation failed", error);
                String message = error instanceof NumberFormatException || error instanceof ArithmeticException
                        ? "Check the number or amount entered." : error instanceof IllegalArgumentException
                        ? error.getMessage() : "Could not complete the operation. Try again.";
                runOnUiThread(() -> { if (current(token)) failure.accept(message); });
            }
        });
    }

    void inform(String message) {
        Toast.makeText(this, t(message == null ? "Could not complete the operation." : message), Toast.LENGTH_LONG).show();
    }

    void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focused.getWindowToken(), 0);
    }

    void openBluetoothScanner(Runnable back) {
        if (android.os.Build.VERSION.SDK_INT >= 28) bluetoothScan.open(back);
        else inform("Bluetooth keyboard mode requires a compatible Android 9 or newer phone.");
    }

    void requestScannerBluetoothPermissions(String[] permissions) {
        bluetoothPermissions.launch(permissions);
    }

    void launchCamera(boolean scan, Consumer<Intent> callback) {
        launchCamera(scan, false, false, callback);
    }

    void launchMembershipScanner(Consumer<Intent> callback) {
        launchCamera(true, true, false, callback);
    }

    void launchWindowsPairingScanner(Consumer<Intent> callback) {
        launchCamera(true, false, true, callback);
    }

    private void launchCamera(boolean scan, boolean membership, boolean windowsPairing, Consumer<Intent> callback) {
        cameraResult = callback;
        camera.launch(new Intent(this, CameraActivity.class).putExtra("scan", scan).putExtra("membership", membership)
                .putExtra("windowsPairing", windowsPairing)
                .putExtra("sound", n(settings, "sound") != 0).putExtra("vibrate", n(settings, "vibrate") != 0)
                .putExtra("scanTone", settings.optInt("scanTone", ScanFeedback.CHIME))
                .putExtra("language", s(settings, "language")));
    }

    void selectFile(String type, Consumer<Uri> callback) {
        openResult = callback;
        openFile.launch(new String[]{type});
    }

    void saveFile(String type, String filename, Consumer<Uri> callback) {
        saveResult = callback;
        createFile.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE, filename));
    }

    GradientDrawable shape(int color, float radius, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        if (stroke != 0) background.setStroke(dp(1), stroke);
        return background;
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    TextView text(String content, float size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setIncludeFontPadding(false);
        if (strong) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    TextView mono(String value, float size, int color) {
        TextView view = text(value, size, color, false);
        view.setTypeface(Typeface.MONOSPACE);
        return view;
    }

    TextView caption(String value) {
        TextView view = text(value, 11, MUTED, true);
        view.setLetterSpacing(.09f);
        return view;
    }

    void space(LinearLayout parent, int dp) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(dp))); }

    void gap(LinearLayout parent, int dp) { parent.addView(new View(this), new LinearLayout.LayoutParams(dp(dp), 1)); }

    void expand(LinearLayout parent, View child) { parent.addView(child, new LinearLayout.LayoutParams(0, -2, 1)); }

    void line(LinearLayout layout) {
        View line = new View(this);
        line.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.setMargins(0, dp(12), 0, dp(12));
        layout.addView(line, params);
    }

    LinearLayout card(LinearLayout parent) { return card(parent, CARD, BORDER); }

    LinearLayout card(LinearLayout parent, int color, int stroke) {
        LinearLayout container = column();
        container.setBackground(shape(color, 21, stroke));
        container.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                parent.getOrientation() == LinearLayout.VERTICAL ? -1 : 0, -2,
                parent.getOrientation() == LinearLayout.VERTICAL ? 0 : 1);
        params.bottomMargin = dp(11);
        parent.addView(container, params);
        return container;
    }

    void section(LinearLayout target, String label, String action, Runnable click) {
        LinearLayout row = row();
        expand(row, text(t(label), 19, TEXT, true));
        if (action != null) row.addView(button(action, false, click));
        target.addView(row);
        space(target, 10);
    }

    void pair(LinearLayout parent, String label, String value, boolean strong) {
        LinearLayout row = row();
        expand(row, text(t(label), strong ? 16 : 13, strong ? TEXT : MUTED, strong));
        gap(row, 8);
        TextView result = text(value, strong ? 20 : 14, strong ? GREEN : TEXT, strong);
        result.setGravity(Gravity.END);
        row.addView(result, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        space(parent, 9);
    }

    MaterialButton button(String label, boolean primary, Runnable onClick) {
        MaterialButton button = new MaterialButton(this);
        button.setText(t(label));
        button.setTextSize(13);
        button.setTextColor(primary ? BG : TEXT);
        button.setBackgroundTintList(ColorStateList.valueOf(primary ? GREEN : RAISED));
        button.setStrokeColor(ColorStateList.valueOf(primary ? GREEN : BORDER));
        button.setStrokeWidth(dp(1));
        button.setCornerRadius(dp(14));
        button.setInsetTop(dp(4));
        button.setInsetBottom(dp(4));
        button.setAllCaps(false);
        button.setMinWidth(dp(46));
        button.setMinimumWidth(dp(46));
        button.setMinHeight(dp(48));
        button.setPadding(dp(13), 0, dp(13), 0);
        button.setOnClickListener(view -> {
            if (n(settings, "vibrate") != 0) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            view.animate().scaleX(.96f).scaleY(.96f).setDuration(70).withEndAction(
                    () -> view.animate().scaleX(1).scaleY(1).setDuration(100).start()).start();
            onClick.run();
        });
        return button;
    }

    void buttons(LinearLayout parent, String first, Runnable one, String second, Runnable two) {
        LinearLayout row = row();
        expand(row, button(first, true, one));
        gap(row, 8);
        expand(row, button(second, false, two));
        parent.addView(row);
    }

    void full(LinearLayout parent, String label, boolean primary, Runnable click) {
        parent.addView(button(label, primary, click), new LinearLayout.LayoutParams(-1, -2));
    }

    EditText field(LinearLayout parent, String label, String initial, int type) {
        TextInputLayout shell = new TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        shell.setHint(t(label));
        if (type == PASSWORD) shell.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        TextInputEditText input = new TextInputEditText(shell.getContext());
        input.setTextSize(15);
        input.setInputType(type);
        input.setSingleLine((type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        input.setText(initial);
        shell.addView(input, new LinearLayout.LayoutParams(-1, -2));
        parent.addView(shell, new LinearLayout.LayoutParams(-1, -2));
        space(parent, 9);
        return input;
    }

    static String value(EditText input) { return input.getText().toString().trim(); }

    static void change(EditText edit, Consumer<String> onChange) {
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { onChange.accept(s.toString()); }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    void search(EditText edit, Consumer<String> onChange) {
        final Runnable[] pending = new Runnable[1];
        long token = screen;
        change(edit, value -> {
            if (pending[0] != null) handler.removeCallbacks(pending[0]);
            pending[0] = () -> { if (current(token)) onChange.accept(value.trim()); };
            handler.postDelayed(pending[0], 210);
        });
    }

    ImageView picture(Bitmap bitmap, String description, boolean crop) {
        ImageView photo = new ImageView(this);
        photo.setImageBitmap(bitmap);
        photo.setContentDescription(description);
        photo.setScaleType(crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        photo.setBackground(shape(RAISED, 14, BORDER));
        photo.setClipToOutline(true);
        return photo;
    }

    void empty(LinearLayout parent, String icon, String name, String detail) {
        LinearLayout empty = card(parent, DEEP, BORDER);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        Glyph art = new Glyph(this, icon, GREEN);
        empty.addView(art, new LinearLayout.LayoutParams(dp(38), dp(38)));
        space(empty, 10);
        TextView title = text(t(name), 17, TEXT, true);
        title.setGravity(Gravity.CENTER);
        empty.addView(title);
        space(empty, 6);
        TextView copy = text(t(detail), 13, MUTED, false);
        copy.setGravity(Gravity.CENTER);
        empty.addView(copy);
    }

    void entry(LinearLayout parent, String icon, String title, String detail, Runnable click) {
        LinearLayout row = row();
        row.setBackground(shape(CARD, 17, BORDER));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, -2);
        position.bottomMargin = dp(8);
        parent.addView(row, position);
        Glyph glyph = new Glyph(this, icon, GREEN);
        glyph.setBackground(shape(0xff1b2c15, 12, 0));
        row.addView(glyph, new LinearLayout.LayoutParams(dp(41), dp(41)));
        gap(row, 12);
        LinearLayout words = column();
        words.addView(text(t(title), 15, TEXT, true));
        if (!detail.isEmpty()) {
            space(words, 4);
            words.addView(text(t(detail), 12, MUTED, false));
        }
        expand(row, words);
        gap(row, 8);
        row.addView(new Glyph(this, "arrow", MUTED), new LinearLayout.LayoutParams(dp(22), dp(22)));
        row.setOnClickListener(view -> click.run());
        row.setFocusable(true);
    }

    private final java.util.ArrayList<android.app.Dialog> dialogs = new java.util.ArrayList<>();

    void shown(android.app.Dialog dialog) {
        dialogs.add(dialog);
        dialog.setOnDismissListener(d -> dialogs.remove(dialog));
        dialog.show();
    }

    void confirm(String title, String message, String action, Runnable click) {
        shown(new MaterialAlertDialogBuilder(this).setTitle(t(title)).setMessage(t(message))
                .setNegativeButton(t("Cancel"), null).setPositiveButton(t(action), (dialog, which) -> click.run()).create());
    }

    void choose(String title, String[] options, Consumer<Integer> chosen) {
        String[] labels = Arrays.stream(options).map(this::t).toArray(String[]::new);
        shown(new MaterialAlertDialogBuilder(this).setTitle(t(title)).setItems(labels,
                (dialog, which) -> chosen.accept(which)).setNegativeButton(t("Cancel"), null).create());
    }

    void form(String title, LinearLayout fields, String action, Consumer<androidx.appcompat.app.AlertDialog> submit) {
        ScrollView scroll = new ScrollView(this);
        fields.setPadding(dp(22), dp(12), dp(22), dp(4));
        scroll.addView(fields);
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(t(title)).setView(scroll)
                .setNegativeButton(t("Cancel"), null).setPositiveButton(t(action), null).create();
        dialogs.add(dialog);
        dialog.setOnDismissListener(d -> dialogs.remove(dialog));
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try { submit.accept(dialog); }
            catch (RuntimeException error) { inform(error instanceof NumberFormatException ? "Check the number entered." : error.getMessage()); }
        }));
        dialog.show();
    }

    LinearLayout page(String title, String eyebrow, Runnable backAction, boolean nav) {
        screen++;
        back = backAction;
        root = column();
        root.setBackgroundColor(BG);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            var ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        TextView eyebrowView = eyebrow.isEmpty() ? null : caption(t(eyebrow));
        TextView titleView = title.isEmpty() ? null : text(t(title), nav ? 30 : 25, TEXT, true);
        if (titleView != null) {
            LinearLayout header = row();
            header.setPadding(dp(20), dp(12), dp(20), dp(11));
            if (backAction != null) {
                header.addView(button("‹", false, backAction));
                gap(header, 12);
            }
            LinearLayout heading = column();
            if (eyebrowView != null) {
                heading.addView(eyebrowView);
                space(heading, 4);
            }
            titleView.setLetterSpacing(-.03f);
            heading.addView(titleView);
            expand(header, heading);
            if (nav) {
                header.addView(Brand.image(this), new LinearLayout.LayoutParams(dp(53), dp(53)));
            }
            root.addView(header);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        if (nav && titleView != null && eyebrowView != null) {
            scroll.setOnScrollChangeListener((view, scrollX, scrollY, oldX, oldY) -> {
                float collapse = Math.min(1f, scrollY / (float) dp(84));
                eyebrowView.setAlpha(1f - collapse);
                titleView.setPivotX(0);
                titleView.setTranslationY(-dp(8) * collapse);
                titleView.setScaleX(1f - collapse * .13f);
                titleView.setScaleY(1f - collapse * .13f);
            });
        }
        body = column();
        body.setPadding(dp(wide() ? 40 : 19), dp(9), dp(wide() ? 40 : 19), dp(14));
        body.setFocusableInTouchMode(true);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        footer = column();
        footer.setBackgroundColor(DEEP);
        root.addView(footer);
        if (nav) navigation();
        setContentView(root);
        ViewCompat.requestApplyInsets(root);
        body.requestFocus();
        body.setAlpha(.65f);
        body.animate().alpha(1f).setDuration(180).start();
        return body;
    }

    private void navigation() {
        LinearLayout nav = row();
        nav.setPadding(dp(5), dp(3), dp(5), dp(4));
        nav.setBackgroundColor(DEEP);
        for (int i = 0; i < TABS.length; i++) {
            final int destination = i;
            LinearLayout entry = column();
            entry.setGravity(Gravity.CENTER);
            entry.setMinimumHeight(dp(60));
            entry.setContentDescription(t(TABS[i]));
            entry.setSelected(tab == i);
            Glyph icon = new Glyph(this, GLYPHS[i], tab == i ? GREEN : MUTED);
            if (tab == i) {
                icon.setBackground(shape(0xff253b19, 18, 0));
                icon.setScaleX(.7f);
                icon.animate().scaleX(1f).setDuration(200).start();
            }
            entry.addView(icon, new LinearLayout.LayoutParams(dp(53), dp(28)));
            space(entry, 5);
            entry.addView(text(t(TABS[i]), 10, tab == i ? GREEN : MUTED, tab == i));
            entry.setOnClickListener(view -> go(destination));
            entry.setFocusable(true);
            expand(nav, entry);
        }
        root.addView(nav);
    }

    private void splash() {
        LinearLayout view = page("", "", null, false);
        view.setGravity(Gravity.CENTER);
        ImageView mark = Brand.image(this);
        int size = Brand.supplied(this) ? 222 : 106;
        view.addView(mark, new LinearLayout.LayoutParams(dp(size), dp(size)));
        mark.setScaleX(.74f);
        mark.setScaleY(.74f);
        mark.setAlpha(0f);
        mark.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).start();
        space(view, 24);
        if (!Brand.supplied(this)) {
            view.addView(text("Yamik MarketDesk", 38, TEXT, true));
            space(view, 9);
        }
        view.addView(text("Smart Retail. Simplified.", 15, MUTED, false));
    }

    static final class Glyph extends View {
        final String icon;
        final int color;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(Context context, String icon, int color) {
            super(context);
            this.icon = icon;
            this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight()) * (icon.equals("brand") ? .72f : .69f);
            canvas.save();
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size / 24f, size / 24f);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.65f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            switch (icon) {
                case "brand", "bag" -> {
                    canvas.drawRoundRect(3, 7, 21, 21, 3, 3, paint);
                    canvas.drawArc(8, 2, 16, 11, 180, 180, false, paint);
                    for (int x : new int[]{7, 10, 14, 17}) canvas.drawLine(x, 12, x, 17, paint);
                    if ("splash".equals(getTag())) {
                        paint.setColor(EMERALD);
                        paint.setStrokeWidth(1);
                        float y = 7 + (SystemClock.uptimeMillis() % 600L) * 14f / 600f;
                        canvas.drawLine(1, y, 23, y, paint);
                        postInvalidateDelayed(25);
                    }
                }
                case "dash" -> {
                    for (int x : new int[]{3, 13}) for (int y : new int[]{3, 13})
                        canvas.drawRoundRect(x, y, x + 7, y + 7, 1.5f, 1.5f, paint);
                }
                case "box" -> {
                    canvas.drawRoundRect(3, 5, 21, 20, 2, 2, paint);
                    canvas.drawLine(3, 10, 21, 10, paint);
                    canvas.drawLine(10, 14, 14, 14, paint);
                }
                case "people" -> {
                    canvas.drawCircle(9, 7, 3, paint);
                    canvas.drawArc(3, 13, 15, 22, 180, 180, false, paint);
                    canvas.drawArc(13, 4, 20, 10, -90, 180, false, paint);
                    canvas.drawArc(14, 13, 22, 22, 270, 90, false, paint);
                }
                case "more" -> {
                    paint.setStyle(Paint.Style.FILL);
                    for (int x : new int[]{5, 12, 19}) canvas.drawCircle(x, 12, 1.7f, paint);
                }
                case "arrow" -> path(canvas, 9, 5, 16, 12, 9, 19);
                case "scan" -> {
                    path(canvas, 3, 8, 3, 3, 8, 3);
                    path(canvas, 16, 3, 21, 3, 21, 8);
                    path(canvas, 3, 16, 3, 21, 8, 21);
                    path(canvas, 16, 21, 21, 21, 21, 16);
                    canvas.drawLine(3, 12, 21, 12, paint);
                }
                case "chart" -> path(canvas, 3, 19, 8, 12, 13, 15, 21, 5);
                case "card" -> {
                    canvas.drawRoundRect(2, 5, 22, 19, 3, 3, paint);
                    canvas.drawLine(2, 10, 22, 10, paint);
                    canvas.drawLine(6, 15, 10, 15, paint);
                }
                case "lock" -> {
                    canvas.drawRoundRect(4, 10, 20, 22, 2, 2, paint);
                    canvas.drawArc(8, 2, 16, 12, 180, 180, false, paint);
                    canvas.drawLine(12, 15, 12, 18, paint);
                }
                case "receipt" -> {
                    path(canvas, 5, 22, 5, 3, 19, 3, 19, 22, 15, 19, 12, 22, 9, 19, 5, 22);
                    for (int y : new int[]{8, 12, 16}) canvas.drawLine(8, y, 16, y, paint);
                }
                case "camera" -> {
                    path(canvas, 3, 20, 3, 7, 8, 7, 10, 4, 14, 4, 16, 7, 21, 7, 21, 20, 3, 20);
                    canvas.drawCircle(12, 13, 3, paint);
                }
                default -> {
                    canvas.drawCircle(12, 12, 8, paint);
                    canvas.drawLine(8, 12, 16, 12, paint);
                    canvas.drawLine(12, 8, 12, 16, paint);
                }
            }
            canvas.restore();
        }

        private void path(Canvas canvas, float... points) {
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            canvas.drawPath(path, paint);
        }
    }
}
