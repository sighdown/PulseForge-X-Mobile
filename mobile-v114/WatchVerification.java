package com.pulseforge.xmobile;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import org.json.JSONObject;

public final class WatchVerification extends Instrumentation {
    private String phase;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase = args.getString("phase");
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        Context app = getTargetContext();
        try (PulseDb db = new PulseDb(app)) {
            int version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode;
            SharedPreferences sp = app.getSharedPreferences("settings", 0);
            SharedPreferences runtime = app.getSharedPreferences("runtime", 0);
            if ("seed".equals(phase)) {
                check(version == 57, "original version");
                long now = System.currentTimeMillis() / 1000;
                JSONObject event = new JSONObject().put("event_uuid", "v114-update-fixture")
                        .put("alert_no", 219176).put("seq", 219176).put("event_type", "SURGE")
                        .put("payload", new JSONObject().put("ts", now).put("price", 101)
                                .put("symbol", "TESTUSDT").put("stage", "PRIME"));
                long row = db.importCoreEvent(event).localId;
                check(row > 0, "alert fixture");
                db.saveTrade(row, "TESTUSDT", "LONG", 20, 101, now - 60, null, null);
                db.saveCoreLease("mobile-a56", 218329, 219328, 219177);
                db.enqueueFallback("v114-update-fixture", 219176, "SURGE", row, "{}");
                db.getWritableDatabase().execSQL("INSERT INTO scans(ts,symbol,price) VALUES(?,'LEARNUSDT',105)", new Object[]{now});
                sp.edit().putString("watch_fixture", "v57-preserved").commit();
                runtime.edit().putBoolean("service_running", false).commit();
            } else {
                check(version == 58, "update version");
                check("v57-preserved".equals(sp.getString("watch_fixture", "")), "settings preserved");
                check(db.alertByAlertNo(219176) != null, "global alert number preserved");
                check(db.pendingCoreQueueCount() == 1, "FALLBACK queue preserved");
                check(android.database.DatabaseUtils.queryNumEntries(db.getReadableDatabase(), "trade_records") == 1, "trade preserved");
                check(android.database.DatabaseUtils.queryNumEntries(db.getReadableDatabase(), "scans") == 1, "learning input preserved");
                check(!WatchState.wanted(app), "legacy explicitly idle stays idle");
                // Drive the production transition logic without touching a real Core server.
                CoreBridge bridge = new CoreBridge(app, db);
                long now = System.currentTimeMillis();
                app.getSharedPreferences("core_state", 0).edit().putLong("fail_since_ms", 0).commit();
                check("WAITING".equals(bridge.markFailure(now, new Exception("test"))), "wait before FALLBACK");
                check("FALLBACK".equals(bridge.markFailure(now + CoreBridge.FAILOVER_MS, new Exception("test"))), "FALLBACK transition");
                bridge.markServerOk(now + CoreBridge.FAILOVER_MS + 1, new JSONObject().put("primary_mode", "PRIMARY"));
                check(bridge.receiverOnly(), "return to SERVER PRIMARY");
            }
            report.putString("stream", "\nPFX_WATCH_OK " + phase + "\n");
            finish(Activity.RESULT_OK, report);
        } catch (Throwable e) {
            report.putString("stream", "\n" + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
