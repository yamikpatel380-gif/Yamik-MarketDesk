# Android data, migration and backup

The app uses package `com.marketdesk.pos` and retains its existing database file. Room migration 4 → 5 creates wallet accounts and an append-only wallet ledger alongside the existing tables. The ledger records recharges, purchases, renewals and refund reversals. Old QR identifiers, customer IDs, receipts, sales and promotional reward records remain readable. A new Wallet Card account starts at zero, regardless of promotional reward credit.

Wallet amounts are integer paise. A sale uses the draft ID for retry protection. Wallet balance and stock are checked again when the invoice is recorded. External payment references are checked for reuse in the wallet ledger. Customer PINs are salted and hashed; repeated failures temporarily lock customer authorization. Issuing store owners use their existing admin PIN for recharge, renewal, fee changes, card controls and refunds. The cashier name is recorded with the transaction. The app does not connect to a bank or payment gateway. The cashier verifies funds directly in the merchant account or on the card terminal before confirming an external payment. Ollama has no wallet payment tools.

Use only one device as the active wallet ledger. Stop transacting on the old device before moving its latest backup to a replacement. A stale backup that would overwrite existing wallet ledger entries or account state is rejected. Version 5 exports format 5 and can open encrypted backups from versions 1–5. On the active store device, use **More → Backup and Restore → Create encrypted backup** and keep the `.mdbak` file and its password secure. Automatic snapshots are also available.

## APK signing and updates

The supplied 5.0.0 APK is signed with the same development certificate as the builds previously supplied in this chat, including 4.2.0. Install it over those builds for in-place migration. The APK inside the originally uploaded ZIP uses a different signing certificate. For that APK, either build 5.0.0 with its original signing key or restore an encrypted backup on a separate device/profile first and verify inventory, customer cards and bills before replacing the old installation. Uninstalling Android removes its private app database.

The bundled `BUILD_APK.bat` builds the Android APK. To update an installation signed with a different key, sign the APK with that installation's original key in Android Studio.
