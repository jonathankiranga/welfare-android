package com.smarternow.bulkmessaging.model;

import androidx.room.Entity;
import androidx.room.Index;

@Entity(
        tableName = "contact_group_memberships",
        primaryKeys = {"contactId", "groupId"},
        indices = {@Index("groupId"), @Index("contactId")}
)
public class ContactGroupMembership {
    public long contactId;
    public long groupId;
    public String groupRemoteId;

    public ContactGroupMembership(long contactId, long groupId, String groupRemoteId) {
        this.contactId = contactId;
        this.groupId = groupId;
        this.groupRemoteId = groupRemoteId;
    }
}
