package com.smarternow.bulkmessaging.database;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import com.smarternow.bulkmessaging.model.Contact;
import com.smarternow.bulkmessaging.model.ContactGroupMembership;
import com.smarternow.bulkmessaging.model.Group;
import com.smarternow.bulkmessaging.model.SmsMessage;
import com.smarternow.bulkmessaging.model.SmsRecipient;
import com.smarternow.bulkmessaging.model.TenantMetadata;

@Database(
        entities = {Group.class, Contact.class, ContactGroupMembership.class, SmsMessage.class, SmsRecipient.class, TenantMetadata.class},
        version = 6,
        exportSchema = false
)
public abstract class AppDatabase extends RoomDatabase {

    public abstract GroupDao groupDao();
    public abstract ContactDao contactDao();
    public abstract SmsMessageDao smsMessageDao();
    public abstract SmsRecipientDao smsRecipientDao();
    public abstract TenantMetadataDao tenantMetadataDao();

    private static volatile AppDatabase INSTANCE;

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE groups ADD COLUMN remoteId TEXT");
            db.execSQL("ALTER TABLE groups ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE groups ADD COLUMN archived INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_groups_remoteId ON groups(remoteId)");
            db.execSQL("ALTER TABLE contacts ADD COLUMN remoteId TEXT");
            db.execSQL("ALTER TABLE contacts ADD COLUMN groupRemoteId TEXT");
            db.execSQL("ALTER TABLE contacts ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE contacts ADD COLUMN archived INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_contacts_remoteId ON contacts(remoteId)");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_contacts_phoneNumber ON contacts(phoneNumber)");
            db.execSQL("UPDATE groups SET remoteId = 'local-' || id, updatedAt = createdAt WHERE remoteId IS NULL");
            db.execSQL("UPDATE contacts SET remoteId = 'local-' || id, updatedAt = strftime('%s','now')*1000 WHERE remoteId IS NULL");
        }
    };

    static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS sms_recipients (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, campaignId INTEGER NOT NULL, contactName TEXT, phoneNumber TEXT, status TEXT, gatewayMessageId TEXT, gatewayStatusCode INTEGER NOT NULL, failureReason TEXT, updatedAt INTEGER NOT NULL, FOREIGN KEY(campaignId) REFERENCES sms_messages(id) ON DELETE CASCADE)");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_sms_recipients_campaignId ON sms_recipients(campaignId)");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_sms_recipients_phoneNumber ON sms_recipients(phoneNumber)");
        }
    };

    static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override
        public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS tenant_metadata (id INTEGER NOT NULL PRIMARY KEY, tenantId TEXT, tenantName TEXT, boundAt INTEGER NOT NULL)");
        }
    };

    static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override
        public void migrate(SupportSQLiteDatabase db) {
            // Preserve every contact while removing the group foreign key that
            // previously cascade-deleted contacts when a group was replaced/deleted.
            db.execSQL("CREATE TABLE contacts_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, remoteId TEXT, name TEXT, phoneNumber TEXT, groupId INTEGER NOT NULL, groupRemoteId TEXT, updatedAt INTEGER NOT NULL, archived INTEGER NOT NULL)");
            db.execSQL("INSERT INTO contacts_new (id, remoteId, name, phoneNumber, groupId, groupRemoteId, updatedAt, archived) SELECT id, remoteId, name, phoneNumber, groupId, groupRemoteId, updatedAt, archived FROM contacts");
            db.execSQL("DROP TABLE contacts");
            db.execSQL("ALTER TABLE contacts_new RENAME TO contacts");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_contacts_groupId ON contacts(groupId)");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_contacts_remoteId ON contacts(remoteId)");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_contacts_phoneNumber ON contacts(phoneNumber)");
        }
    };

    static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override
        public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS contact_group_memberships (contactId INTEGER NOT NULL, groupId INTEGER NOT NULL, groupRemoteId TEXT, PRIMARY KEY(contactId,groupId))");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_contact_group_memberships_groupId ON contact_group_memberships(groupId)");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_contact_group_memberships_contactId ON contact_group_memberships(contactId)");
            // Preserve every pre-existing single-group assignment as a membership.
            db.execSQL("INSERT OR IGNORE INTO contact_group_memberships (contactId,groupId,groupRemoteId) SELECT c.id,c.groupId,c.groupRemoteId FROM contacts c INNER JOIN groups g ON g.id=c.groupId WHERE c.groupId >= 0");
        }
    };

    public static AppDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                            context.getApplicationContext(),
                            AppDatabase.class,
                            "smarternow_db"
                    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).fallbackToDestructiveMigration().build();
                }
            }
        }
        return INSTANCE;
    }
}