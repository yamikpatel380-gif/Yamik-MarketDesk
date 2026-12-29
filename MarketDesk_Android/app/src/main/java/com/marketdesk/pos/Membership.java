package com.marketdesk.pos;

import android.widget.LinearLayout;
import java.io.File;
import java.time.ZonedDateTime;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONObject;

import static com.marketdesk.pos.Json.*;

final class Membership {
    static final String PREFIX = "MARKETDESK:MEMBER:";
    private final MainActivity a;
    private final Output output;
    private final WalletUi walletUi;

    Membership(MainActivity activity) {
        a = activity;
        output = new Output(activity);
        walletUi = new WalletUi(activity);
    }

    void home(Runnable back) {
        LinearLayout body = a.page("Customer Cards", "MEMBERSHIPS", back, false);
        Runnable home = () -> home(back);
        a.full(body, "Create Customer Card", true, () -> choose(home, null));
        a.full(body, "Find Customer Card", false, () -> a.catalog.selectCustomer(
                id -> { if (!id.isEmpty()) open(id, home, null); }, home));
        a.full(body, "Scan Customer Card", false, () -> scan(home, null));
    }

    void choose(Runnable back, Consumer<String> selected) {
        LinearLayout body = a.page("Create Customer Card", "MEMBERSHIPS", back, false);
        Runnable here = () -> choose(back, selected);
        Consumer<String> open = id -> { if (!id.isEmpty()) open(id, here, selected); };
        a.full(body, "Select existing customer", true, () -> a.catalog.selectCustomer(open, here));
        a.full(body, "Add Customer", false, () -> a.catalog.editCustomer(obj(), here, open));
    }

    void scan(Runnable back, Consumer<String> selected) {
        a.launchMembershipScanner(result -> {
            String code = result.getStringExtra("code");
            if (code == null || !code.startsWith(PREFIX)) {
                a.inform("Scan a Yamik MarketDesk Customer Card.");
                return;
            }
            boolean scanned = result.getBooleanExtra("cameraScan", false);
            String token = code.substring(PREFIX.length());
            a.run(() -> !scanned && token.matches("[0-9]{16}")
                    ? a.db.one("SELECT c.* FROM customers c JOIN wallet_accounts w ON c.id=w.id WHERE w.number=?", token)
                    : a.db.one("SELECT * FROM customers WHERE membership=?", token), member -> {
                if (member.length() == 0) a.inform("This Customer Card is not registered on this device.");
                else open(s(member, "id"), back, selected);
            });
        });
    }

    void open(String id, Runnable back, Consumer<String> selected) {
        LinearLayout body = a.page("Customer Card", "MEMBERSHIPS", back, false);
        Runnable reload = () -> open(id, back, selected);
        a.run(() -> a.db.customer(id), customer -> {
            if (customer.length() == 0) { back.run(); return; }
            if (s(customer, "membership").isEmpty()) {
                a.full(body, "Create Customer Card", true, () -> {
                    if (s(customer, "phone").isEmpty()) {
                        a.catalog.editCustomer(customer, reload, saved -> reload.run());
                        return;
                    }
                    level(customer, true, reload);
                });
                return;
            }
            a.run(() -> a.db.wallets.ensure(id), wallet -> {
                a.pair(body, "Customer", s(customer, "name"), true);
                a.pair(body, "Available wallet balance", Money.format(n(wallet, "balance"), "INR"), true);
                a.pair(body, "Card status", WalletStore.status(customer, wallet), false);
                if (selected != null) a.full(body, "Use Customer Card", true, () -> selected.accept(id));
                a.buttons(body, "Add Balance", () -> walletUi.recharge(id, reload),
                        "Recharge Card", () -> walletUi.recharge(id, reload));
                a.buttons(body, "Check Balance", () -> a.run(() -> a.db.wallets.account(id), refreshed ->
                        a.confirm("Available wallet balance", Money.format(n(refreshed, "balance"), "INR"), "Done", () -> {})),
                        "Pay Bill", () -> { if (selected != null) selected.accept(id); else a.register.checkoutWalletCustomer(id); });
                a.buttons(body, "Transaction History", () -> walletUi.history(id, s(wallet, "number"), reload),
                        "Renew Card", () -> walletUi.renew(id, reload));
                boolean frozen = n(wallet, "frozen") != 0;
                String action = frozen ? "Unfreeze Card" : "Freeze Card";
                a.buttons(body, action, () -> a.admin.authorize(action, () -> a.run(() -> {
                    a.db.wallets.freeze(id, !frozen);
                    return true;
                }, ok -> reload.run())), s(wallet, "pin").isEmpty() ? "Set customer PIN" : "Change customer PIN",
                        () -> walletUi.setupPin(id, !s(wallet, "pin").isEmpty(), reload));
                a.buttons(body, "Edit customer", () -> a.catalog.editCustomer(customer, reload, saved -> reload.run()),
                        "Change level", () -> level(customer, false, reload));
                a.run(() -> {
                    var art = Artwork.walletCard(a, customer, wallet, a.db.membershipPoints(customer));
                    return new CardMedia(art, Artwork.preview(art.front()), Artwork.preview(art.back()));
                }, media -> showCard(body, media));
            });
        });
    }

