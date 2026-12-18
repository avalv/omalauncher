package dev.omadesk;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

public class Shell {
    static final String AUTHORITY = "dev.omadesk.bridge";
    static final int CREATE = 1, SURFACE = 2, RESIZE = 3, RELEASE = 4, LAUNCH = 5, MOTION = 6, KEY = 7, PING = 8, EXIT = 9, AUDIO_SET = 10, AUDIO_GET = 11, PANEL = 12;
    static final int FLAGS = 1 | 8 | (1 << 6) | (1 << 8) | (1 << 10) | (1 << 11) | (1 << 12) | (1 << 14);

    static DisplayManager dm;
    static Object input;
    static Method inject;
    static Method setDisplay;
    static final Map<Integer, VirtualDisplay> displays = new HashMap<>();
    static volatile IBinder app;
    static android.media.AudioManager audio;
    static Object media;

    static volatile boolean panelOff;
    static IBinder panelToken;

    static IBinder internalPanel() throws Exception {
        if (panelToken != null) return panelToken;
        Object global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null);
        Object info = global.getClass().getMethod("getDisplayInfo", int.class).invoke(global, 0);
        Object address = info.getClass().getField("address").get(info);
        long id = (long) address.getClass().getMethod("getPhysicalDisplayId").invoke(address);
        Class<?> factory = Class.forName("com.android.internal.os.ClassLoaderFactory");
        Method create = factory.getDeclaredMethod("createClassLoader", String.class, String.class, String.class, ClassLoader.class, int.class, boolean.class, String.class);
        ClassLoader loader = (ClassLoader) create.invoke(null, "/system/framework/services.jar", null, null, ClassLoader.getSystemClassLoader(), 0, true, null);
        Class<?> control = loader.loadClass("com.android.server.display.DisplayControl");
        Method load = Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
        load.setAccessible(true);
        load.invoke(Runtime.getRuntime(), control, "android_servers");
        panelToken = (IBinder) control.getMethod("getPhysicalDisplayToken", long.class).invoke(null, id);
        log("internal panel " + id);
        return panelToken;
    }

    static void panel(boolean on) throws Exception {
        android.view.SurfaceControl.class.getMethod("setDisplayPowerMode", IBinder.class, int.class).invoke(null, internalPanel(), on ? 2 : 0);
        panelOff = !on;
        log("panel " + (on ? "on" : "off"));
    }

    static Object media() throws Exception {
        if (media != null) return media;
        java.util.List<?> all = (java.util.List<?>) android.media.AudioManager.class.getMethod("getAudioProductStrategies").invoke(null);
        android.media.AudioAttributes music = new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build();
        for (Object s : all)
            if ((boolean) s.getClass().getMethod("supportsAudioAttributes", android.media.AudioAttributes.class).invoke(s, music)) { media = s; break; }
        return media;
    }

    static void log(String s) { System.out.println(SystemClock.uptimeMillis() + " " + s); }

    static Context context() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        Field current = at.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Field system = at.getDeclaredField("mSystemThread");
        system.setAccessible(true);
        system.setBoolean(thread, true);
        Context sys = (Context) at.getDeclaredMethod("getSystemContext").invoke(thread);
        return new ContextWrapper(sys) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public AttributionSource getAttributionSource() { return new AttributionSource.Builder(2000).setPackageName("com.android.shell").build(); }
            @Override public Context getApplicationContext() { return this; }
        };
    }

    static String run(String cmd) {
        try {
            java.lang.Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes()).trim();
            p.waitFor();
            return out;
        } catch (Exception e) {
            return e.toString();
        }
    }

    static void send(InputEvent e, int display) throws Exception {
        setDisplay.invoke(e, display);
        inject.invoke(input, e, 0);
    }

    static void handle(int code, Parcel in, Parcel out) throws Exception {
        switch (code) {
            case CREATE: {
                Surface s = Surface.CREATOR.createFromParcel(in);
                int w = in.readInt(), h = in.readInt(), dpi = in.readInt();
                VirtualDisplay vd = dm.createVirtualDisplay("oma-win", w, h, dpi, s, FLAGS);
                int id = vd.getDisplay().getDisplayId();
                synchronized (displays) { displays.put(id, vd); }
                log("create " + id + " " + w + "x" + h + " dpi " + dpi);
                out.writeInt(id);
                break;
            }
            case SURFACE: {
                int id = in.readInt();
                Surface s = in.readInt() == 1 ? Surface.CREATOR.createFromParcel(in) : null;
                VirtualDisplay vd;
                synchronized (displays) { vd = displays.get(id); }
                if (vd != null) vd.setSurface(s);
                break;
            }
            case RESIZE: {
                int id = in.readInt(), w = in.readInt(), h = in.readInt(), dpi = in.readInt();
                VirtualDisplay vd;
                synchronized (displays) { vd = displays.get(id); }
                if (vd != null) vd.resize(w, h, dpi);
                break;
            }
            case RELEASE: {
                int id = in.readInt();
                VirtualDisplay vd;
                synchronized (displays) { vd = displays.remove(id); }
                if (vd != null) vd.release();
                log("release " + id);
                break;
            }
            case LAUNCH: {
                int id = in.readInt();
                String component = in.readString();
                String r = run("am start --display " + id + " -f 0x18000000 -n " + component + " 2>&1");
                log("launch " + component + " on " + id + ": " + r.replace('\n', ' '));
                out.writeString(r);
                break;
            }
            case MOTION: {
                int id = in.readInt();
                send(MotionEvent.CREATOR.createFromParcel(in), id);
                break;
            }
            case KEY: {
                int id = in.readInt();
                send(KeyEvent.CREATOR.createFromParcel(in), id);
                break;
            }
            case AUDIO_SET: {
                int device = in.readInt();
                Class<?> sc = Class.forName("android.media.audiopolicy.AudioProductStrategy");
                if (device == 0) {
                    android.media.AudioManager.class.getMethod("removePreferredDeviceForStrategy", sc).invoke(audio, media());
                } else {
                    android.media.AudioDeviceInfo info = null;
                    for (android.media.AudioDeviceInfo d : audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) if (d.getId() == device) info = d;
                    if (info == null) { out.writeInt(0); break; }
                    Class<?> ac = Class.forName("android.media.AudioDeviceAttributes");
                    Object attrs = ac.getConstructor(android.media.AudioDeviceInfo.class).newInstance(info);
                    android.media.AudioManager.class.getMethod("setPreferredDeviceForStrategy", sc, ac).invoke(audio, media(), attrs);
                }
                log("audio -> " + device);
                out.writeInt(1);
                break;
            }
            case AUDIO_GET: {
                Class<?> sc = Class.forName("android.media.audiopolicy.AudioProductStrategy");
                Object attrs = android.media.AudioManager.class.getMethod("getPreferredDeviceForStrategy", sc).invoke(audio, media());
                if (attrs == null) { out.writeInt(-1); out.writeString(""); break; }
                out.writeInt((int) attrs.getClass().getMethod("getType").invoke(attrs));
                out.writeString((String) attrs.getClass().getMethod("getAddress").invoke(attrs));
                break;
            }
            case PANEL:
                panel(in.readInt() == 1);
                out.writeInt(1);
                break;
            case PING:
                out.writeInt(android.os.Process.myPid());
                break;
            case EXIT:
                releaseAll();
                System.exit(0);
                break;
        }
    }

    static void releaseAll() {
        synchronized (displays) {
            for (VirtualDisplay vd : displays.values()) vd.release();
            displays.clear();
        }
    }

    static void announce(IBinder self) {
        try {
            if (run("pidof dev.omadesk").isEmpty()) return;
            Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            Method get = null;
            for (Method m : am.getClass().getMethods()) if (m.getName().equals("getContentProviderExternal")) get = m;
            IBinder token = new Binder();
            Object holder = get.invoke(am, AUTHORITY, 0, token, "omadesk");
            if (holder == null) return;
            Object provider = holder.getClass().getField("provider").get(holder);
            Method call = null;
            for (Method m : provider.getClass().getMethods()) if (m.getName().equals("call") && m.getParameterTypes().length == 5) call = m;
            Bundle extras = new Bundle();
            extras.putBinder("shell", self);
            AttributionSource as = new AttributionSource.Builder(2000).setPackageName("com.android.shell").build();
            Bundle reply = (Bundle) call.invoke(provider, as, AUTHORITY, "shell", null, extras);
            for (Method m : am.getClass().getMethods())
                if (m.getName().equals("removeContentProviderExternalAsUser")) m.invoke(am, AUTHORITY, token, 0);
            IBinder a = reply == null ? null : reply.getBinder("app");
            if (a != null) {
                a.linkToDeath(() -> {
                    log("app gone");
                    app = null;
                    releaseAll();
                    if (panelOff) try { panel(true); } catch (Throwable e) { log("panel: " + e); }
                }, 0);
                app = a;
                log("linked to app");
            }
        } catch (Throwable e) {
            log("announce: " + e);
        }
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Context c = context();
        Constructor<DisplayManager> k = DisplayManager.class.getDeclaredConstructor(Context.class);
        k.setAccessible(true);
        dm = k.newInstance(c);
        audio = c.getSystemService(android.media.AudioManager.class);
        try {
            Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal");
            input = g.getMethod("getInstance").invoke(null);
            inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable e) {
            Class<?> g = Class.forName("android.hardware.input.InputManager");
            input = g.getMethod("getInstance").invoke(null);
            inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        }
        setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
        Binder self = new Binder() {
            @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) {
                if (code < CREATE || code > PANEL) return false;
                try {
                    handle(code, in, out);
                } catch (Throwable e) {
                    log("call " + code + ": " + e);
                    if (out != null) out.writeInt(-1);
                }
                return true;
            }
        };
        log("shell started pid " + android.os.Process.myPid());
        Thread t = new Thread(() -> {
            while (true) {
                if (app == null || !app.isBinderAlive()) announce(self);
                SystemClock.sleep(1000);
            }
        });
        t.setDaemon(true);
        t.start();
        Looper.loop();
    }
}
