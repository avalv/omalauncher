package dev.omadesk;

import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

final class Link {
    static final Binder token = new Binder();
    static volatile IBinder shell;
    static Runnable onChange;
    static final Handler main = new Handler(Looper.getMainLooper());

    static void attach(IBinder b) {
        shell = b;
        try {
            b.linkToDeath(() -> { shell = null; changed(); }, 0);
        } catch (Exception e) {
            shell = null;
        }
        changed();
    }

    static void changed() {
        Runnable r = onChange;
        if (r != null) main.post(r);
    }

    static boolean up() {
        IBinder b = shell;
        return b != null && b.isBinderAlive();
    }

    interface Writer { void write(Parcel p); }

    static Parcel call(int code, Writer w, boolean oneway) {
        IBinder b = shell;
        if (b == null) return null;
        Parcel in = Parcel.obtain();
        Parcel out = oneway ? null : Parcel.obtain();
        try {
            w.write(in);
            b.transact(code, in, out, oneway ? IBinder.FLAG_ONEWAY : 0);
            return out;
        } catch (Exception e) {
            if (out != null) out.recycle();
            return null;
        } finally {
            in.recycle();
        }
    }

    static int create(Surface s, int w, int h, int dpi) {
        Parcel r = call(Shell.CREATE, p -> { s.writeToParcel(p, 0); p.writeInt(w); p.writeInt(h); p.writeInt(dpi); }, false);
        if (r == null) return -1;
        int id = r.readInt();
        r.recycle();
        return id;
    }

    static void surface(int id, Surface s) {
        call(Shell.SURFACE, p -> { p.writeInt(id); if (s == null) p.writeInt(0); else { p.writeInt(1); s.writeToParcel(p, 0); } }, true);
    }

    static void resize(int id, int w, int h, int dpi) {
        call(Shell.RESIZE, p -> { p.writeInt(id); p.writeInt(w); p.writeInt(h); p.writeInt(dpi); }, true);
    }

    static void release(int id) {
        call(Shell.RELEASE, p -> p.writeInt(id), true);
    }

    static String launch(int id, String component) {
        Parcel r = call(Shell.LAUNCH, p -> { p.writeInt(id); p.writeString(component); }, false);
        if (r == null) return "no shell";
        String s = r.readString();
        r.recycle();
        return s;
    }

    static boolean audio(int device) {
        Parcel r = call(Shell.AUDIO_SET, p -> p.writeInt(device), false);
        if (r == null) return false;
        boolean ok = r.readInt() == 1;
        r.recycle();
        return ok;
    }

    static boolean panel(boolean on) {
        Parcel r = call(Shell.PANEL, p -> p.writeInt(on ? 1 : 0), false);
        if (r == null) return false;
        boolean ok = r.readInt() == 1;
        r.recycle();
        return ok;
    }

    static int[] preferredType = { -1 };

    static String preferred() {
        Parcel r = call(Shell.AUDIO_GET, p -> { }, false);
        if (r == null) { preferredType[0] = -1; return null; }
        preferredType[0] = r.readInt();
        String address = r.readString();
        r.recycle();
        return address;
    }

    static void event(int id, InputEvent e) {
        boolean motion = e instanceof MotionEvent;
        call(motion ? Shell.MOTION : Shell.KEY, p -> { p.writeInt(id); if (motion) ((MotionEvent) e).writeToParcel(p, 0); else ((KeyEvent) e).writeToParcel(p, 0); }, true);
    }
}
