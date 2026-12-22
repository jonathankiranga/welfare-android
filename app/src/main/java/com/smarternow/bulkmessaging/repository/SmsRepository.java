package com.smarternow.bulkmessaging.repository;

import android.content.Context;

import com.smarternow.bulkmessaging.database.AppDatabase;
import com.smarternow.bulkmessaging.model.SmsMessage;
import com.smarternow.bulkmessaging.model.SmsRecipient;
import com.smarternow.bulkmessaging.model.Contact;
import com.smarternow.bulkmessaging.util.MessageUtil;

import java.util.List;

/**
 * Persistence for SMS message records, including the pending queue
 * that the splash screen auto-picks from before the dashboard opens.
 */
public class SmsRepository {

    private final AppDatabase db;

    public SmsRepository(Context context) {
        db = AppDatabase.getInstance(context);
    }

    public long queuePendingMessage(String messageText, String targetType,
                                    long groupId, String groupName, int recipientCount) {
        SmsMessage message = new SmsMessage(
                messageText, targetType, groupId, groupName,
                recipientCount, SmsMessage.STATUS_PENDING);
        return db.smsMessageDao().insert(message);
    }

    public long saveMessage(String messageText, String targetType,
                            long groupId, String groupName,
                            int recipientCount, String status) {
        SmsMessage message = new SmsMessage(
                messageText, targetType, groupId, groupName,
                recipientCount, status);
        return db.smsMessageDao().insert(message);
    }

    public void createRecipientRecords(long campaignId, List<Contact> contacts) {
        java.util.ArrayList<SmsRecipient> rows = new java.util.ArrayList<>();
        for (Contact contact : contacts) {
            rows.add(new SmsRecipient(campaignId, contact.getName(),
                    MessageUtil.normalizePhone(contact.getPhoneNumber())));
        }
        if (!rows.isEmpty()) db.smsRecipientDao().insertAll(rows);
    }

    public List<SmsRecipient> getRecipients(long campaignId) {
        return db.smsRecipientDao().getByCampaign(campaignId);
    }

    public void updateRecipientResult(long campaignId, String phoneNumber, boolean sent,
                                      String gatewayMessageId, int statusCode, String failureReason) {
        String normalized = MessageUtil.normalizePhone(phoneNumber);
        SmsRecipient recipient = db.smsRecipientDao().findByPhone(campaignId, normalized);
        if (recipient == null) return;
        recipient.setStatus(sent ? SmsRecipient.STATUS_SENT : SmsRecipient.STATUS_FAILED);
        recipient.setGatewayMessageId(gatewayMessageId);
        recipient.setGatewayStatusCode(statusCode);
        recipient.setFailureReason(failureReason);
        recipient.setUpdatedAt(System.currentTimeMillis());
        db.smsRecipientDao().update(recipient);
    }

    public int getRecipientSentCount(long campaignId) {
        return db.smsRecipientDao().countSent(campaignId);
    }

    public int getRecipientFailedCount(long campaignId) {
        return db.smsRecipientDao().countFailed(campaignId);
    }

    public void markPendingRecipientsFailed(long campaignId, String reason) {
        List<SmsRecipient> recipients = db.smsRecipientDao().getByCampaign(campaignId);
        for (SmsRecipient recipient : recipients) {
            if (SmsRecipient.STATUS_PENDING.equals(recipient.getStatus())) {
                recipient.setStatus(SmsRecipient.STATUS_FAILED);
                recipient.setFailureReason(reason);
                recipient.setUpdatedAt(System.currentTimeMillis());
                db.smsRecipientDao().update(recipient);
            }
        }
    }

    public List<SmsMessage> getPendingMessages() {
        return db.smsMessageDao().getPendingMessages();
    }

    public List<SmsMessage> getMessagesByStatus(String status) {
        return db.smsMessageDao().getMessagesByStatus(status);
    }

    public List<SmsMessage> getAllMessages() {
        return db.smsMessageDao().getAllMessages();
    }

    public int getPendingCount() {
        return db.smsMessageDao().getPendingCount();
    }

    public int getTotalMessageCount() {
        return db.smsMessageDao().getMessageCount();
    }

    public void updateMessageStatus(long messageId, String status) {
        db.smsMessageDao().updateStatus(messageId, status);
    }

    public void updateMessageStatusAndResponse(long messageId, String status, String response) {
        db.smsMessageDao().updateStatusAndResponse(messageId, status, response);
    }

    public void clearHistory() {
        db.smsMessageDao().clearAll();
    }

    public void deleteMessage(long messageId) {
        db.smsMessageDao().deleteById(messageId);
    }
}