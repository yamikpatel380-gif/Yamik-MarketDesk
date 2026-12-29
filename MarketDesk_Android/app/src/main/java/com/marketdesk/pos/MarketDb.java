package com.marketdesk.pos;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

@Database(entities = {MarketDb.Setting.class, MarketDb.Category.class, MarketDb.Product.class,
        MarketDb.Customer.class, MarketDb.Sale.class, MarketDb.Item.class, MarketDb.Payment.class,
        MarketDb.Card.class, MarketDb.Reward.class, MarketDb.Adjustment.class, MarketDb.Refund.class,
        MarketDb.Receipt.class, MarketDb.Draft.class, MarketDb.AlternateBarcode.class, MarketDb.CrmPerson.class,
        MarketDb.CrmDeal.class, MarketDb.CrmTask.class, MarketDb.WalletAccount.class, MarketDb.WalletEntry.class}, version = 5, exportSchema = true)
abstract class MarketDb extends RoomDatabase {
    static final Migration ADD_ALTERNATE_BARCODES = new Migration(1, 2) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS alternate_barcodes (barcode TEXT COLLATE NOCASE NOT NULL, "
                    + "product TEXT NOT NULL, PRIMARY KEY(barcode), FOREIGN KEY(product) REFERENCES products(id) ON UPDATE NO ACTION ON DELETE CASCADE)");
            database.execSQL("CREATE INDEX IF NOT EXISTS index_alternate_barcodes_product ON alternate_barcodes(product)");
        }
    };

    static final Migration ADD_CRM = new Migration(2, 3) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE crm_people (id TEXT NOT NULL PRIMARY KEY, kind INTEGER NOT NULL, "
                    + "name TEXT NOT NULL, company TEXT NOT NULL, phone TEXT NOT NULL, email TEXT NOT NULL, owner TEXT NOT NULL, "
                    + "source TEXT NOT NULL, status TEXT NOT NULL, notes TEXT NOT NULL, updated INTEGER NOT NULL)");
            database.execSQL("CREATE INDEX index_crm_people_kind ON crm_people(kind)");
            database.execSQL("CREATE TABLE crm_deals (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, person TEXT, "
                    + "owner TEXT NOT NULL, stage TEXT NOT NULL, amount INTEGER NOT NULL, currency TEXT NOT NULL, "
                    + "close_date INTEGER NOT NULL, notes TEXT NOT NULL, updated INTEGER NOT NULL, "
                    + "FOREIGN KEY(person) REFERENCES crm_people(id) ON UPDATE NO ACTION ON DELETE SET NULL)");
            database.execSQL("CREATE INDEX index_crm_deals_person ON crm_deals(person)");
            database.execSQL("CREATE INDEX index_crm_deals_stage ON crm_deals(stage)");
            database.execSQL("CREATE TABLE crm_tasks (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, deal TEXT, "
                    + "owner TEXT NOT NULL, due INTEGER NOT NULL, completed INTEGER NOT NULL, notes TEXT NOT NULL, updated INTEGER NOT NULL, "
                    + "FOREIGN KEY(deal) REFERENCES crm_deals(id) ON UPDATE NO ACTION ON DELETE SET NULL)");
            database.execSQL("CREATE INDEX index_crm_tasks_deal ON crm_tasks(deal)");
            database.execSQL("CREATE INDEX index_crm_tasks_completed_due ON crm_tasks(completed,due)");
        }
    };

    static final Migration ADD_MEMBERSHIP = new Migration(3, 4) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE customers ADD COLUMN email TEXT NOT NULL DEFAULT ''");
            database.execSQL("ALTER TABLE customers ADD COLUMN address TEXT NOT NULL DEFAULT ''");
            database.execSQL("ALTER TABLE customers ADD COLUMN membership TEXT");
            database.execSQL("ALTER TABLE customers ADD COLUMN level TEXT NOT NULL DEFAULT 'Standard'");
            database.execSQL("ALTER TABLE customers ADD COLUMN joined INTEGER NOT NULL DEFAULT 0");
            database.execSQL("ALTER TABLE customers ADD COLUMN expires INTEGER NOT NULL DEFAULT 0");
            database.execSQL("CREATE UNIQUE INDEX index_customers_membership ON customers(membership)");
        }
    };

    static final Migration ADD_WALLETS = new Migration(4, 5) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE wallet_accounts (id TEXT NOT NULL PRIMARY KEY, number TEXT NOT NULL, "
                    + "pin TEXT NOT NULL, balance INTEGER NOT NULL, frozen INTEGER NOT NULL, failures INTEGER NOT NULL, "
                    + "locked INTEGER NOT NULL, FOREIGN KEY(id) REFERENCES customers(id) ON UPDATE NO ACTION ON DELETE NO ACTION)");
            db.execSQL("CREATE UNIQUE INDEX index_wallet_accounts_number ON wallet_accounts(number)");
            db.execSQL("CREATE TABLE wallet_entries (id TEXT NOT NULL PRIMARY KEY, wallet TEXT NOT NULL, kind TEXT NOT NULL, "
                    + "name TEXT NOT NULL, cashier TEXT NOT NULL, method TEXT NOT NULL, reference TEXT NOT NULL, "
                    + "invoice TEXT NOT NULL, status TEXT NOT NULL, verification TEXT, time INTEGER NOT NULL, "
                    + "amount INTEGER NOT NULL, before_balance INTEGER NOT NULL, after_balance INTEGER NOT NULL, "
                    + "old_expiry INTEGER NOT NULL, new_expiry INTEGER NOT NULL, "
                    + "FOREIGN KEY(wallet) REFERENCES wallet_accounts(id) ON UPDATE NO ACTION ON DELETE NO ACTION)");
            db.execSQL("CREATE INDEX index_wallet_entries_wallet_time ON wallet_entries(wallet,time)");
            db.execSQL("CREATE UNIQUE INDEX index_wallet_entries_verification ON wallet_entries(verification)");
        }
    };

    @Entity(tableName = "wallet_accounts", indices = @Index(value = "number", unique = true),
            foreignKeys = @ForeignKey(entity = Customer.class, parentColumns = "id", childColumns = "id"))
    static class WalletAccount {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String number = "", pin = "";
        public long balance, frozen, failures, locked;
    }

    @Entity(tableName = "wallet_entries", indices = {@Index({"wallet", "time"}), @Index(value = "verification", unique = true)},
            foreignKeys = @ForeignKey(entity = WalletAccount.class, parentColumns = "id", childColumns = "wallet"))
    static class WalletEntry {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String wallet = "", kind = "", name = "", cashier = "", method = "", reference = "";
        @NonNull public String invoice = "", status = "";
        public String verification;
        public long time, amount, before_balance, after_balance, old_expiry, new_expiry;
    }

    static MarketDb open(Context context, String name) {
        return Room.databaseBuilder(context, MarketDb.class, name).addMigrations(ADD_ALTERNATE_BARCODES, ADD_CRM, ADD_MEMBERSHIP, ADD_WALLETS).build();
    }

    @Entity(tableName = "settings")
    static class Setting {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String data = "";
    }

    @Entity(tableName = "categories")
    static class Category {
        @PrimaryKey @NonNull public String name = "";
    }

    @Entity(tableName = "products", indices = {@Index(value = "barcode", unique = true), @Index("category")},
            foreignKeys = @ForeignKey(entity = Category.class, parentColumns = "name", childColumns = "category"))
    static class Product {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String name = "", category = "", data = "";
        @ColumnInfo(collate = ColumnInfo.NOCASE) public String barcode;
        public long cost, price, stock, threshold, tax, archived;
    }

    @Entity(tableName = "alternate_barcodes", indices = @Index("product"),
            foreignKeys = @ForeignKey(entity = Product.class, parentColumns = "id", childColumns = "product",
                    onDelete = ForeignKey.CASCADE))
    static class AlternateBarcode {
        @PrimaryKey @NonNull @ColumnInfo(collate = ColumnInfo.NOCASE) public String barcode = "";
        @NonNull public String product = "";
    }

    @Entity(tableName = "customers", indices = @Index(value = "membership", unique = true))
    static class Customer {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String name = "", phone = "";
        @NonNull @ColumnInfo(defaultValue = "''") public String email = "", address = "";
        public String membership;
        @NonNull @ColumnInfo(defaultValue = "'Standard'") public String level = "Standard";
        @ColumnInfo(defaultValue = "0") public long joined, expires;
    }

    @Entity(tableName = "sales", indices = {@Index("time"), @Index("customer"), @Index(value = "number", unique = true)})
    static class Sale {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String number = "", customer = "", name = "", phone = "", currency = "", card = "";
        public long time, subtotal, discount, tax, total, cost, refunded, reward, balance;
    }

    @Entity(tableName = "items", indices = @Index("sale"),
            foreignKeys = @ForeignKey(entity = Sale.class, parentColumns = "id", childColumns = "sale"))
    static class Item {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sale = "", product = "", name = "";
        public long quantity, price, cost, discount, loyalty, tax, total;
    }

    @Entity(tableName = "payments", indices = @Index("sale"),
            foreignKeys = @ForeignKey(entity = Sale.class, parentColumns = "id", childColumns = "sale"))
    static class Payment {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sale = "", method = "", reference = "";
        public long amount, received, change_due;
    }

    @Entity(tableName = "cards", indices = {@Index(value = "customer", unique = true), @Index(value = "number", unique = true)},
            foreignKeys = @ForeignKey(entity = Customer.class, parentColumns = "id", childColumns = "customer", onDelete = ForeignKey.CASCADE))
    static class Card {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String number = "", customer = "", secret = "", currency = "";
        public long time, balance, frozen;
    }

    @Entity(tableName = "rewards", indices = @Index("card"))
    static class Reward {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String card = "", sale = "", type = "";
        public long time, amount, balance;
    }

    @Entity(tableName = "adjustments", indices = {@Index("product"), @Index("time")})
    static class Adjustment {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String product = "", name = "", reason = "";
        public long time, change_amount, balance;
    }

    @Entity(tableName = "refunds", indices = @Index(value = "sale", unique = true),
            foreignKeys = @ForeignKey(entity = Sale.class, parentColumns = "id", childColumns = "sale"))
    static class Refund {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sale = "", reason = "";
        public long time, amount;
    }

    @Entity(tableName = "receipts", indices = @Index(value = "sale", unique = true),
            foreignKeys = @ForeignKey(entity = Sale.class, parentColumns = "id", childColumns = "sale"))
    static class Receipt {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sale = "", data = "";
    }

    @Entity(tableName = "drafts")
    static class Draft {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String data = "";
        public long time;
    }
    @Entity(tableName = "crm_people", indices = @Index("kind"))
    static class CrmPerson {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String name = "", company = "", phone = "", email = "", owner = "", source = "", status = "", notes = "";
        public long kind, updated;
    }

    @Entity(tableName = "crm_deals", indices = {@Index("person"), @Index("stage")},
            foreignKeys = @ForeignKey(entity = CrmPerson.class, parentColumns = "id", childColumns = "person", onDelete = ForeignKey.SET_NULL))
    static class CrmDeal {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String title = "", owner = "", stage = "", currency = "", notes = "";
        public String person;
        public long amount, close_date, updated;
    }

    @Entity(tableName = "crm_tasks", indices = {@Index("deal"), @Index({"completed", "due"})},
            foreignKeys = @ForeignKey(entity = CrmDeal.class, parentColumns = "id", childColumns = "deal", onDelete = ForeignKey.SET_NULL))
    static class CrmTask {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String title = "", owner = "", notes = "";
        public String deal;
        public long due, completed, updated;
    }
}
