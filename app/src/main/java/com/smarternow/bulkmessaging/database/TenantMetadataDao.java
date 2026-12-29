package com.smarternow.bulkmessaging.database;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.smarternow.bulkmessaging.model.TenantMetadata;

@Dao
public interface TenantMetadataDao {
    @Query("SELECT * FROM tenant_metadata WHERE id = 1 LIMIT 1")
    TenantMetadata getTenant();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void save(TenantMetadata metadata);
}
