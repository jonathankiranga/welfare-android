package com.smarternow.bulkmessaging.model;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

/** The Room database is bound to one organisation at a time. */
@Entity(tableName = "tenant_metadata")
public class TenantMetadata {
    @PrimaryKey
    private int id;
    private String tenantId;
    private String tenantName;
    private long boundAt;

    public TenantMetadata(int id, String tenantId, String tenantName, long boundAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.tenantName = tenantName;
        this.boundAt = boundAt;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getTenantName() { return tenantName; }
    public void setTenantName(String tenantName) { this.tenantName = tenantName; }
    public long getBoundAt() { return boundAt; }
    public void setBoundAt(long boundAt) { this.boundAt = boundAt; }
}
