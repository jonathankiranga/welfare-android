package com.smarternow.bulkmessaging.activity;

import androidx.appcompat.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.smarternow.bulkmessaging.R;
import com.smarternow.bulkmessaging.adapter.MessageHistoryAdapter;
import com.smarternow.bulkmessaging.model.SmsMessage;
import com.smarternow.bulkmessaging.model.SmsRecipient;
import com.smarternow.bulkmessaging.service.AfricaTalkingService;
import com.smarternow.bulkmessaging.util.PrefsManager;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import com.smarternow.bulkmessaging.repository.SmsRepository;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows every SMS record: accepted, sent, rejected, failed and pending.
 * Tapping a message reveals its full body and the gateway response.
 */
public class MessageHistoryActivity extends AppCompatActivity {

    private RecyclerView rvMessages;
    private TextView tvEmptyState;
    private MaterialButton btnClearAll;

    private SmsRepository smsRepo;
    private MessageHistoryAdapter adapter;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_message_history);

        smsRepo = new SmsRepository(this);

        rvMessages = findViewById(R.id.rvMessages);
        tvEmptyState = findViewById(R.id.tvEmptyState);
        btnClearAll = findViewById(R.id.btnClearHistory);

        adapter = new MessageHistoryAdapter(this::showMessageDetail, this::retryFailedRecipients);
        rvMessages.setLayoutManager(new LinearLayoutManager(this));
        rvMessages.setAdapter(adapter);

        loadMessages();

        btnClearAll.setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle("Clear message history?")
                    .setMessage("All records will be removed permanently.")
                    .setPositiveButton("Clear", (dialog, which) -> {
                        executor.execute(() -> {
                            smsRepo.clearHistory();
                            loadMessages();
                        });
                    })
                    .setNegativeButton(getString(R.string.dialog_negative_cancel), null)
                    .show();
        });
    }

    private void loadMessages() {
        executor.execute(() -> {
            final List<SmsMessage> messages = smsRepo.getAllMessages();
            final Map<Long, Integer> retryable = new HashMap<>();
            for (SmsMessage message : messages) retryable.put(message.getId(), smsRepo.getRecipientFailedCount(message.getId()));
            runOnUiThread(() -> {
                adapter.submitMessages(messages, retryable);
                if (messages == null || messages.isEmpty()) {
                    tvEmptyState.setVisibility(View.VISIBLE);
                    rvMessages.setVisibility(View.GONE);
                    btnClearAll.setEnabled(false);
                } else {
                    tvEmptyState.setVisibility(View.GONE);
                    rvMessages.setVisibility(View.VISIBLE);
                    btnClearAll.setEnabled(true);
                }
            });
        });
    }


    private void retryFailedRecipients(SmsMessage message) {
        new AlertDialog.Builder(this)
                .setTitle("Retry failed recipients?")
                .setMessage("Only recipients explicitly rejected by the gateway will be retried. Accepted and uncertain recipients will not be resent.")
                .setPositiveButton("Retry", (dialog, which) -> beginRetry(message))
                .setNegativeButton(getString(R.string.dialog_negative_cancel), null).show();
    }

    private void beginRetry(SmsMessage message) {
        executor.execute(() -> {
            List<SmsRecipient> claimed = smsRepo.claimFailedRecipientsForRetry(message.getId());
            if (claimed.isEmpty()) {
                runOnUiThread(() -> Toast.makeText(this, "No failed recipients are eligible for retry.", Toast.LENGTH_LONG).show());
                loadMessages();
                return;
            }
            PrefsManager prefs = new PrefsManager(this);
            String key = prefs.getApiKey();
            String username = prefs.getUsername();
            if (key == null || key.trim().isEmpty() || username == null || username.trim().isEmpty()) {
                for (SmsRecipient recipient : claimed) smsRepo.finishRetryRecipient(message.getId(), recipient.getPhoneNumber(), SmsRecipient.STATUS_FAILED, null, 0, "Retry not sent: gateway credentials are missing.");
                runOnUiThread(() -> Toast.makeText(this, "Configure gateway credentials before retrying.", Toast.LENGTH_LONG).show());
                loadMessages();
                return;
            }
            List<String> numbers = new ArrayList<>();
            for (SmsRecipient recipient : claimed) numbers.add(recipient.getPhoneNumber());
            AfricaTalkingService service = new AfricaTalkingService();
            service.useSandbox(prefs.isUseSandbox());
            ExecutorService resultExecutor = Executors.newSingleThreadExecutor();
            service.sendBulkSms(key, username, prefs.getSenderId(), numbers, message.getMessageText(),
                    new AfricaTalkingService.SmsCallback() {
                        @Override public void onSuccess(JSONObject response) {
                            resultExecutor.execute(() -> {
                                smsRepo.persistRetryResults(message.getId(), claimed, response);
                                finishRetryCampaign(message, response.toString());
                            });
                        }
                        @Override public void onRejected(String error) {
                            executor.execute(() -> {
                                for (SmsRecipient recipient : claimed) smsRepo.finishRetryRecipient(message.getId(), recipient.getPhoneNumber(), SmsRecipient.STATUS_FAILED, null, 0, error);
                                finishRetryCampaign(message, error);
                            });
                        }
                        @Override public void onUncertain(String error) {
                            executor.execute(() -> {
                                for (SmsRecipient recipient : claimed) smsRepo.finishRetryRecipient(message.getId(), recipient.getPhoneNumber(), SmsRecipient.STATUS_UNKNOWN, null, 0, error);
                                finishRetryCampaign(message, error);
                            });
                        }
                        @Override public void onFailure(String error) { onUncertain(error); }
                    });
        });
    }

    private void finishRetryCampaign(SmsMessage message, String response) {
        int sent = smsRepo.getRecipientSentCount(message.getId());
        int total = smsRepo.getRecipients(message.getId()).size();
        smsRepo.updateMessageStatusAndResponse(message.getId(), sent == total ? SmsMessage.STATUS_ACCEPTED : SmsMessage.STATUS_PARTIAL, response);
        if (!isFinishing() && !isDestroyed()) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, "Retry finished. Gateway acceptance is not handset delivery.", Toast.LENGTH_LONG).show();
                loadMessages();
            });
        }
    }

    private void showMessageDetail(SmsMessage message) {
        executor.execute(() -> {
            final List<SmsRecipient> recipients = smsRepo.getRecipients(message.getId());
            final int sent = smsRepo.getRecipientSentCount(message.getId());
            final int failed = smsRepo.getRecipientFailedCount(message.getId());

            StringBuilder body = new StringBuilder();
            body.append("Message:\n").append(message.getMessageText()).append("\n\n");
            body.append("Campaign status: ").append(message.getStatus()).append("\n");
            body.append("Target: ").append(message.getTargetGroupName()).append("\n");
            body.append("Recipients: ").append(message.getRecipientCount()).append("\n");
            body.append("Sent: ").append(sent).append("    Failed: ").append(failed).append("\n\n");

            if (recipients == null || recipients.isEmpty()) {
                body.append("No individual recipient results are available for this campaign.");
            } else {
                body.append("RECIPIENT RESULTS\n");
                for (SmsRecipient recipient : recipients) {
                    body.append("\n").append(recipient.getContactName())
                            .append(" — ").append(recipient.getPhoneNumber()).append("\n")
                            .append("Result: ").append(recipient.getStatus());
                    if (recipient.getFailureReason() != null
                            && !recipient.getFailureReason().trim().isEmpty()) {
                        body.append("\nReason: ").append(recipient.getFailureReason());
                    }
                    if (recipient.getGatewayMessageId() != null
                            && !recipient.getGatewayMessageId().trim().isEmpty()) {
                        body.append("\nGateway ID: ").append(recipient.getGatewayMessageId());
                    }
                    body.append("\n");
                }
            }

            if (message.getResponse() != null && !message.getResponse().isEmpty()) {
                body.append("\nGateway response:\n").append(message.getResponse());
            }

            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Message detail")
                    .setMessage(body.toString())
                    .setPositiveButton(getString(R.string.dialog_positive_ok), null)
                    .show());
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }
}