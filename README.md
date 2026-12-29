# Yamik MarketDesk 5.0.0 for Android

This Android release upgrades the existing Java and Room app. It retains the MarketDesk logo, the original store and CRM database, bills, inventory, store reward cards, membership QR codes, and the read-only Ollama reporting integration.

## Start a Customer Wallet

1. Open **More → Customer Cards** and find or create a Customer Card. The internal 16-digit number is a store membership identifier. The QR on the back retains its separate random identifier.
2. Use **Set customer PIN**. The owner authorizes enrollment and the customer chooses a 6–8 digit PIN. Each wallet starts with ₹0. Existing promotional rewards stay on their original reward cards.
3. Use **Add Balance** or **Recharge Card**. The owner authorizes the operation with the admin PIN. The cashier confirms actual cash receipt or checks the store's UPI merchant account or card terminal and enters the approved transaction reference. Recharge entries are durable. A verified UPI or terminal reference cannot be recorded twice in the wallet ledger.
4. Tap the card or **Flip card** to view either side. Download two PNGs, a combined or individual PDF, or print the card. The QR identifies the customer for checkout.

## Take payment

Add products in Billing and scan a Customer Card from Billing or from **Complete Bill → Scan Customer Card**. The scan selects the customer. On checkout, review the status, balance, and bill amount. Choose **MarketDesk Wallet** for full wallet payment or **Split Payment** to pay part with the wallet and the rest with cash or UPI. The customer authorizes the wallet portion with their PIN. Cash or UPI on a split bill must be received and confirmed before completion. Complete Sale debits the wallet, records the invoice and payments, and changes stock in the same database transaction.

A scanned QR never charges the wallet. The wallet works in INR. Ordinary cash, UPI, external debit/credit, and store reward payments remain available. When a split payment is interrupted after external funds arrive, reconcile that payment in your merchant or cash records before trying again.

Use **Transaction History** on the card to search and filter Recharge, Purchase, Renewal, or Refund and export the results as PDF. On the bill, **Record refund** requires owner authorization and appends a wallet reversal. Refund the cash or external portion through the method originally used and then record the refund. The original invoice and transaction remain in history.

## Renew or freeze a card

The owner configures fees in **More → Settings → Wallet renewal prices**. The five periods are 1 month, 3 months, 6 months, 1 year and lifetime. **Renew Card** shows the old expiry, new expiry and charge. Use the wallet with the customer's PIN, count the cash, or verify the UPI or external card payment. A frozen wallet cannot be recharged or spent. Expiry does not remove the balance. An expired, unfrozen wallet can pay its own renewal fee with customer authorization.

## Scan sounds

Open **More → Settings → Language and feedback**, choose **Scan tone**, and tap **Preview scan sound**. Seven sounds are available. Five new ones are Soft Tick, Double Beep, Glass Pop, Register Ding, and Digital Ping. The saved sound applies to QR and barcode scans.

## Store and backup model

Use one authoritative Android device for wallet operations. This release has no shared wallet server or balance synchronization. If moving the issuing store to a replacement device, stop wallet activity on the old device before exporting and restoring its latest encrypted backup. Avoid restoring one live wallet store onto several devices. See [Data and signing](docs/DATA.md) and [Ollama setup](docs/OLLAMA.md).

## Android build

Use Java 17 and Android SDK Platform 35. Run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` or use `BUILD_APK.bat` on Windows to build the Android APK. Version 5.0.0 uses Room schema 5 and leaves the database and package names unchanged.
