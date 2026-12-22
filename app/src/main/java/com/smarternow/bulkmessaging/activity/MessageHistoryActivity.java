package com.smarternow.bulkmessaging.activity;

import android.app.AlertDialog;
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

        adapter = new MessageHistoryAdapter(this::showMessageDetail);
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
            runOnUiThread(() -> {
                adapter.submitMessages(messages);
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