package com.marketdesk.pos;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.zxing.BarcodeFormat;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class Admin {
    private static final String[] CURRENCIES = {"INR", "USD", "EUR", "GBP"};
    private static final String[] LANGUAGES = {"English", "ગુજરાતી", "हिन्दी"};
    private static final String[] LOCALES = {"en", "gu", "hi"};
    private static final String BIOMETRIC_KEY = "marketdesk-admin-biometric";
    private static final String[] BARCODE_FORMATS = {"CODE 128", "EAN-13", "UPC-A", "QR Code"};
    private static final BarcodeFormat[] WRITERS = {BarcodeFormat.CODE_128, BarcodeFormat.EAN_13,
            BarcodeFormat.UPC_A, BarcodeFormat.QR_CODE};
    private final MainActivity a;
    private final Output output;
    private JSONObject onboarding;

    Admin(MainActivity activity) {
        a = activity;
        output = new Output(activity);
    }

    private interface Fields { void save(JSONObject setting); }
    private record RewardImage(JSONObject card, File image, Bitmap preview, List<JSONObject> ledger) {}

    void onboard() {
        if (onboarding == null) onboarding = read(a.settings.toString());
        onboarding(0);
    }

    private void onboarding(int step) {
        String[] names = {"Set up your store", "Store details", "Secure MarketDesk"};
        LinearLayout body = a.page(names[step], "STORE SETUP  /  " + (step + 1) + " OF 3", step == 0 ? null : () -> onboarding(step - 1), false);
        var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(a);
        progress.setMax(3);
        progress.setProgressCompat(step + 1, true);
        progress.setIndicatorColor(GREEN);
        progress.setTrackColor(RAISED);
        body.addView(progress, new LinearLayout.LayoutParams(-1, a.dp(8)));
        a.space(body, 13);
        if (step < 2) {
            Fields capture = step == 0 ? identity(body, onboarding) : contact(body, onboarding);
            a.full(body, "Continue", true, () -> {
                try { capture.save(onboarding); onboarding(step + 1); }
                catch (IllegalArgumentException error) { a.inform(error.getMessage()); }
            });
        } else {
            LinearLayout card = a.card(body, 0xff152417, BORDER);
            card.addView(a.text(a.t("Create a 4–8 digit admin PIN for this device."), 16, TEXT, true));
            a.space(card, 12);
            EditText pin = a.field(card, "Admin PIN", "", PASSWORD);
            pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
            EditText confirm = a.field(card, "Confirm PIN", "", PASSWORD);
            confirm.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
            selection(card, "Default receipt template", Artwork.TEMPLATES, onboarding.optInt("template"), i -> put(onboarding, "template", i));
            a.full(body, "Open MarketDesk", true, () -> {
                String secret = MainActivity.value(pin);
                if (!secret.matches("[0-9]{4,8}") || !secret.equals(MainActivity.value(confirm))) { a.inform("Enter matching PINs of 4–8 digits."); return; }
                JSONObject next = read(onboarding.toString());
                a.run(() -> { put(next, "pin", Secrets.hash(secret)); a.db.saveSettings(next); return next; }, result -> {
                    onboarding = null;
                    a.settings = result;
                    a.unlock();
                });
            });
        }
    }

    private Fields identity(LinearLayout body, JSONObject settings) {
        Catalog.ImageField image = a.catalog.imageField(body, s(settings, "logo"), "Store logo");
        LinearLayout card = a.card(body);
        EditText name = a.field(card, "Supermarket name", s(settings, "name"), TEXT_INPUT);
        EditText address = a.field(card, "Store address", s(settings, "address"), TEXT_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        return target -> {
            String value = MainActivity.value(name);
            if (value.isEmpty() || value.length() > 100) throw new IllegalArgumentException("Enter a store name of up to 100 characters.");
            put(target, "name", value);
            put(target, "address", MainActivity.value(address));
            put(target, "logo", image.encoded);
        };
    }

    private Fields contact(LinearLayout body, JSONObject settings) {
        LinearLayout card = a.card(body);
        EditText phone = a.field(card, "Phone", s(settings, "phone"), PHONE);
        EditText email = a.field(card, "Email address", s(settings, "email"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText upi = a.field(card, "Merchant UPI ID", s(settings, "upi"), InputType.TYPE_CLASS_TEXT);
        EditText gst = a.field(card, "GSTIN (optional)", s(settings, "gst"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        int[] currency = {Math.max(0, java.util.Arrays.asList(CURRENCIES).indexOf(s(settings, "currency")))};
        selection(card, "Currency", CURRENCIES, currency[0], i -> currency[0] = i);
        return target -> {
            String upiId = MainActivity.value(upi), emailAddress = MainActivity.value(email);
            if (!upiId.isEmpty()) Codes.upi(upiId, s(settings, "name"), 1, "SETUP");
            if (!emailAddress.isEmpty() && !android.util.Patterns.EMAIL_ADDRESS.matcher(emailAddress).matches())
                throw new IllegalArgumentException("Enter a valid email address.");
            put(target, "phone", MainActivity.value(phone));
            put(target, "email", emailAddress);
            put(target, "upi", upiId);
            put(target, "gst", MainActivity.value(gst));
            put(target, "currency", CURRENCIES[currency[0]]);
        };
    }

    private void selection(LinearLayout card, String label, String[] items, int current, java.util.function.IntConsumer chosen) {
        int index = Math.max(0, Math.min(items.length - 1, current));
        card.addView(a.caption(a.t(label)));
        var button = a.button(items[index], false, () -> {});
        button.setOnClickListener(v -> a.choose(label, items, i -> {
            button.setText(a.t(items[i]));
            chosen.accept(i);
        }));
        card.addView(button, new LinearLayout.LayoutParams(-1, -2));
        a.space(card, 8);
    }

    void login() {
        if (s(a.settings, "pin").isEmpty()) { onboard(); return; }
        LinearLayout body = a.page("", "", null, false);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        a.space(body, 24);
        LinearLayout logos = a.row();
        logos.setGravity(Gravity.CENTER);
        logos.addView(Brand.image(a), new LinearLayout.LayoutParams(a.dp(112), a.dp(112)));
        if (!s(a.settings, "logo").isEmpty()) {
            a.gap(logos, 13);
            var logo = a.picture(null, a.t("Store logo"), false);
            logo.setClipToOutline(false);
            logos.addView(logo, new LinearLayout.LayoutParams(a.dp(61), a.dp(61)));
            a.run(() -> Photo.thumbnail(s(a.settings, "logo")), logo::setImageBitmap);
        }
        body.addView(logos);
        a.space(body, 18);
        body.addView(a.text(s(a.settings, "name"), 28, TEXT, true));
        a.space(body, 6);
        body.addView(a.text(a.t("Enter your admin PIN"), 14, MUTED, false));
        a.space(body, 19);
        LinearLayout panel = a.card(body);
        EditText pin = a.field(panel, "Admin PIN", "", PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        pin.setShowSoftInputOnFocus(false);
        pin.setGravity(Gravity.CENTER);
        var status = a.text("", 13, WARN, false);
        status.setGravity(Gravity.CENTER);
        panel.addView(status);
        a.run(a.db::lockedUntil, until -> showLockStatus(status, until));
        for (int row = 0; row < 4; row++) {
            LinearLayout keys = a.row();
            for (int column = 0; column < 3; column++) {
                final String key = row == 3 ? new String[]{"Clear", "0", "⌫"}[column] : "" + (row * 3 + column + 1);
                if (column > 0) a.gap(keys, 6);
                a.expand(keys, a.button(key, false, () -> {
                    if (key.equals("Clear")) pin.setText("");
                    else if (key.equals("⌫")) {
                        int length = pin.length();
                        if (length > 0) pin.getText().delete(length - 1, length);
                    } else pin.append(key);
                }));
            }
            panel.addView(keys);
        }
        var unlock = a.button("Unlock", true, () -> {});
        unlock.setOnClickListener(view -> {
            String value = MainActivity.value(pin);
            if (!value.matches("[0-9]{4,8}")) { a.inform("Enter your 4–8 digit PIN."); return; }
            unlock.setEnabled(false);
            a.run(() -> {
                boolean granted = a.db.authenticate(value);
                return new long[]{granted ? 1 : 0, a.db.lockedUntil()};
            }, result -> {
                unlock.setEnabled(true);
                if (result[0] == 1) a.unlock();
                else {
                    pin.setText("");
                    status.setText(a.t("PIN did not match."));
                    showLockStatus(status, result[1]);
                }
            }, error -> { unlock.setEnabled(true); a.inform(error); });
        });
        panel.addView(unlock, new LinearLayout.LayoutParams(-1, -2));
        if (n(a.settings, "biometric") == 1 && biometricAvailable())
            a.full(panel, "Use fingerprint", false, () -> a.run(a.db::lockedUntil, locked -> {
                if (locked > Store.now()) { showLockStatus(status, locked); return; }
                biometric(false, a::unlock);
            }));
    }

    private void showLockStatus(android.widget.TextView status, long until) {
        long waiting = until - Store.now();
        if (waiting <= 0) return;
        status.setText(a.t("Try again in") + " " + (waiting + 999) / 1000 + " s");
        long screen = a.screenToken();
        a.handler.postDelayed(() -> {
            if (!a.current(screen)) return;
            if (Store.now() >= until) status.setText("");
            else showLockStatus(status, until);
        }, Math.min(waiting + 1, 1000));
    }

    void authorize(String label, Runnable granted) {
        LinearLayout form = a.column();
        EditText pin = a.field(form, "Admin PIN", "", PASSWORD);
        pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        a.form(label, form, "Authorize", dialog -> {
            String value = MainActivity.value(pin);
            if (!value.matches("[0-9]{4,8}")) { a.inform("Enter your 4–8 digit PIN."); return; }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            a.run(() -> new long[]{a.db.authenticate(value) ? 1 : 0, a.db.lockedUntil()}, result -> {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                if (!dialog.isShowing()) return;
                if (result[0] == 1) { dialog.dismiss(); granted.run(); }
                else a.inform(result[1] > Store.now() ? a.t("Try again in") + " " + ((result[1] - Store.now() + 999) / 1000) + " s" : "PIN did not match.");
            }, error -> { dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true); a.inform(error); });
        });
    }

    private boolean biometricAvailable() {
        return BiometricManager.from(a).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    private Cipher biometricCipher(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (create) {
            KeyGenerator key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(BIOMETRIC_KEY, KeyProperties.PURPOSE_ENCRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true);
            if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
            else spec.setUserAuthenticationValidityDurationSeconds(-1);
            key.init(spec.build());
            key.generateKey();
        }
        SecretKey secret = (SecretKey) store.getKey(BIOMETRIC_KEY, null);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret);
        return cipher;
    }

    private void biometric(boolean create, Runnable granted) {
        if (!biometricAvailable()) { a.inform("Set up a supported fingerprint or strong biometric in Android Settings."); return; }
        a.run(() -> biometricCipher(create), cipher -> {
            long token = a.screenToken();
            BiometricPrompt prompt = new BiometricPrompt(a, ContextCompat.getMainExecutor(a), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (!a.current(token)) return;
                    if (result.getCryptoObject() == null || result.getCryptoObject().getCipher() == null) return;
                    try { result.getCryptoObject().getCipher().doFinal(new byte[]{1}); granted.run(); }
                    catch (Exception error) { a.inform("Could not verify this biometric. Use your PIN."); }
                }
            });
            prompt.authenticate(new BiometricPrompt.PromptInfo.Builder().setTitle(a.t("MarketDesk admin"))
                    .setNegativeButtonText(a.t("Cancel")).setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build(),
                    new BiometricPrompt.CryptoObject(cipher));
        }, error -> a.inform("Biometric setup changed. Use your PIN and enable biometric login again."));
    }

    void more() {
        LinearLayout body = a.page("More", "STORE ADMINISTRATION", null, true);
        a.entry(body, "people", "Sales CRM", "Leads, contacts, deals and follow-ups", () -> a.crm.home(() -> a.go(4)));
        a.entry(body, "chart", "Yamik Market AI", "Analyze store data using your Ollama server", () -> new MarketAi(a).open(() -> a.go(4)));
        a.entry(body, "scan", "Bluetooth scanner", "Send barcodes to Windows without Wi-Fi",
                () -> a.openBluetoothScanner(() -> a.go(4)));
        a.entry(body, "scan", "Scan for Windows", "Use this phone camera over Wi-Fi",
                () -> a.windowsScan.open(() -> a.go(4)));
        a.entry(body, "receipt", "Bill History", "View receipts and refunds", () -> a.register.history("", () -> a.go(4)));
        a.entry(body, "card", "Customer Cards", "Create, scan and renew memberships",
                () -> new Membership(a).home(() -> a.go(4)));
        a.entry(body, "card", "Store Reward Cards", "View and manage promotional credit", this::rewards);
        a.entry(body, "chart", "Reports", "Sales, inventory and customers", () -> a.insights.reports(() -> a.go(4)));
        a.entry(body, "scan", "Barcode Manager", "Create and print product labels", this::barcodeManager);
        a.entry(body, "receipt", "Receipt Templates", "Choose a receipt design", () -> templates(() -> a.go(4)));
        a.entry(body, "box", "Backup and Restore", "Export or restore an encrypted backup", () -> backups(() -> a.go(4)));
        a.entry(body, "more", "Settings", "Store profile, loyalty and security", this::settings);
        a.entry(body, "lock", "Lock Application", "Require admin authentication", a::lock);
        a.entry(body, "brand", "About MarketDesk", "Smart Retail POS", this::about);
    }

    private void settings() {
        LinearLayout body = a.page("Settings", "STORE ADMINISTRATION", () -> a.go(4), false);
        a.section(body, "Store", null, null);
        a.entry(body, "brand", "Store profile", "Name, address and logo", () -> profile(false));
        a.entry(body, "card", "Contact and currency", "Phone, email, UPI and GSTIN", () -> profile(true));
        a.entry(body, "receipt", "Receipt Templates", "Template, accent and receipt reference", () -> templates(this::settings));
        a.entry(body, "scan", "Barcode label settings", "Choose which information appears on labels", this::labelSettings);
        a.section(body, "Loyalty and security", null, null);
        a.entry(body, "people", "Loyalty settings", "Discount rules and promotional rewards", this::loyalty);
        a.entry(body, "lock", "Admin PIN and auto-lock", "Change PIN, biometrics and timeout", this::security);
        a.entry(body, "more", "Language and feedback", "Language, sound and vibration", this::preferences);
        a.entry(body, "card", "Wallet renewal prices", "Set owner-approved INR renewal fees",
                () -> new WalletUi(a).renewalFees());
        a.section(body, "Data", null, null);
        a.entry(body, "box", "Backup and Restore", "Export or restore an encrypted backup", () -> backups(this::settings));
        a.entry(body, "chart", "Export data", "Reports and inventory CSV", () -> a.choose("Export data", new String[]{"Reports", "Inventory CSV"}, i -> {
            if (i == 0) a.insights.reports(this::settings);
            else a.run(() -> Interchange.products(a.db.query("SELECT * FROM products WHERE archived=0 ORDER BY name")),
                    data -> writeText("marketdesk-inventory.csv", data));
        }));
        a.entry(body, "brand", "About MarketDesk", "Version " + BuildConfig.VERSION_NAME, this::about);
    }

    private void profile(boolean contact) {
        String title = contact ? "Contact and currency" : "Store profile";
        LinearLayout body = a.page(title, "SETTINGS", this::settings, false);
        Fields fields = contact ? contact(body, a.settings) : identity(body, a.settings);
        a.full(body, "Save", true, () -> {
            try {
                JSONObject data = copy();
                fields.save(data);
                save(data, this::settings);
            } catch (IllegalArgumentException error) { a.inform(error.getMessage()); }
        });
    }

    private JSONObject copy() { return read(a.settings.toString()); }

    private void save(JSONObject settings, Runnable done) {
        a.run(() -> { a.db.saveSettings(settings); return settings; }, result -> {
            a.settings = result;
            done.run();
        });
    }

    private void security() {
        LinearLayout body = a.page("Admin PIN and auto-lock", "SETTINGS", this::settings, false);
        LinearLayout lock = a.card(body);
        EditText minutes = a.field(lock, "Auto-lock minutes (0 disables)", "" + n(a.settings, "autolock"), INTEGER);
        a.full(lock, "Save auto-lock", true, () -> {
            try {
                long value = Long.parseLong(MainActivity.value(minutes));
                if (value > 180 || value < 0) throw new NumberFormatException();
                JSONObject next = copy(); put(next, "autolock", value); save(next, this::security);
            } catch (NumberFormatException error) { a.inform("Enter a timeout from 0 to 180 minutes."); }
        });
        a.entry(body, "lock", "Change PIN", "", () -> authorize("Authorize PIN change", this::changePin));
        a.entry(body, "lock", n(a.settings, "biometric") == 0 ? "Enable fingerprint" : "Disable fingerprint",
                biometricAvailable() ? "Available on this device" : "Requires a supported enrolled biometric", () -> authorize("Authorize biometric change", () -> {
                    JSONObject next = copy();
                    if (n(next, "biometric") == 0) biometric(true, () -> { put(next, "biometric", 1); save(next, this::security); });
                    else { put(next, "biometric", 0); save(next, this::security); }
                }));
        a.entry(body, "lock", "Lock Application", "", a::lock);
    }

    private void changePin() {
        LinearLayout form = a.column();
        EditText pin = a.field(form, "New PIN", "", PASSWORD);
        EditText repeat = a.field(form, "Confirm PIN", "", PASSWORD);
        for (EditText field : new EditText[]{pin, repeat}) field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});
        a.form("Change PIN", form, "Save", dialog -> {
            String value = MainActivity.value(pin);
            if (!value.matches("[0-9]{4,8}") || !value.equals(MainActivity.value(repeat))) { a.inform("Enter matching PINs of 4–8 digits."); return; }
            JSONObject next = copy();
            dialog.dismiss();
            a.run(() -> {
                put(next, "pin", Secrets.hash(value));
                a.db.saveSettings(next);
                return next;
            }, result -> { a.settings = result; a.inform("PIN updated."); security(); });
        });
    }

    private void preferences() {
        LinearLayout body = a.page("Language and feedback", "SETTINGS", this::settings, false);
        LinearLayout card = a.card(body);
        JSONObject next = copy();
        selection(card, "Language", LANGUAGES,
                Math.max(0, java.util.Arrays.asList(LOCALES).indexOf(s(next, "language"))), i -> put(next, "language", LOCALES[i]));
        MaterialSwitch sound = a.catalog.switchControl(card, "Scan success sound", n(next, "sound") != 0);
        ScanFeedback.preload(a);
        selection(card, "Scan tone", ScanFeedback.NAMES,
                ScanFeedback.tone(next.optInt("scanTone", ScanFeedback.CHIME)), i -> put(next, "scanTone", i));
        a.full(card, "Preview scan sound", false, () -> ScanFeedback.preview(a, next.optInt("scanTone", ScanFeedback.CHIME)));
        MaterialSwitch vibrate = a.catalog.switchControl(card, "Vibration and haptics", n(next, "vibrate") != 0);
        a.full(body, "Save", true, () -> {
            put(next, "sound", sound.isChecked() ? 1 : 0);
            put(next, "vibrate", vibrate.isChecked() ? 1 : 0);
            save(next, this::settings);
        });
    }

    private void loyalty() {
        LinearLayout body = a.page("Loyalty settings", "SETTINGS", this::settings, false);
        LinearLayout fields = a.card(body);
        JSONObject next = copy();
        MaterialSwitch enabled = a.catalog.switchControl(fields, "Enable loyalty discount", n(next, "loyalty") != 0);
        EditText count = a.field(fields, "Required completed purchases", "" + n(next, "loyaltyCount"), INTEGER);
        EditText rate = a.field(fields, "Loyalty discount (%)", Money.decimal(n(next, "loyaltyRate")), DECIMAL);
        EditText maximum = a.field(fields, "Maximum discount (0 means uncapped)", Money.decimal(n(next, "loyaltyMax")), DECIMAL);
        fields.addView(a.text(a.t("Set discount eligibility in each product’s details."), 13, MUTED, false));
        a.space(fields, 12);
        MaterialSwitch reward = a.catalog.switchControl(fields, "Automatically issue store reward cards", n(next, "reward") != 0);
        fields.addView(a.text(a.t("Eligible INR customers receive ₹200 after 15 completed purchases."), 13, MUTED, false));
        a.full(body, "Save", true, () -> {
            try {
                long visits = Long.parseLong(MainActivity.value(count)), points = Money.parse(MainActivity.value(rate));
                if (visits < 1 || visits > 1_000_000 || points > 10_000) throw new IllegalArgumentException("Check purchase threshold and discount percentage.");
                put(next, "loyalty", enabled.isChecked() ? 1 : 0);
                put(next, "loyaltyCount", visits);
                put(next, "loyaltyRate", points);
                put(next, "loyaltyMax", Money.parse(MainActivity.value(maximum)));
                put(next, "reward", reward.isChecked() ? 1 : 0);
                save(next, this::settings);
            } catch (RuntimeException error) { a.inform("Check purchase threshold and discount values."); }
        });
    }

    private void templates(Runnable back) {
        LinearLayout body = a.page("Receipt Templates", "RECEIPTS", back, false);
        JSONObject next = copy();
        LinearLayout templateChoices = a.column();
        body.addView(templateChoices);
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            templateChoices.removeAllViews();
            int[] finishes = {0xff191f16, 0xff073a2c, 0xff313531, 0xff29492f, 0xff242c2a};
            for (int i = 0; i < Artwork.TEMPLATES.length; i++) {
                final int index = i;
                boolean active = n(next, "template") == index;
                LinearLayout tile = a.card(templateChoices, finishes[i], active ? GREEN : BORDER);
                a.pair(tile, a.t(Artwork.TEMPLATES[i]), active ? "✓" : "›", false);
                tile.setOnClickListener(v -> { put(next, "template", index); render[0].run(); });
                tile.setFocusable(true);
            }
        };
        render[0].run();
        LinearLayout customize = a.card(body);
        EditText accent = a.field(customize, "Neon template accent (#RRGGBB)", s(next, "accent"), InputType.TYPE_CLASS_TEXT);
        EditText note = a.field(customize, "Thank-you message", s(next, "thankyou"), TEXT_INPUT);
        MaterialSwitch reference = a.catalog.switchControl(customize, "Show receipt reference QR", n(next, "receiptQr") != 0);
        a.full(body, "Save receipt settings", true, () -> {
            String color = MainActivity.value(accent);
            if (!color.isEmpty() && !color.matches("#[A-Fa-f0-9]{6}")) { a.inform("Use a six-digit hex color."); return; }
            put(next, "accent", color);
            put(next, "thankyou", MainActivity.value(note));
            put(next, "receiptQr", reference.isChecked() ? 1 : 0);
            save(next, back);
        });
    }

    private void labelSettings() {
        LinearLayout body = a.page("Barcode label settings", "SETTINGS", this::settings, false);
        JSONObject next = copy();
        LinearLayout fields = a.card(body);
        MaterialSwitch name = a.catalog.switchControl(fields, "Show product name", next.optInt("labelName", 1) != 0);
        MaterialSwitch price = a.catalog.switchControl(fields, "Show selling price", next.optInt("labelPrice", 1) != 0);
        a.full(body, "Save", true, () -> {
            put(next, "labelName", name.isChecked() ? 1 : 0);
            put(next, "labelPrice", price.isChecked() ? 1 : 0);
            save(next, this::settings);
        });
    }

    private void barcodeManager() {
        LinearLayout body = a.page("Barcode Manager", "INVENTORY", () -> a.go(4), false);
        a.entry(body, "scan", "Link Existing Barcode", "Use the barcode printed on the product package.",
                () -> a.catalog.linkExistingBarcode(this::barcodeManager));
        a.entry(body, "box", "Choose product", "Generate labels using saved inventory", () ->
                a.catalog.pickProduct(p -> labels(p, this::barcodeManager), this::barcodeManager));
        a.entry(body, "scan", "Scan Barcode", "Look up a registered label", () -> a.launchCamera(true, intent -> {
            String code = intent.getStringExtra("code");
            a.run(() -> a.db.barcode(code), p -> {
                if (p.length() > 0) labels(p, this::barcodeManager);
                else labels(obj("manualCode", code), this::barcodeManager);
            });
        }));
        a.entry(body, "receipt", "Create standalone labels", "Generate a barcode or QR label", () -> labels(obj(), this::barcodeManager));
    }

    void labels(JSONObject product, Runnable back) {
        LinearLayout body = a.page("Barcode labels", "BARCODE MANAGER", back, false);
        LinearLayout fields = a.card(body);
        boolean linked = product.has("id");
        String existing = linked ? (product.isNull("barcode") ? "" : s(product, "barcode")) : s(product, "manualCode");
        EditText code = a.field(fields, "Barcode number", existing, InputType.TYPE_CLASS_TEXT);
        int[] format = {0};
        if (existing.matches("[0-9]{13}")) format[0] = 1;
        else if (existing.matches("[0-9]{12}")) format[0] = 2;
        else if (existing.startsWith("https://") || existing.startsWith("http://") || existing.length() > 80) format[0] = 3;
        selection(fields, "Barcode format", BARCODE_FORMATS, format[0], i -> format[0] = i);
        EditText copies = a.field(fields, "Label copies", "1", INTEGER);
        a.buttons(fields, "Generate number", () -> a.run(a.db::newBarcode, code::setText), "Copy Barcode Number", () -> {
            String value = MainActivity.value(code);
            if (value.isEmpty()) { a.inform("Enter a barcode number."); return; }
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Barcode number", value));
            a.inform("Barcode number copied.");
        });
        if (linked) a.buttons(fields, "Replace Barcode", () -> {
            String value = MainActivity.value(code);
            if (value.isEmpty()) { a.inform("Enter a barcode number."); return; }
            a.run(() -> {
                JSONObject current = a.db.product(s(product, "id"));
                put(current, "barcode", value);
                a.db.productSave(current, false);
                return true;
            }, done -> a.inform("Barcode updated."));
        }, "Delete Barcode", () -> a.confirm("Delete Barcode", "Remove the barcode from this product?", "Delete", () ->
                a.run(() -> {
                    String id = s(product, "id");
                    String current = s(a.db.product(id), "barcode");
                    if (!current.isEmpty()) a.db.removeBarcode(id, current);
                    return s(a.db.product(id), "barcode");
                }, remaining -> { code.setText(remaining); a.inform("Barcode removed."); })));
        LinearLayout preview = a.column();
        boolean saveToProduct = linked && n(product, "archived") == 0;
        a.full(body, saveToProduct ? "Save & Generate Barcode" : "Generate Barcode", true, () -> {
            try {
                String value = MainActivity.value(code);
                BarcodeFormat selected = WRITERS[format[0]];
                if ((selected == BarcodeFormat.EAN_13 && !value.matches("[0-9]{13}"))
                        || (selected == BarcodeFormat.UPC_A && !value.matches("[0-9]{12}")))
                    throw new IllegalArgumentException("Enter all barcode digits, including the check digit.");
                int number = Integer.parseInt(MainActivity.value(copies));
                if (number < 1 || number > 50) throw new IllegalArgumentException("Choose 1–50 labels.");
                String brand = a.settings.optString("name", "MarketDesk");
                String name = a.settings.optInt("labelName", 1) != 0 ? s(product, "name") : "";
                String price = linked && a.settings.optInt("labelPrice", 1) != 0 ? a.money(n(product, "price")) : "";
                a.run(() -> {
                    File file = Artwork.labels(a, brand, value, name, price, selected, number);
                    if (saveToProduct) a.db.linkBarcode(s(product, "id"), value);
                    return new Object[]{file, Artwork.preview(file)};
                }, result -> {
                    preview.removeAllViews();
                    File file = (File) result[0];
                    a.buttons(preview, "Download PNG", () -> output.download(file), "Share Barcode", () -> output.share(file, "", false));
                    a.full(preview, "Print Barcode", false, () -> output.print(file));
                    Register.ImageViewLayout.receipt(a, preview, (Bitmap) result[1]);
                });
            } catch (NumberFormatException error) { a.inform("Enter a valid number of copies."); }
            catch (IllegalArgumentException error) { a.inform(error.getMessage()); }
        });
        body.addView(preview);
    }

    private void rewards() {
        LinearLayout body = a.page("Store Reward Cards", "LOYALTY", () -> a.go(4), false);
        a.buttons(body, "Scan Card", () -> a.launchCamera(true, result -> lookup(result.getStringExtra("code"))),
                "Manual Card Lookup", () -> {
                    LinearLayout form = a.column();
                    EditText number = a.field(form, "10-digit reward card number", "", INTEGER);
                    a.form("Manual Card Lookup", form, "Find card", dialog -> { dialog.dismiss(); lookup(MainActivity.value(number)); });
                });
        a.space(body, 12);
        LinearLayout cards = a.column();
        body.addView(cards);
        rewardList(cards, 50);
    }

    private void rewardList(LinearLayout cards, int max) {
        a.run(() -> a.db.query("SELECT c.*, u.name FROM cards c JOIN customers u ON c.customer=u.id ORDER BY c.time DESC LIMIT ?", max + 1), result -> {
            cards.removeAllViews();
            if (result.isEmpty()) a.empty(cards, "card", "No reward cards", "Eligible INR customers receive ₹200 after 15 completed purchases.");
            for (JSONObject item : result.subList(0, Math.min(max, result.size()))) a.entry(cards, "card", s(item, "name"),
                    s(item, "number") + "  ·  " + Money.format(n(item, "balance"), s(item, "currency")) + (n(item, "frozen") == 1 ? "  ·  " + a.t("Frozen") : ""),
                    () -> rewardDetail(s(item, "id"), this::rewards));
            if (result.size() > max) a.full(cards, "Show more", false, () -> rewardList(cards, max + 50));
        });
    }

    private void lookup(String input) {
        String number = input.replaceFirst("^MARKETDESK:REWARD:", "").trim();
        if (!number.matches("[0-9]{10}")) { a.inform("Enter a 10-digit store reward card number."); return; }
        a.run(() -> a.db.one("SELECT id FROM cards WHERE number=?", number), data -> {
            if (data.length() == 0) a.inform("Reward card not found.");
            else rewardDetail(s(data, "id"), this::rewards);
        });
    }

    void rewardDetail(String id, Runnable back) {
        LinearLayout body = a.page("Reward card", "STORE REWARDS", back, false);
        a.run(() -> {
            JSONObject card = a.db.one("SELECT c.*, u.name FROM cards c JOIN customers u ON c.customer=u.id WHERE c.id=?", id);
            if (card.length() == 0) throw new IllegalArgumentException("Reward card unavailable.");
            String name = s(card, "name");
            File file = Artwork.reward(a, card, name);
            return new RewardImage(card, file, Artwork.preview(file), a.db.query("SELECT * FROM rewards WHERE card=? ORDER BY time DESC,rowid DESC", id));
        }, result -> {
            JSONObject card = result.card();
            Register.ImageViewLayout.receipt(a, body, result.preview());
            a.space(body, 9);
            a.buttons(body, "Download Card Image", () -> output.download(result.image()),
                    "Share Card", () -> output.share(result.image(), "", false));
            a.full(body, "Print Card", false, () -> output.print(result.image()));
            String state = n(card, "frozen") == 0 ? "Freeze Card" : "Unfreeze Card";
            a.buttons(body, state, () -> authorize(state, () -> a.run(() -> { a.db.freeze(id, n(card, "frozen") == 0); return true; },
                    ok -> rewardDetail(id, back))), "Adjust rewards", () -> authorize("Authorize reward adjustment", () -> rewardAdjustment(id, back)));
            a.full(body, "Replace redemption code", false, () -> authorize("Authorize code replacement", () -> a.run(() -> a.db.resetCode(id),
                    code -> a.confirm("New store redemption code", code, "Done", () -> rewardDetail(id, back)))));
            a.section(body, "Reward History", null, null);
            for (JSONObject event : result.ledger()) {
                LinearLayout tile = a.card(body);
                a.pair(tile, s(event, "type"), Money.format(n(event, "amount"), s(card, "currency")), true);
                a.pair(tile, Dates.format(n(event, "time"), "dd MMM yyyy, HH:mm"), Money.format(n(event, "balance"), s(card, "currency")), false);
            }
        });
    }

    private void rewardAdjustment(String card, Runnable back) {
        a.choose("Adjust rewards", new String[]{"Add promotional credit", "Remove promotional credit"}, direction -> {
            LinearLayout form = a.column();
            EditText amount = a.field(form, "Amount", "", DECIMAL);
            EditText reason = a.field(form, "Reason", "", TEXT_INPUT);
            a.form("Record reward adjustment", form, "Apply", dialog -> {
                long value = Money.parse(MainActivity.value(amount));
                String note = MainActivity.value(reason);
                if (value <= 0 || note.isEmpty()) { a.inform("Enter an amount and reason."); return; }
                dialog.dismiss();
                a.run(() -> { a.db.rewardAdjust(card, direction == 0 ? value : -value, note); return true; },
                        done -> rewardDetail(card, back));
            });
        });
    }

    private void backups(Runnable back) {
        LinearLayout body = a.page("Backup and Restore", "DATA", back, false);
        a.entry(body, "box", "Create encrypted backup", "Save store data, photos and settings to a file", () ->
                authorize("Authorize backup export", () -> password("Encrypt backup", password -> a.saveFile("application/octet-stream",
                        "MarketDesk-" + Dates.format(Store.now(), "yyyy-MM-dd") + ".mdbak", uri -> a.run(() -> {
                            JSONObject data = a.db.backup();
                            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "w")) {
                                requireOutput(out);
                                Interchange.backup(out, data, password);
                            }
                            return true;
                        }, ok -> a.inform("Encrypted backup saved."))))));
        boolean automatic = a.automaticBackup.enabled();
        a.entry(body, "box", automatic ? "Disable automatic backup" : "Enable automatic backup",
                "Create a daily encrypted snapshot when the app is unlocked or resumed", () ->
                        authorize("Authorize backup settings", () -> {
                            if (automatic) {
                                a.automaticBackup.disable();
                                backups(back);
                            } else password("Protect automatic backups", password -> a.run(() -> {
                                a.automaticBackup.configure(a.db, password);
                                return true;
                            }, ok -> backups(back)));
                        }));
        a.entry(body, "box", "Export latest automatic backup", "Save a copy outside this device's private storage", () ->
                authorize("Authorize backup export", () -> a.saveFile("application/octet-stream",
                        "Yamik-MarketDesk-Automatic.mdbak", uri -> a.run(() -> {
                            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "w")) {
                                requireOutput(out);
                                a.automaticBackup.export(out);
                            }
                            return true;
                        }, saved -> a.inform("Encrypted backup saved.")))));
        a.entry(body, "box", "Restore from backup", "Validate and replace this device’s store data", () ->
                authorize("Authorize backup restore", () -> a.selectFile("*/*", uri ->
                        password("Unlock backup", password -> {
                            a.run(() -> {
                                try (InputStream input = a.getContentResolver().openInputStream(uri)) {
                                    return Interchange.restore(input, password);
                                } catch (Exception error) { throw new IllegalArgumentException("The backup could not be opened. Check the password and file."); }
                            }, data -> a.confirm("Replace store data", "Restore this backup and replace the current store data? Use the PIN from the restored backup to sign in.",
                                    "Restore", () -> a.run(() -> {
                                        a.db.restore(data);
                                        return a.db.settings();
                                    }, result -> {
                                        a.settings = result;
                                        a.draft = MainActivity.freshDraft();
                                        a.lock();
                                    })));
                        }))));
    }

    private void password(String title, java.util.function.Consumer<String> continuation) {
        LinearLayout form = a.column();
        EditText password = a.field(form, "Backup password (8+ characters)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        a.form(title, form, "Continue", dialog -> {
            String value = password.getText().toString();
            if (value.length() < 8) { a.inform("Use at least eight characters."); return; }
            dialog.dismiss();
            continuation.accept(value);
        });
    }

    void writeText(String filename, String text) {
        a.saveFile("text/csv", filename, uri -> a.run(() -> {
            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "w")) {
                requireOutput(out);
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return true;
        }, done -> a.inform("CSV exported.")));
    }

    private static void requireOutput(OutputStream out) throws java.io.IOException {
        if (out == null) throw new java.io.IOException("Could not open the selected file.");
    }

    private void about() {
        LinearLayout body = a.page("About MarketDesk", "SMART RETAIL POS", () -> a.go(4), false);
        LinearLayout card = a.card(body, 0xff152417, BORDER);
        var logo = Brand.image(a);
        LinearLayout.LayoutParams logoSize = new LinearLayout.LayoutParams(a.dp(170), a.dp(170));
        logoSize.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(logo, logoSize);
        a.space(card, 14);
        card.addView(a.text("Yamik MarketDesk", 34, TEXT, true));
        a.space(card, 8);
        card.addView(a.text("Smart Retail POS", 17, GREEN, true));
        a.space(card, 17);
        a.pair(card, "Developed by", "Yamik Patel", false);
        a.pair(card, "Version", BuildConfig.VERSION_NAME, false);
        a.pair(card, "Minimum Android", "7.0", false);
        card.addView(a.text(a.t("Offline billing, inventory, customer history and store rewards."), 14, MUTED, false));
    }
}
