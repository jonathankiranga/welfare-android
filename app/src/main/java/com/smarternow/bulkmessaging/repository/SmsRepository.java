package com.smarternow.bulkmessaging.repository;

import android.content.Context;

import com.smarternow.bulkmessaging.database.AppDatabase;
import com.smarternow.bulkmessaging.model.SmsMessage;
import com.smarternow.bulkmessaging.model.SmsRecipient;
import com.smarternow.bulkmessaging.model.Contact;
import com.smarternow.bulkmessaging.util.MessageUtil;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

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

    public void updateRecipientResult(long campaignId, String phoneNumber, String status,
                                      String gatewayMessageId, int statusCode, String failureReason) {
        if (phoneNumber == null || phoneNumber.trim().isEmpty()) return;
        String normalized = MessageUtil.normalizePhone(phoneNumber);
        SmsRecipient recipient = db.smsRecipientDao().findByPhone(campaignId, normalized);
        if (recipient == null) return;
        recipient.setStatus(status);
        recipient.setGatewayMessageId(gatewayMessageId);
        recipient.setGatewayStatusCode(statusCode);
        recipient.setFailureReason(failureReason);
        recipient.setUpdatedAt(System.currentTimeMillis());
        db.smsRecipientDao().update(recipient);
    }

    public void persistGatewayResults(long campaignId, JSONObject response) {
        JSONObject data = response == null ? null : response.optJSONObject("SMSMessageData");
        JSONArray results = data == null ? null : data.optJSONArray("Recipients");
        List<SmsRecipient> requested = db.smsRecipientDao().getByCampaign(campaignId);
        java.util.Set<String> returned = new java.util.HashSet<>();
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String number = item.optString("number", "");
                if (number.trim().isEmpty()) continue;
                String normalized = MessageUtil.normalizePhone(number);
                if (!returned.add(normalized)) continue;
                int code = item.optInt("statusCode", -1);
                String state = item.optString("status", "");
                boolean accepted = code == 100 || code == 101 || code == 102
                        || "success".equalsIgnoreCase(state.trim())
                        || "queued".equalsIgnoreCase(state.trim())
                        || "processed".equalsIgnoreCase(state.trim());
                String reason = accepted ? null : (state.trim().isEmpty()
                        ? "Gateway rejected recipient (status code " + code + ")." : state);
                updateRecipientResult(campaignId, number,
                        accepted ? SmsRecipient.STATUS_SENT : SmsRecipient.STATUS_FAILED,
                        item.optString("messageId", null), code, reason);
            }
        }
        for (SmsRecipient recipient : requested) {
            if (SmsRecipient.STATUS_PENDING.equals(recipient.getStatus())
                    && !returned.contains(MessageUtil.normalizePhone(recipient.getPhoneNumber()))) {
                updateRecipientResult(campaignId, recipient.getPhoneNumber(),
                        SmsRecipient.STATUS_UNKNOWN, null, -1,
                        "Gateway response did not identify this recipient. Submission outcome is unknown.");
            }
        }
    }

    public void markPendingRecipients(String campaignIdStatus, long campaignId, String reason) {
        List<SmsRecipient> recipients = db.smsRecipientDao().getByCampaign(campaignId);
        for (SmsRecipient recipient : recipients) {
            if (SmsRecipient.STATUS_PENDING.equals(recipient.getStatus())
                    || SmsRecipient.STATUS_RETRYING.equals(recipient.getStatus())) {
                recipient.setStatus(campaignIdStatus);
                recipient.setFailureReason(reason);
                recipient.setUpdatedAt(System.currentTimeMillis());
                db.smsRecipientDao().update(recipient);
            }
        }
    }

    public List<SmsRecipient> claimFailedRecipientsForRetry(long campaignId) {
        final List<SmsRecipient> claimed = new java.util.ArrayList<>();
        db.runInTransaction(() -> {
            List<SmsRecipient> failed = db.smsRecipientDao().getFailedByCampaign(campaignId);
            for (SmsRecipient recipient : failed) {
                recipient.setStatus(SmsRecipient.STATUS_RETRYING);
                recipient.setFailureReason("Retry submission in progress.");
                recipient.setUpdatedAt(System.currentTimeMillis());
                db.smsRecipientDao().update(recipient);
                claimed.add(recipient);
            }
        });
        return claimed;
    }

    public void finishRetryRecipient(long campaignId, String phone, String status,
                                     String gatewayMessageId, int code, String reason) {
        SmsRecipient recipient = db.smsRecipientDao().findByPhone(campaignId,
                MessageUtil.normalizePhone(phone));
        if (recipient == null || !SmsRecipient.STATUS_RETRYING.equals(recipient.getStatus())) return;
        updateRecipientResult(campaignId, phone, status, gatewayMessageId, code, reason);
    }

    public void persistRetryResults(long campaignId, List<SmsRecipient> claimed, JSONObject response) {
        JSONObject data = response == null ? null : response.optJSONObject("SMSMessageData");
        JSONArray results = data == null ? null : data.optJSONArray("Recipients");
        java.util.Set<String> returned = new java.util.HashSet<>();
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String number = item.optString("number", "");
                if (number.trim().isEmpty()) continue;
                String normalized = MessageUtil.normalizePhone(number);
                if (!returned.add(normalized)) continue;
                int code = item.optInt("statusCode", -1);
                String state = item.optString("status", "");
                boolean accepted = code == 100 || code == 101 || code == 102
                        || "success".equalsIgnoreCase(state.trim())
                        || "queued".equalsIgnoreCase(state.trim())
                        || "processed".equalsIgnoreCase(state.trim());
                finishRetryRecipient(campaignId, number,
                        accepted ? SmsRecipient.STATUS_SENT : SmsRecipient.STATUS_FAILED,
                        item.optString("messageId", null), code,
                        accepted ? null : (state.trim().isEmpty()
                                ? "Gateway rejected recipient (status code " + code + ")." : state));
            }
        }
        for (SmsRecipient recipient : claimed) {
            if (!returned.contains(MessageUtil.normalizePhone(recipient.getPhoneNumber()))) {
                finishRetryRecipient(campaignId, recipient.getPhoneNumber(),
                        SmsRecipient.STATUS_UNKNOWN, null, -1,
                        "Retry response did not identify this recipient; outcome is unknown.");
            }
        }
    }

    public int getRecipientSentCount(long campaignId) {
        return db.smsRecipientDao().countSent(campaignId);
    }

    public int getRecipientUnknownCount(long campaignId) { return db.smsRecipientDao().countUnknown(campaignId); }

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