package com.marketdesk.pos;

import android.widget.LinearLayout;
import android.widget.TextView;

import static com.marketdesk.pos.MainActivity.GREEN;
import static com.marketdesk.pos.MainActivity.MUTED;
import static com.marketdesk.pos.MainActivity.RED;

final class WindowsScan {
    private final MainActivity a;
    private PhoneScanLink connection;
    private String lastStatus = "";

    WindowsScan(MainActivity activity) { a = activity; }

    void clear() {
        connection = null;
        lastStatus = "";
    }

    void open(Runnable back) {
        LinearLayout body = a.page("Scan for Windows", "PHONE SCANNER", back, false);
        boolean paired = connection != null;
        LinearLayout card = a.card(body);
        card.addView(a.text(a.t(paired ? "Windows scanner paired" : "Pair with Windows"), 21, paired ? GREEN : MUTED, true));
        a.space(card, 8);
        card.addView(a.text(a.t(paired ? "Scans go to the billing cart on Windows."
                : "Connect both devices to the same Wi-Fi. In Windows Billing, open Scanner setup → Wi-Fi phone scanner and show the pairing QR."), 15, MUTED, false));
        if (!lastStatus.isEmpty()) {
            a.space(card, 8);
            card.addView(a.text(a.t(lastStatus), 15, GREEN, true));
        }

        if (!paired) {
            a.full(body, "Scan pairing QR", true, () -> a.launchWindowsPairingScanner(intent -> {
                final PhoneScanLink candidate;
                try { candidate = PhoneScanLink.parse(intent.getStringExtra("code")); }
                catch (IllegalArgumentException error) { a.inform(error.getMessage()); return; }
                TextView status = a.text(a.t("Connecting to Windows…"), 15, MUTED, false);
                body.addView(status);
                a.run(candidate::check, reply -> {
                    if (reply.ok()) {
                        connection = candidate;
                        open(back);
                    } else status.setText(a.t(reply.message()));
                }, error -> {
                    status.setTextColor(RED);
                    status.setText(a.t("Cannot connect. Check the Wi-Fi and allow the Windows app on private networks."));
                });
            }));
            return;
        }
        PhoneScanLink active = connection;
        a.full(body, "Scan for Windows", true, () -> a.launchCamera(true, result -> {
            String code = result.getStringExtra("code");
            if (code == null || code.trim().isEmpty() || code.startsWith(PhoneScanLink.PREFIX)) {
                a.inform("Scan a product barcode or Customer Card.");
                return;
            }
            a.run(() -> active.scan(code), reply -> {
                if (reply.ok()) {
                    lastStatus = reply.message();
                    open(back);
                } else a.inform(reply.message());
            }, error -> a.inform("No reply from Windows. Check the cart before scanning again."));
        }));
        a.full(body, "Disconnect phone", false, () -> {
            clear();
            open(back);
        });
    }
}
