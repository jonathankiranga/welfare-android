package com.smarternow.bulkmessaging.service;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;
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
                                        String remoteId=co.optString("remoteId");
                                        String name=co.optString("name");
                                        String phone=co.optString("phoneNumber");
                                        Object groupValue=co.opt("groupRemoteId");
                                        String grId=(groupValue==null || JSONObject.NULL.equals(groupValue)) ? "" : String.valueOf(groupValue);
                                        long updatedAt=co.optLong("updatedAt", System.currentTimeMillis());
                                        boolean archived=co.optInt("archived",0)==1;
                                        Contact existing=db.contactDao().getContactByRemoteId(remoteId);
                                        long localGroupId=-1;
                                        if(grId!=null && !grId.isEmpty()){
                                            Group gg=db.groupDao().getGroupByRemoteId(grId);
                                            if(gg!=null) localGroupId=gg.getId();
                                        }
                                        if(existing!=null){
                                            if(updatedAt > existing.getUpdatedAt()){
                                                existing.setName(name); existing.setPhoneNumber(phone);
                                                existing.setGroupId(localGroupId);
                                                existing.setGroupRemoteId(grId.isEmpty()?null:grId);
                                                existing.setUpdatedAt(updatedAt); existing.setArchived(archived);
                                                db.contactDao().update(existing);
                                            }
                                        } else {
                                            if(localGroupId==-1 && grId!=null){
                                                // group not yet created, skip or create placeholder
                                                Group pg=new Group(grId,"Unknown","",updatedAt,false);
                                                localGroupId=db.groupDao().insert(pg);
                                            }
                                            Contact nc=new Contact(remoteId,name,phone,localGroupId,grId.isEmpty()?null:grId,updatedAt,archived);
                                            db.contactDao().insert(nc);
                                        }
                                    }
                                }
                            } catch(Exception e){ throw new RuntimeException(e); }
                        });
                        prefs.setLegacyTenantBinding(false);
                        prefs.setLastPwaSync(System.currentTimeMillis());
                        postOk(cb, "Pulled "+ (groups!=null?groups.length():0)+" groups, "+(contacts!=null?contacts.length():0)+" contacts for "+prefs.getTenantName());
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


    /**
     * Uploads phone-native contacts to the currently bound welfare organisation.
     * The user must explicitly start this operation and grant READ_CONTACTS.
     * The server matches by normalised phone number within this tenant.
     */
    public void importPhoneContacts(SyncCallback cb){
        if(!prefs.hasTenantBinding()){
            postFail(cb,"This phone is not registered to a welfare organisation.");
            return;
        }
        if(ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS)!=PackageManager.PERMISSION_GRANTED){
            postFail(cb,"Allow Contacts permission, then try the import again.");
            return;
        }
        exec.execute(()->{
            JSONArray contacts=new JSONArray();
            java.util.HashSet<String> seen=new java.util.HashSet<>();
            Cursor cursor=null;
            try{
                String[] projection={
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                };
                cursor=ctx.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,null,null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME+" ASC"
                );
                if(cursor==null) throw new IOException("The phone contacts list could not be read.");
                int nameIndex=cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                int phoneIndex=cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                while(cursor.moveToNext() && contacts.length()<2000){
                    String name=nameIndex>=0?cursor.getString(nameIndex):"";
                    String phone=phoneIndex>=0?cursor.getString(phoneIndex):"";
                    if(phone==null || phone.trim().isEmpty()) continue;
                    String key=phone.replaceAll("[^0-9]","");
                    if(key.length()<9 || !seen.add(key)) continue;
                    JSONObject item=new JSONObject();
                    item.put("name",name==null?"":name.trim());
                    item.put("phoneNumber",phone.trim());
                    contacts.put(item);
                }
                if(contacts.length()==0){
                    postOk(cb,"No phone contacts with valid-looking phone numbers were found.");
                    return;
                }
                JSONObject payload=new JSONObject();
                payload.put("contacts",contacts);
                RequestBody body=RequestBody.create(payload.toString(),MediaType.parse("application/json"));
                Request request=new Request.Builder()
                    .url(base()+"/api/contacts/import-phone")
                    .post(body)
                    .header("X-Device-Token",prefs.getDeviceToken())
                    .header("Content-Type","application/json")
                    .build();
                client.newCall(request).enqueue(new Callback(){
                    @Override public void onFailure(Call call,IOException error){
                        postFail(cb,"Phone contacts were not uploaded: "+error.getMessage()+". You can safely retry.");
                    }
                    @Override public void onResponse(Call call,Response response)throws IOException{
                        String raw=response.body()!=null?response.body().string():"";
                        if(!response.isSuccessful()){
                            postFail(cb,"Phone contacts were not uploaded: "+raw);
                            return;
                        }
                        try{
                            JSONObject result=new JSONObject(raw);
                            postOk(cb,"Phone import complete: "+result.optInt("imported")+" new, "
                                +result.optInt("updated")+" updated, "
                                +result.optInt("duplicates")+" unchanged, "
                                +result.optInt("invalid")+" invalid.");
                        }catch(Exception parseError){
                            postFail(cb,"The server response could not be read. Check the PWA contacts list before retrying.");
                        }
                    }
                });
            }catch(Exception error){
                postFail(cb,"Could not read phone contacts: "+error.getMessage());
            }finally{
                if(cursor!=null) cursor.close();
            }
        });
    }

    private void postOk(SyncCallback cb,String m){ main.post(()->cb.onSuccess(m));}
    private void postFail(SyncCallback cb,String e){ main.post(()->cb.onFailure(e));}
}