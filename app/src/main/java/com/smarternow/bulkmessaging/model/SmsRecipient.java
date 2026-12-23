package com.smarternow.bulkmessaging.model;

import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;
import androidx.room.Ignore;

@Entity(tableName = "sms_recipients",
        foreignKeys = @ForeignKey(entity = SmsMessage.class, parentColumns = "id",
                childColumns = "campaignId", onDelete = ForeignKey.CASCADE),
        indices = {@Index("campaignId"), @Index("phoneNumber")})
public class SmsRecipient {
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_UNKNOWN = "UNKNOWN";
    public static final String STATUS_RETRYING = "RETRYING";

    @PrimaryKey(autoGenerate = true)
    private long id;
    private long campaignId;
    private String contactName;
    private String phoneNumber;
    private String status;
    private String gatewayMessageId;
    private int gatewayStatusCode;
    private String failureReason;
    private long updatedAt;

    @Ignore
    public SmsRecipient(long campaignId, String contactName, String phoneNumber) {
        this(0, campaignId, contactName, phoneNumber, STATUS_PENDING,
                null, 0, null, System.currentTimeMillis());
    }

    // Full constructor used by Room when reading persisted recipient rows.
    public SmsRecipient(long id, long campaignId, String contactName, String phoneNumber,
                        String status, String gatewayMessageId, int gatewayStatusCode,
                        String failureReason, long updatedAt) {
        this.id = id;
        this.campaignId = campaignId;
        this.contactName = contactName;
        this.phoneNumber = phoneNumber;
        this.status = status;
        this.gatewayMessageId = gatewayMessageId;
        this.gatewayStatusCode = gatewayStatusCode;
        this.failureReason = failureReason;
        this.updatedAt = updatedAt;
    }

    public long getId() { return id; }
    public void setId(long id) { this.id = id; }
    public long getCampaignId() { return campaignId; }
    public String getContactName() { return contactName; }
    public String getPhoneNumber() { return phoneNumber; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getGatewayMessageId() { return gatewayMessageId; }
    public void setGatewayMessageId(String gatewayMessageId) { this.gatewayMessageId = gatewayMessageId; }
    public int getGatewayStatusCode() { return gatewayStatusCode; }
    public void setGatewayStatusCode(int gatewayStatusCode) { this.gatewayStatusCode = gatewayStatusCode; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
}
