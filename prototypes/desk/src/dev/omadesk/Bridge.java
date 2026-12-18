package dev.omadesk;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Bridge extends ContentProvider {
    @Override public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != 2000 && uid != 0) return null;
        Bundle r = new Bundle();
        if (method.equals("shell")) {
            Link.attach(extras.getBinder("shell"));
            r.putBinder("app", Link.token);
            return r;
        }
        String[] out = { "no desk" };
        CountDownLatch done = new CountDownLatch(1);
        Link.main.post(() -> {
            try {
                Desk d = Desk.current;
                out[0] = d == null ? (method.equals("state") ? "shell=" + Link.up() + " desk=none" : "no desk") : d.command(method, arg == null ? "" : arg);
            } catch (Throwable e) {
                out[0] = e.toString();
            }
            done.countDown();
        });
        try { done.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        r.putString("out", out[0]);
        return r;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
