package com.smarternow.bulkmessaging.activity;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.smarternow.bulkmessaging.model.SmsMessage;
import com.smarternow.bulkmessaging.model.SmsRecipient;
import com.smarternow.bulkmessaging.repository.GroupRepository;
import com.smarternow.bulkmessaging.repository.SmsRepository;
import com.smarternow.bulkmessaging.service.AfricaTalkingService;
import com.smarternow.bulkmessaging.util.MessageValidator;
import com.smarternow.bulkmessaging.util.MessageUtil;
import com.smarternow.bulkmessaging.util.PrefsManager;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Processes queued campaigns after the home dashboard has opened.
 * The splash screen is deliberately limited to branding and navigation.
 */
final class StartupQueueProcessor {
    private final Context context;
    private final Runnable onChanged;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    StartupQueueProcessor(Context context, Runnable onChanged) {
        this.context = context.getApplicationContext();
        this.onChanged = onChanged;
    }

    void process() {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        worker.execute(() -> {
            SmsRepository smsRepo = new SmsRepository(context);
            PrefsManager prefs = new PrefsManager(context);

            List<SmsMessage> pending = smsRepo.getPendingMessages();
            for (SmsMessage message : pending) {
                MessageValidator.ValidationResult result =
                        MessageValidator.validate(message.getMessageText());
                if (!result.isValid()) {
                    smsRepo.updateMessageStatus(message.getId(), SmsMessage.STATUS_REJECTED);
                }
            }

            notifyDashboardChanged();

            if (prefs.isAutoSendOnStart() && !pending.isEmpty()) {
                dispatchPendingMessages(smsRepo, prefs);
            }
            worker.shutdown();
        });
    }

    private void dispatchPendingMessages(SmsRepository repo, PrefsManager prefs) {
        String apiKey = prefs.getApiKey();
        String username = prefs.getUsername();
        String senderId = prefs.getSenderId();

        if (apiKey.isEmpty()) return;

        AfricaTalkingService service = new AfricaTalkingService();
        service.useSandbox(prefs.isUseSandbox());

        GroupRepository groupRepo = new GroupRepository(context);
        List<SmsMessage> pending = repo.getPendingMessages();

        for (SmsMessage message : pending) {
            List<com.smarternow.bulkmessaging.model.Contact> contacts;
            if (SmsMessage.TARGET_ALL.equals(message.getTargetType())) {
                contacts = groupRepo.getAllContacts();
            } else {
                contacts = groupRepo.getContactsByGroup(message.getTargetGroupId());
            }

            if (contacts.isEmpty()) {
                repo.updateMessageStatusAndResponse(message.getId(),
                        SmsMessage.STATUS_FAILED, "No contacts found for target.");
                notifyDashboardChanged();
                continue;
            }

            List<String> numbers = new ArrayList<>();
            for (com.smarternow.bulkmessaging.model.Contact contact : contacts) {
                numbers.add(MessageUtil.normalizePhone(contact.getPhoneNumber()));
            }

            final long messageId = message.getId();
            if (repo.getRecipients(messageId).isEmpty()) {
                repo.createRecipientRecords(messageId, contacts);
            }

            service.sendBulkSms(apiKey, username, senderId, numbers,
                    message.getMessageText(), new AfricaTalkingService.SmsCallback() {
                @Override
                public void onSuccess(JSONObject response) {
                    persistResult(repo, messageId, () -> {
                        repo.persistGatewayResults(messageId, response);
                        int sent = repo.getRecipientSentCount(messageId);
                        int unknown = repo.getRecipientUnknownCount(messageId);
                        String status = sent == contacts.size()
                                ? SmsMessage.STATUS_ACCEPTED
                                : (sent > 0 || unknown > 0
                                    ? SmsMessage.STATUS_PARTIAL : SmsMessage.STATUS_FAILED);
                        repo.updateMessageStatusAndResponse(messageId, status, response.toString());
                    });
                }

                @Override
                public void onRejected(String errorMessage) {
                    persistResult(repo, messageId, () -> {
                        repo.markPendingRecipients(SmsRecipient.STATUS_FAILED, messageId, errorMessage);
                        repo.updateMessageStatusAndResponse(messageId,
                                SmsMessage.STATUS_FAILED, errorMessage);
                    });
                }

                @Override
                public void onUncertain(String errorMessage) {
                    persistResult(repo, messageId, () -> {
                        repo.markPendingRecipients(SmsRecipient.STATUS_UNKNOWN, messageId, errorMessage);
                        repo.updateMessageStatusAndResponse(messageId,
                                SmsMessage.STATUS_PARTIAL, errorMessage);
                    });
                }

                @Override
                public void onFailure(String errorMessage) {
                    onUncertain(errorMessage);
                }
            });
        }
    }

    private void persistResult(SmsRepository repo, long messageId, Runnable persistence) {
        ExecutorService resultExecutor = Executors.newSingleThreadExecutor();
        resultExecutor.execute(() -> {
            try {
                persistence.run();
            } finally {
                resultExecutor.shutdown();
                notifyDashboardChanged();
            }
        });
    }

    private void notifyDashboardChanged() {
        if (onChanged != null) {
            mainHandler.post(onChanged);
        }
    }
}
