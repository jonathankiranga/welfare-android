package com.smarternow.bulkmessaging.repository;

import android.content.Context;

import com.smarternow.bulkmessaging.database.AppDatabase;
import com.smarternow.bulkmessaging.model.Contact;
import com.smarternow.bulkmessaging.model.Group;
import com.smarternow.bulkmessaging.model.GroupWithCount;

import java.util.ArrayList;
import java.util.List;

/**
 * Handles all group and contact persistence logic.
 */
public class GroupRepository {

    private final AppDatabase db;

    public GroupRepository(Context context) {
        db = AppDatabase.getInstance(context);
    }

    public long createGroup(String name, String description) {
        Group group = new Group(name, description);
        return db.groupDao().insert(group);
    }

    public void updateGroup(long groupId, String name, String description) {
        Group group = db.groupDao().getGroupById(groupId);
        if (group != null) {
            group.setName(name);
            group.setDescription(description);
            group.setUpdatedAt(System.currentTimeMillis());
            db.groupDao().update(group);
        }
    }

    public void archiveGroup(long groupId) {
        db.groupDao().setArchived(groupId, true, System.currentTimeMillis());
    }

    public void restoreGroup(long groupId) {
        db.groupDao().setArchived(groupId, false, System.currentTimeMillis());
    }

    public List<Group> getArchivedGroups() {
        return db.groupDao().getArchivedGroups();
    }

    public List<Group> getAllGroups() {
        return db.groupDao().getAllGroups();
    }

    public List<GroupWithCount> getGroupsWithContactCount() {
        return db.groupDao().getGroupsWithContactCount();
    }

    public List<GroupWithCount> getArchivedGroupsWithContactCount() {
        return db.groupDao().getArchivedGroupsWithContactCount();
    }

    public Group getGroupById(long groupId) {
        return db.groupDao().getGroupById(groupId);
    }

    public long addContact(String name, String phoneNumber, long groupId) {
        Group group = db.groupDao().getGroupById(groupId);
        if (group == null) throw new IllegalArgumentException("Selected group was not found.");
        Contact contact = db.contactDao().getContactByPhone(phoneNumber);
        long contactId;
        if (contact == null) {
            contact = new Contact(name, phoneNumber, groupId);
            contactId = db.contactDao().insert(contact);
        } else {
            contactId = contact.getId();
        }
        db.contactDao().addMembership(new com.smarternow.bulkmessaging.model.ContactGroupMembership(contactId, groupId, group.getRemoteId()));
        return contactId;
    }

    public void bulkAddContacts(long groupId, List<String[]> rows) {
        Group group = db.groupDao().getGroupById(groupId);
        if (group == null) throw new IllegalArgumentException("Selected group was not found.");
        db.runInTransaction(() -> {
            for (String[] row : rows) {
                Contact contact = db.contactDao().getContactByPhone(row[1]);
                long contactId;
                if (contact == null) {
                    contact = new Contact(row[0], row[1], groupId);
                    contactId = db.contactDao().insert(contact);
                } else {
                    contactId = contact.getId();
                }
                db.contactDao().addMembership(new com.smarternow.bulkmessaging.model.ContactGroupMembership(contactId, groupId, group.getRemoteId()));
            }
        });
    }

    public List<Contact> getContactsByGroup(long groupId) {
        return db.contactDao().getContactsByGroup(groupId);
    }

    public List<Contact> getAllContacts() {
        return db.contactDao().getAllContacts();
    }

    public int getContactCountByGroup(long groupId) {
        return db.contactDao().getContactCountByGroup(groupId);
    }

    public int getTotalContacts() {
        return db.groupDao().getTotalContacts();
    }

    public int getGroupCount() {
        return db.groupDao().getGroupCount();
    }

    public void archiveContact(long contactId) {
        db.contactDao().setArchived(contactId, true, System.currentTimeMillis());
    }

    public void restoreContact(long contactId) {
        db.contactDao().setArchived(contactId, false, System.currentTimeMillis());
    }

    public List<Contact> getArchivedContactsByGroup(long groupId) {
        return db.contactDao().getArchivedContactsByGroup(groupId);
    }
}