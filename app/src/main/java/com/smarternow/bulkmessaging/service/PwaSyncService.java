package com.smarternow.bulkmessaging.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.smarternow.bulkmessaging.database.AppDatabase;
import com.smarternow.bulkmessaging.model.Contact;
import com.smarternow.bulkmessaging.model.Group;
import com.smarternow.bulkmessaging.model.TenantMetadata;
import com.smarternow.bulkmessaging.util.PrefsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * PwaSyncService — local-first contact backup and initial contact import.
 * Android remains usable offline; sync carries active and archived records by remoteId.
 * Pulls a full contact snapshot from /api/contacts.json and pushes via /api/contacts/upsert.
 */
public class PwaSyncService {

    public interface SyncCallback {
        void onSuccess(String msg);
        void onFailure(String err);
    }

    private final Context ctx;
    private final PrefsManager prefs;
    private final OkHttpClient client;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();

    public PwaSyncService(Context ctx){
        this.ctx = ctx.getApplicationContext();
        this.prefs = new PrefsManager(ctx);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    private String base(){ return prefs.getPwaUrl().replaceAll("/api/?$",""); }

    public void pull(SyncCallback cb){
        if (!prefs.hasTenantBinding()) { postFail(cb, "This installation is not bound to an organisation. Register it in Settings before syncing."); return; }
        // Always request the complete server contact snapshot; no since/checkpoint filter.
        String url = base() + "/api/contacts.json";
        Request req = new Request.Builder().url(url).get()
                .header("X-Device-Token", prefs.getDeviceToken())
                .build();
        client.newCall(req).enqueue(new Callback(){
            @Override public void onFailure(Call c, IOException e){ postFail(cb, e.getMessage());}
            @Override public void onResponse(Call c, Response r) throws IOException{
                String raw = r.body()!=null? r.body().string():"";
                if(!r.isSuccessful()){ postFail(cb, raw); return; }
                exec.execute(()->{
                    try{
                        JSONObject root=new JSONObject(raw);
                        JSONArray groups = root.optJSONArray("groups");
                        JSONArray contacts = root.optJSONArray("contacts");
                        if (groups == null || contacts == null) {
                            throw new IllegalStateException("PWA returned an incomplete contact response.");
                        }
                        JSONObject tenant = root.optJSONObject("tenant");
                        String serverTenantId = tenant != null ? tenant.optString("id", "") : "";
                        String localTenantId = prefs.getTenantId();
                        if (serverTenantId.isEmpty()) {
                            throw new SecurityException("PWA response has no tenant identity. No local data was changed.");
                        }
                        if (localTenantId.isEmpty() || !localTenantId.equals(serverTenantId)) {
                            throw new SecurityException("Organisation mismatch. This device is bound to a different organisation; no local data was changed.");
                        }
                        AppDatabase db = AppDatabase.getInstance(ctx);
                        db.runInTransaction(()->{
                            try{
                                TenantMetadata localTenant = db.tenantMetadataDao().getTenant();
                                if (localTenant == null) {
                                    boolean hasLocalData = !db.contactDao().getAllContactsIncludingArchived().isEmpty() || !db.groupDao().getAllGroupsIncludingArchived().isEmpty();
                                    if (hasLocalData && !prefs.isLegacyTenantBinding()) {
                                        throw new SecurityException("Existing local data has no organisation identity. It will not be assigned to a new tenant automatically.");
                                    }
                                    db.tenantMetadataDao().save(new TenantMetadata(1, serverTenantId, tenant.optString("name", prefs.getTenantName()), System.currentTimeMillis()));
                                } else if (!serverTenantId.equals(localTenant.getTenantId())) {
                                    throw new SecurityException("Local database belongs to a different organisation. No records were changed.");
                                }
                                if(groups!=null){
                                    for(int i=0;i<groups.length();i++){
                                        JSONObject g=groups.getJSONObject(i);
                                        String remoteId=g.optString("remoteId");
                                        String name=g.optString("name");
                                        String desc=g.optString("description","");
                                        long updatedAt=g.optLong("updatedAt", System.currentTimeMillis());
                                        boolean archived=g.optInt("archived",0)==1;
                                        Group existing=db.groupDao().getGroupByRemoteId(remoteId);
                                        if(existing!=null){
                                            if(updatedAt > existing.getUpdatedAt()){
                                                existing.setName(name); existing.setDescription(desc);
                                                existing.setUpdatedAt(updatedAt); existing.setArchived(archived);
                                                db.groupDao().update(existing);
                                            }
                                        } else {
                                            Group ng=new Group(remoteId,name,desc,updatedAt,archived);
                                            db.groupDao().insert(ng);
                                        }
                                    }
                                }
                                if(contacts!=null){
                                    for(int i=0;i<contacts.length();i++){
                                        JSONObject co=contacts.getJSONObject(i);
                                        String remoteId=co.optString("remoteId","").trim();
                                        String name=co.optString("name","");
                                        String phone=co.optString("phoneNumber","").trim();
                                        if(remoteId.isEmpty() || phone.isEmpty()){
                                            throw new IllegalStateException("PWA contact at row "+(i+1)+" has no remote ID or phone number. No partial sync was saved.");
                                        }
                                        JSONArray groupIds=co.optJSONArray("groupRemoteIds");
                                        java.util.List<String> remoteGroupIds=new java.util.ArrayList<>();
                                        if(groupIds!=null){
                                            for(int gi=0;gi<groupIds.length();gi++){
                                                String id=groupIds.optString(gi,"").trim();
                                                if(!id.isEmpty()&&!remoteGroupIds.contains(id))remoteGroupIds.add(id);
                                            }
                                        }else{
                                            Object groupValue=co.opt("groupRemoteId");
                                            String legacy=(groupValue==null||JSONObject.NULL.equals(groupValue))?"":String.valueOf(groupValue).trim();
                                            if(!legacy.isEmpty())remoteGroupIds.add(legacy);
                                        }
                                        long updatedAt=co.optLong("updatedAt",System.currentTimeMillis());
                                        boolean archived=co.optInt("archived",0)==1;
                                        Contact existing=db.contactDao().getContactByRemoteId(remoteId);
                                        // Reconcile a locally-created contact with the server identity by phone
                                        // instead of REPLACE-inserting and orphaning its existing memberships.
                                        if(existing==null)existing=db.contactDao().getContactByPhone(phone);
                                        java.util.List<Group> resolvedGroups=new java.util.ArrayList<>();
                                        for(String groupRemoteId:remoteGroupIds){
                                            Group gg=db.groupDao().getGroupByRemoteId(groupRemoteId);
                                            if(gg==null)throw new IllegalStateException("PWA contact refers to a group that was not included in the download. No partial sync was saved.");
                                            resolvedGroups.add(gg);
                                        }
                                        long localGroupId=resolvedGroups.isEmpty()?-1L:resolvedGroups.get(0).getId();
                                        String legacyGroupId=resolvedGroups.isEmpty()?null:resolvedGroups.get(0).getRemoteId();
                                        Contact target=existing;
                                        if(existing!=null){
                                            existing.setRemoteId(remoteId);
                                            if(updatedAt>=existing.getUpdatedAt()){
                                                existing.setName(name);
                                                existing.setPhoneNumber(phone);
                                                existing.setUpdatedAt(updatedAt);
                                                existing.setArchived(archived);
                                            }
                                            // Memberships are synchronised independently of contact field timestamps.
                                            existing.setGroupId(localGroupId);
                                            existing.setGroupRemoteId(legacyGroupId);
                                            db.contactDao().update(existing);
                                        }else{
                                            Contact nc=new Contact(remoteId,name,phone,localGroupId,legacyGroupId,updatedAt,archived);
                                            long insertedId=db.contactDao().insert(nc);
                                            nc.setId(insertedId);
                                            target=nc;
                                        }
                                        if(target!=null){
                                            db.contactDao().clearMemberships(target.getId());
                                            for(Group membershipGroup:resolvedGroups){
                                                db.contactDao().addMembership(new com.smarternow.bulkmessaging.model.ContactGroupMembership(target.getId(),membershipGroup.getId(),membershipGroup.getRemoteId()));
                                            }
                                        }
                                    }
                                }
                            } catch(Exception e){ throw new RuntimeException(e); }
                        });
                        int savedContacts=db.contactDao().getAllContactsIncludingArchived().size();
                        int activeContacts=db.contactDao().getActiveContactCount();
                        int savedGroups=db.groupDao().getAllGroupsIncludingArchived().size();
                        if(savedContacts < contacts.length()){
                            throw new IllegalStateException("PWA sent "+contacts.length()+" contacts, but only "+savedContacts+" are present in local storage. Sync was not reported as complete.");
                        }
                        prefs.setLegacyTenantBinding(false);
                        prefs.setLastPwaSync(System.currentTimeMillis());
                        postOk(cb, "Downloaded "+savedGroups+" groups and saved "+savedContacts+" contacts ("+activeContacts+" active) for "+prefs.getTenantName());
                    }catch(Exception e){ postFail(cb, e.getMessage());}
                });
            }
        });
    }

    public void pushAll(SyncCallback cb){
        if (!prefs.hasTenantBinding()) { postFail(cb, "This installation is not bound to an organisation. Register it in Settings before syncing."); return; }
        exec.execute(()->{
            try{
                AppDatabase db=AppDatabase.getInstance(ctx);
                TenantMetadata dbTenant=db.tenantMetadataDao().getTenant();
                if(dbTenant==null || !prefs.getTenantId().equals(dbTenant.getTenantId())) {
                    postFail(cb, "Local database organisation is not verified. Download the full organisation snapshot before uploading contacts.");
                    return;
                }
                // Groups are managed by the PWA. A device may update contacts
                // and their groupRemoteId, but cannot administer group records.
                JSONObject payload=new JSONObject();
                JSONArray jGroups=new JSONArray();
                JSONArray jContacts=new JSONArray();
                java.util.List<Contact> all = db.contactDao().getAllContactsIncludingArchived();
                for(Contact c: all){
                    JSONObject jo=new JSONObject();
                    jo.put("remoteId", c.getRemoteId()); jo.put("name", c.getName());
                    jo.put("phoneNumber", c.getPhoneNumber());
                    JSONArray membershipIds=new JSONArray();
                    for(com.smarternow.bulkmessaging.model.ContactGroupMembership membership:db.contactDao().getMemberships(c.getId())){
                        if(membership.groupRemoteId!=null&&!membership.groupRemoteId.isEmpty())membershipIds.put(membership.groupRemoteId);
                    }
                    jo.put("groupRemoteIds",membershipIds);
                    jo.put("groupRemoteId", c.getGroupRemoteId()==null ? JSONObject.NULL : c.getGroupRemoteId());
                    jo.put("updatedAt", c.getUpdatedAt()); jo.put("archived", c.isArchived()?1:0);
                    jContacts.put(jo);
                }
                payload.put("groups", jGroups); payload.put("contacts", jContacts);
                String url=base()+"/api/contacts/upsert";
                RequestBody body=RequestBody.create(payload.toString(), MediaType.parse("application/json"));
                Request req=new Request.Builder().url(url).post(body)
                        .header("X-Device-Token", prefs.getDeviceToken())
                        .header("Content-Type","application/json").build();
                client.newCall(req).enqueue(new Callback(){
                    @Override public void onFailure(Call c, IOException e){ postFail(cb,e.getMessage());}
                    @Override public void onResponse(Call c, Response r) throws IOException{
                        String raw=r.body()!=null?r.body().string():"";
                        if(r.isSuccessful()) postOk(cb,"Pushed "+jContacts.length()+" contacts; organisation groups remain managed by the PWA");
                        else postFail(cb, raw);
                    }
                });
            }catch(Exception e){ postFail(cb,e.getMessage());}
        });
    }


    private void postOk(SyncCallback cb,String m){ main.post(()->cb.onSuccess(m));}
    private void postFail(SyncCallback cb,String e){ main.post(()->cb.onFailure(e));}
}