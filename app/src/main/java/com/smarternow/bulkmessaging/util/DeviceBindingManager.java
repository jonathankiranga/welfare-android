package com.smarternow.bulkmessaging.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import com.smarternow.bulkmessaging.database.AppDatabase;
import com.smarternow.bulkmessaging.model.TenantMetadata;

import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * DeviceBindingManager — binds each Android installation to exactly one tenant.
 * New installations register with a tenant-specific invitation code. The
 * migrated Kiriiti installation can recover its existing legacy binding.
 */
public class DeviceBindingManager {

    public interface BindingCallback {
        void onBound(String deviceToken, String tenantId, String tenantName);
        void onAlreadyBound(boolean canRequestOtp);
        void onFailure(String err);
    }
    public interface OtpCallback {
        void onSent();
        void onFailure(String err);
    }
    public interface TransferCallback {
        void onTransferred(String newToken);
        void onFailure(String err);
    }

    private final Context ctx;
    private final PrefsManager prefs;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();
    private final Handler main = new Handler(Looper.getMainLooper());

    public DeviceBindingManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = new PrefsManager(ctx);
    }

    @SuppressLint("HardwareIds")
    public String getOrCreateDeviceId() {
        String existing = prefs.getDeviceId();
        if (existing != null && !existing.isEmpty()) return existing;
        String androidId;
        try {
            androidId = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (Exception e) { androidId = "unknown"; }
        String id = UUID.randomUUID().toString() + "-" + androidId;
        prefs.setDeviceId(id);
        return id;
    }

    public void register(String registrationCode, BindingCallback cb) {
        String url = prefs.getPwaUrl().replaceAll("/api/?$", "") + "/api/device/register";
        String deviceId = getOrCreateDeviceId();
        JSONObject payload = new JSONObject();
        try {
            payload.put("device_id", deviceId);
            if (registrationCode != null && !registrationCode.trim().isEmpty()) payload.put("registration_code", registrationCode.trim());
        } catch (Exception e) { postFail(cb, e.getMessage()); return; }
        RequestBody body = RequestBody.create(payload.toString(), MediaType.parse("application/json"));
        Request req = new Request.Builder().url(url).post(body).header("Content-Type", "application/json").build();
        client.newCall(req).enqueue(new Callback() {
            @Override public void onFailure(Call c, IOException e) { postFail(cb, e.getMessage()); }
            @Override public void onResponse(Call c, Response r) throws IOException {
                String raw = r.body()!=null ? r.body().string() : "";
                if (r.isSuccessful()) {
                    try {
                        JSONObject root = new JSONObject(raw);
                        String token = root.optString("device_token", "");
                        JSONObject tenant = root.optJSONObject("tenant");
                        String tenantId = tenant != null ? tenant.optString("id", "") : "";
                        String tenantName = tenant != null ? tenant.optString("name", "") : "";
                        if (token.isEmpty() || tenantId.isEmpty() || tenantName.isEmpty())
                            throw new IllegalStateException("The server did not return a valid organisation binding. No local binding was saved.");
                        boolean legacyBinding = root.optBoolean("legacy_binding", false);
                        AppDatabase localDb = AppDatabase.getInstance(ctx);
                        TenantMetadata localTenant = localDb.tenantMetadataDao().getTenant();
                        if (localTenant != null && !tenantId.equals(localTenant.getTenantId()))
                            throw new IllegalStateException("This phone still contains data for another organisation. Clear the app data before registering it to this organisation.");
                        if (localTenant == null && !legacyBinding &&
                                (!localDb.contactDao().getAllContactsIncludingArchived().isEmpty() || !localDb.groupDao().getAllGroupsIncludingArchived().isEmpty()))
                            throw new IllegalStateException("This phone contains unassigned local contacts or groups. Clear the app data before registering it to a new organisation.");
                        prefs.setDeviceToken(token);
                        prefs.saveTenantIdentity(tenantId, tenantName);
                        prefs.setLegacyTenantBinding(legacyBinding);
                        prefs.setDeviceBound(true);
                        postBound(cb, token, tenantId, tenantName);
                    } catch (Exception e) { postFail(cb, e.getMessage()); }
                } else if (r.code()==409) {
                    try {
                        JSONObject error = new JSONObject(raw);
                        if ("DEVICE_ALREADY_BOUND".equals(error.optString("code"))) postAlreadyBound(cb, error.optBoolean("canRequestOtp", false));
                        else postFail(cb, error.optString("error", raw));
                    } catch (Exception e) { postFail(cb, raw); }
                } else postFail(cb, raw);
            }
        });
    }
    public void requestOtp(OtpCallback cb){
        String url = prefs.getPwaUrl().replaceAll("/api/?$", "") + "/api/device/request-otp";
        String deviceId = getOrCreateDeviceId();
        RequestBody body = RequestBody.create("{\"device_id\":\""+deviceId+"\"}", MediaType.parse("application/json"));
        Request req = new Request.Builder().url(url).post(body)
                .header("Content-Type","application/json").build();
        client.newCall(req).enqueue(new Callback() {
            @Override public void onFailure(Call c, IOException e){ postOtpFail(cb,e.getMessage());}
            @Override public void onResponse(Call c, Response r) throws IOException{
                if(r.isSuccessful()) postOtpSent(cb); else postOtpFail(cb, r.body()!=null?r.body().string():"error");
            }
        });
    }

    public void transfer(String otp, TransferCallback cb){
        String url = prefs.getPwaUrl().replaceAll("/api/?$", "") + "/api/device/transfer";
        String deviceId = getOrCreateDeviceId();
        RequestBody body = RequestBody.create("{\"device_id\":\""+deviceId+"\",\"otp\":\""+otp+"\"}", MediaType.parse("application/json"));
        Request req = new Request.Builder().url(url).post(body)
                .header("Content-Type","application/json").build();
        client.newCall(req).enqueue(new Callback(){
            @Override public void onFailure(Call c, IOException e){ postTransferFail(cb,e.getMessage());}
            @Override public void onResponse(Call c, Response r) throws IOException{
                String raw=r.body()!=null?r.body().string():"";
                if(r.isSuccessful()){
                    try{ JSONObject root=new JSONObject(raw); String t=root.optString("device_token"); JSONObject tenant=root.optJSONObject("tenant"); if(tenant==null||tenant.optString("id","").isEmpty()) throw new IllegalStateException("The server did not return tenant identity."); prefs.setDeviceToken(t); prefs.saveTenantIdentity(tenant.optString("id"),tenant.optString("name","")); prefs.setLegacyTenantBinding(false); prefs.setDeviceBound(true); postTransferred(cb,t);}catch(Exception e){postTransferFail(cb,e.getMessage());}
                } else postTransferFail(cb, raw);
            }
        });
    }

    private void postBound(BindingCallback cb,String t,String tenantId,String tenantName){ main.post(()->cb.onBound(t,tenantId,tenantName));}
    private void postAlreadyBound(BindingCallback cb,boolean canRequestOtp){ main.post(()->cb.onAlreadyBound(canRequestOtp));}
    private void postFail(BindingCallback cb,String e){ main.post(()->cb.onFailure(e));}
    private void postOtpSent(OtpCallback cb){ main.post(cb::onSent);}
    private void postOtpFail(OtpCallback cb,String e){ main.post(()->cb.onFailure(e));}
    private void postTransferred(TransferCallback cb,String t){ main.post(()->cb.onTransferred(t));}
    private void postTransferFail(TransferCallback cb,String e){ main.post(()->cb.onFailure(e));}
}