    private record CardMedia(Artwork.WalletCard art, android.graphics.Bitmap front, android.graphics.Bitmap back) {}

    private void showCard(LinearLayout body, CardMedia media) {
        android.widget.ImageView image = new android.widget.ImageView(a);
        image.setImageBitmap(media.front());
        image.setContentDescription("Customer Wallet Card front");
        image.setAdjustViewBounds(true);
        image.setCameraDistance(a.dp(6000));
        body.addView(image, 0, new LinearLayout.LayoutParams(-1, -2));
        boolean[] backShown = {false}, turning = {false};
        Runnable flip = () -> {
            if (turning[0]) return;
            turning[0] = true;
            image.animate().rotationY(90).setDuration(165).withEndAction(() -> {
                backShown[0] = !backShown[0];
                image.setImageBitmap(backShown[0] ? media.back() : media.front());
                image.setContentDescription(backShown[0] ? "Customer Wallet Card QR" : "Customer Wallet Card front");
                image.setRotationY(-90);
                image.animate().rotationY(0).setDuration(165).withEndAction(() -> turning[0] = false).start();
            }).start();
        };
        image.setOnClickListener(v -> flip.run());
        LinearLayout flipBar = a.row();
        a.expand(flipBar, a.button("View QR Code", true, () -> { if (!backShown[0]) flip.run(); }));
        a.gap(flipBar, 8);
        a.expand(flipBar, a.button("Flip card", false, flip));
        body.addView(flipBar, 1);
        a.buttons(body, "Download front PNG", () -> output.download(media.art().front()),
                "Download back PNG", () -> output.download(media.art().back()));
        a.full(body, "Download card PDF", false, () -> a.choose("Card PDF", new String[]{"Both sides", "Front", "Back"},
                choice -> output.downloadPdf(switch (choice) {
                    case 1 -> media.art().front();
                    case 2 -> media.art().back();
                    default -> media.art().both();
                })));
        a.full(body, "Print Customer Card", false, () -> output.print(media.art().both()));
    }

    private void level(JSONObject customer, boolean newMembership, Runnable done) {
        String[] levels = {"Standard", "Silver", "Gold"};
        a.choose("Membership level", levels, index -> a.run(() -> a.db.transaction(() -> {
            String id = s(customer, "id");
            JSONObject current = a.db.customer(id);
            if (!newMembership) a.db.update("customers", id, obj("level", levels[index]));
            else if (s(current, "membership").isEmpty()) {
                long now = Store.now();
                String number = "YMD-" + Store.id().replace("-", "").toUpperCase(Locale.ROOT);
                a.db.update("customers", id, obj("membership", number, "level", levels[index],
                        "joined", now, "expires", plusYear(now)));
            }
            return true;
        }), saved -> done.run()));
    }

    private static long plusYear(long time) {
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault())
                .plusYears(1).toInstant().toEpochMilli();
    }
}
