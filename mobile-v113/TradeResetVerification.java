package com.pulseforge.xmobile;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TradeResetVerification extends Instrumentation {
    private static final String DEVICE_ID = "mobile-a56";
    private static final String[] TRADE_TABLES = {"trade_records", "drop_trade_records", "trade_outcomes", "drop_trade_outcomes"};
    private static final String FROM = "실제매매 기록 전체 초기화";
    private String phase;
    private Context app;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args.getString("phase");
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        app = getTargetContext();
        try (PulseDb db = new PulseDb(app)) {
            if ("seed".equals(phase)) seed(db);
            else if ("verify".equals(phase)) verify(db);
            else throw new AssertionError("Unknown phase");
            report.putString("stream", "\nPFX_VERIFY_OK " + phase + "\n");
            finish(Activity.RESULT_OK, report);
        } catch (Throwable e) {
            report.putString("stream", "\n" + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void seed(PulseDb db) throws Exception {
        check(app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode() == 56, "seed build version");
        long now = System.currentTimeMillis()/1000;
        long a = db.importCoreEvent(event("SURGE", "old-surge-a", "ONEUSDT", 101, now)).localId;
        long b = db.importCoreEvent(event("SURGE", "old-surge-b", "TWOUSDT", 102, now)).localId;
        long c = db.importCoreEvent(event("DROP", "old-drop-a", "THREEUSDT", 103, now)).localId;
        long d = db.importCoreEvent(event("DROP", "old-drop-b", "FOURUSDT", 104, now)).localId;
        check(a > 0 && b > 0 && c > 0 && d > 0, "alert fixtures");
        db.saveTrade(a, "ONEUSDT", "SHORT", 20, 100, now-3600, null, null);
        db.saveTrade(b, "TWOUSDT", "LONG", 20, 100, now-3600, 110.0, now-1000);
        db.saveDropTrade(c, "THREEUSDT", "LONG", 20, 100, now-3600, null, null);
        db.saveDropTrade(d, "FOURUSDT", "SHORT", 20, 100, now-3600, 90.0, now-1000);
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.execSQL("INSERT INTO trade_outcomes(alert_id,horizon_min,evaluated_ts) VALUES(?,15,?)",new Object[]{b,now});
        sql.execSQL("INSERT INTO drop_trade_outcomes(signal_id,horizon_min,evaluated_ts) VALUES(?,15,?)",new Object[]{d,now});
        sql.execSQL("INSERT INTO alert_feedback(alert_id,rating,rated_ts) VALUES(?,1,?)",new Object[]{a,now});
        sql.execSQL("INSERT INTO drop_feedback(signal_id,rating,rated_ts) VALUES(?,-1,?)",new Object[]{c,now});
        sql.execSQL("INSERT INTO alert_outcomes(alert_id,horizon_min,evaluated_ts) VALUES(?,5,?)",new Object[]{a,now});
        sql.execSQL("INSERT INTO drop_outcomes(signal_id,horizon_min,evaluated_ts) VALUES(?,5,?)",new Object[]{c,now});
        sql.execSQL("INSERT INTO scans(ts,symbol,price) VALUES(?,'LEARNUSDT',105)",new Object[]{now});
        sql.execSQL("INSERT INTO surge_events(id,symbol,event_ts,event_price,low_ts,low_price,rise_pct,trigger_pct,created_ts) VALUES(1,'LEARNUSDT',?,105,?,100,5,5,?)",new Object[]{now,now-60,now});
        sql.execSQL("INSERT INTO lead_templates(event_id,symbol,ts,minutes_before,price,future_gain_pct) VALUES(1,'LEARNUSDT',?,1,100,5)",new Object[]{now-60});
        db.saveCoreLease(DEVICE_ID,201,250,205);
        long fallback = db.importCoreEvent(event("SURGE","fallback-queued","FALLBACKUSDT",201,now)).localId;
        db.setAlertCanonical(fallback,201,"fallback-queued","FALLBACK_PENDING");
        db.enqueueFallback("fallback-queued",201,"SURGE",fallback,"{}");
        app.getSharedPreferences("ui_state",0).edit().putInt("HIST_VIEW_INDEX",4)
            .putBoolean("HIST_VIEW_FILTER_V1",true).putInt("HIST_ENGINE_MODE",0)
            .putString("HIST_SYMBOL_SEARCH","ONEUSDT").commit();
        app.getSharedPreferences("settings",0).edit().putBoolean("PFX_VERIFICATION_MARKER",true).commit();
        app.getSharedPreferences("core_state",0).edit().putString("mode","SERVER").putString("primary_mode","PRIMARY").putLong("feed_seq",100).commit();
        app.getSharedPreferences("pfx_verification",0).edit().putLong("ts",now).putLong("sale_id",b).commit();
        verifyCounts(db,2,1);
    }

    private void verify(PulseDb db) throws Exception {
        check(app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode() == 57,"upgrade build version");
        check(app.getSharedPreferences("settings",0).getBoolean("PFX_VERIFICATION_MARKER",false),"settings after upgrade");
        check(CoreClient.LAN_URL.equals("http://192.168.0.23:8765") && CoreClient.TAILSCALE_URL.equals("http://100.126.21.94:8765"),"MainPC addresses");
        verifyCounts(db,2,1);
        long ts=app.getSharedPreferences("pfx_verification",0).getLong("ts",0);
        long saleId=app.getSharedPreferences("pfx_verification",0).getLong("sale_id",0);
        Activity history = startActivitySync(new Intent(app,AlertHistoryActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            check(app.getSharedPreferences("ui_state",0).getString("HIST_SYMBOL_SEARCH","").equals("ONEUSDT"),"active restrictive history filter");
            click(FROM);
            awaitNode("실제매매 4건(보유 중 2건, 종료 2건)");
            click("취소");
            verifyCounts(db,2,1);
            click(FROM);
            awaitNode("실제매매 4건(보유 중 2건, 종료 2건)");
            click("전체 삭제");
            long deadline=SystemClock.elapsedRealtime()+10000;
            while(count(db,"trade_records")!=0&&SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(100);
            verifyCounts(db,0,0);
            awaitNode("표시 0건");
            check(app.getSharedPreferences("ui_state",0).getString("HIST_SYMBOL_SEARCH","").equals("ONEUSDT"),"history filter retained");
            check(count(db,"alerts")==3 && count(db,"drop_signals")==2,"original alert history");
            check(db.alertByAlertNo(101)!=null && db.dropByAlertNo(103)!=null,"global alert numbers");
            check(count(db,"alert_feedback")==1 && count(db,"drop_feedback")==1,"feedback");
            check(count(db,"alert_outcomes")==1 && count(db,"drop_outcomes")==1,"prediction outcome data");
            check(count(db,"scans")==1 && count(db,"surge_events")==1 && count(db,"lead_templates")==1,"learning data");
            check(db.coreLease(DEVICE_ID).nextNo==205 && db.pendingCoreQueueCount()==1,"FALLBACK queue and lease");
            staleOutcome(db,saleId,ts);
            db.confirmFallbackBatch(db.pendingCoreQueue(10));
            replayCoreFeed(db,ts);
            verifyCounts(db,0,0);
            check(db.alertByAlertNo(101)!=null && db.alertByAlertNo(106)!=null,"replayed and fresh alerts");
            db.saveTrade(saleId,"TWOUSDT","LONG",20,100,ts-3600,null,null);
            check(db.trade(saleId)!=null,"new explicit trade can be recorded");
        } finally { runOnMainSync(history::finish); }
    }

    private void staleOutcome(PulseDb db,long id,long now) throws Exception {
        Method insert=PulseDb.class.getDeclaredMethod("insertTradeOutcome",SQLiteDatabase.class,boolean.class,ContentValues.class,String.class,String.class,double.class,long.class);
        insert.setAccessible(true);
        ContentValues v=new ContentValues();
        v.put("alert_id",id);v.put("horizon_min",15);v.put("evaluated_ts",now);
        for(String k:new String[]{"end_price","return_pct","max_favorable_pct","max_adverse_pct"})v.put(k,1.0);
        Object added=insert.invoke(db,db.getWritableDatabase(),false,v,"TWOUSDT","LONG",110.0,now-1000);
        check(Boolean.FALSE.equals(added),"in-flight trade evaluation must not recreate deleted outcomes");
    }

    private void replayCoreFeed(PulseDb db,long now) throws Exception {
        JSONObject old=event("SURGE","old-surge-a","ONEUSDT",101,now);
        old.getJSONObject("payload").put("trade_records",new JSONArray().put(new JSONObject().put("status","OPEN")));
        JSONObject drop=event("DROP","old-drop-a","THREEUSDT",103,now);
        JSONObject fresh=event("SURGE","new-surge-f","FRESHUSDT",106,now);
        byte[] payload=new JSONObject().put("events",new JSONArray().put(old).put(drop).put(fresh)).toString().getBytes(StandardCharsets.UTF_8);
        try(ServerSocket listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
            listener.setSoTimeout(6000);
            FutureTask<String> server=new FutureTask<>(()->{
                try(Socket socket=listener.accept()){
                    socket.setSoTimeout(4000);
                    BufferedReader input=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                    String request=input.readLine();
                    for(String line;(line=input.readLine())!=null&&!line.isEmpty();){ }
                    OutputStream out=socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+payload.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(payload);out.flush();
                    return request;
                }
            });
            new Thread(server,"pfx-test-core").start();
            Field readUrl=CoreClient.class.getDeclaredField("activeReadUrl");
            readUrl.setAccessible(true);
            Object previous=readUrl.get(null);
            try{
                readUrl.set(null,"http://127.0.0.1:"+listener.getLocalPort());
                check(new CoreBridge(app,db).pullPrimaryEvents().size()==3,"Core event feed replay");
                check(server.get(8,TimeUnit.SECONDS).startsWith("GET /events/feed?after_seq=100&limit=100 "),"actual sync request");
            }finally{readUrl.set(null,previous);}
        }
    }

    private JSONObject event(String type,String uuid,String symbol,long number,long ts)throws Exception{
        JSONObject payload=new JSONObject().put("ts",ts).put("symbol",symbol).put("score",87).put("price",100)
            .put("stage","DROP".equals(type)?"REVERSAL":"PRIME");
        return new JSONObject().put("event_uuid",uuid).put("alert_no",number).put("seq",number).put("event_type",type).put("payload",payload);
    }

    private void click(String text){
        AccessibilityNodeInfo node=awaitNode(text);
        while(node!=null&&!node.isClickable())node=node.getParent();
        check(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"click "+text);
        waitForIdleSync();
    }

    private AccessibilityNodeInfo awaitNode(String text){
        long deadline=SystemClock.elapsedRealtime()+15000;
        while(SystemClock.elapsedRealtime()<deadline){
            AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
            if(root!=null){
                for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(text)){
                    if(node.isVisibleToUser()&&node.getText()!=null&&node.getText().toString().contains(text))return node;
                }
            }
            SystemClock.sleep(200);
        }
        throw new AssertionError("Missing UI text: "+text);
    }

    private static long count(PulseDb db,String table){return DatabaseUtils.queryNumEntries(db.getReadableDatabase(),table);}
    private static void verifyCounts(PulseDb db,int records,int outcomes){
        for(int i=0;i<TRADE_TABLES.length;i++)check(count(db,TRADE_TABLES[i])==(i<2?records:outcomes),"count of "+TRADE_TABLES[i]);
    }
    private static void check(boolean pass,String label){if(!pass)throw new AssertionError(label);}
}
