package com.smarternow.bulkmessaging.adapter;

import androidx.core.content.ContextCompat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import java.util.HashMap;
import java.util.Map;

import androidx.annotation.NonNull;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.RecyclerView;

import com.smarternow.bulkmessaging.R;
import com.smarternow.bulkmessaging.model.SmsMessage;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MessageHistoryAdapter extends RecyclerView.Adapter<MessageHistoryAdapter.MessageViewHolder> {

    public interface OnMessageClickListener {
        void onMessageClick(SmsMessage message);
    }

    private final List<SmsMessage> messages = new ArrayList<>();
    private final OnMessageClickListener listener;
    public interface OnRetryClickListener { void onRetryClick(SmsMessage message); }
    private final OnRetryClickListener retryListener;
    private Map<Long, Integer> retryableCounts = new HashMap<>();
    private static final SimpleDateFormat dateFormat =
            new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault());

    public MessageHistoryAdapter(OnMessageClickListener listener, OnRetryClickListener retryListener) {
        this.listener = listener;
        this.retryListener = retryListener;
    }

    public void submitMessages(List<SmsMessage> newMessages, Map<Long, Integer> retryableCounts) {
        messages.clear();
        if (newMessages != null) messages.addAll(newMessages);
        this.retryableCounts = retryableCounts == null ? new HashMap<>() : new HashMap<>(retryableCounts);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public MessageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_message, parent, false);
        return new MessageViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull MessageViewHolder holder, int position) {
        SmsMessage message = messages.get(position);
        Integer retryCount = retryableCounts.get(message.getId());
        holder.bind(message, retryCount != null && retryCount > 0);
        holder.btnRetry.setOnClickListener(v -> { if (retryListener != null) retryListener.onRetryClick(message); });
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onMessageClick(message);
        });
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    static class MessageViewHolder extends RecyclerView.ViewHolder {

        private final CardView card;
        private final TextView tvMessage;
        private final TextView tvTarget;
        private final TextView tvStatus;
        private final TextView tvTime;
        private final TextView tvRecipients;
        private final MaterialButton btnRetry;

        MessageViewHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cardMessage);
            tvMessage = itemView.findViewById(R.id.tvMessageText);
            tvTarget = itemView.findViewById(R.id.tvMessageTarget);
            tvStatus = itemView.findViewById(R.id.tvMessageStatus);
            tvTime = itemView.findViewById(R.id.tvMessageTime);
            tvRecipients = itemView.findViewById(R.id.tvMessageRecipients);
            btnRetry = itemView.findViewById(R.id.btnRetryFailed);
        }

        void bind(SmsMessage message, boolean canRetry) {
            btnRetry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
            tvMessage.setText(message.getMessageText());
            tvTarget.setText(message.getTargetGroupName());
            tvRecipients.setText(itemView.getContext().getString(R.string.recipients_suffix, message.getRecipientCount()));
            tvTime.setText(dateFormat.format(new Date(message.getTimestamp())));
            tvStatus.setText(message.getStatus());

            int bg;
            switch (message.getStatus()) {
                case SmsMessage.STATUS_SENT:
                case SmsMessage.STATUS_ACCEPTED:
                    bg = ContextCompat.getColor(itemView.getContext(), R.color.validation_green);
                    break;
                case SmsMessage.STATUS_REJECTED:
                case SmsMessage.STATUS_FAILED:
                    bg = ContextCompat.getColor(itemView.getContext(), R.color.validation_red);
                    break;
                case SmsMessage.STATUS_PARTIAL:
                    bg = ContextCompat.getColor(itemView.getContext(), R.color.validation_amber);
                    break;
                default:
                    bg = ContextCompat.getColor(itemView.getContext(), R.color.validation_amber);
                    break;
            }
            tvStatus.setBackgroundColor(bg);
        }
    }
}