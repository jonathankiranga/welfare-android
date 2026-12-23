package com.smarternow.bulkmessaging.database;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import com.smarternow.bulkmessaging.model.SmsRecipient;

import java.util.List;

@Dao
public interface SmsRecipientDao {
    @Insert
    long[] insertAll(List<SmsRecipient> recipients);

    @Update
    void update(SmsRecipient recipient);

    @Query("SELECT * FROM sms_recipients WHERE campaignId = :campaignId ORDER BY contactName COLLATE NOCASE")
    List<SmsRecipient> getByCampaign(long campaignId);

    @Query("SELECT * FROM sms_recipients WHERE campaignId = :campaignId AND phoneNumber = :phoneNumber LIMIT 1")
    SmsRecipient findByPhone(long campaignId, String phoneNumber);

    @Query("SELECT COUNT(*) FROM sms_recipients WHERE campaignId = :campaignId AND status = 'SENT'")
    int countSent(long campaignId);

    @Query("SELECT COUNT(*) FROM sms_recipients WHERE campaignId = :campaignId AND status = 'FAILED'")
    int countFailed(long campaignId);

    @Query("SELECT * FROM sms_recipients WHERE campaignId = :campaignId AND status = 'FAILED' ORDER BY contactName COLLATE NOCASE")
    List<SmsRecipient> getFailedByCampaign(long campaignId);

    @Query("SELECT COUNT(*) FROM sms_recipients WHERE campaignId = :campaignId AND status = 'UNKNOWN'")
    int countUnknown(long campaignId);

    @Query("DELETE FROM sms_recipients WHERE campaignId = :campaignId")
    void deleteByCampaign(long campaignId);
}
