package dev.omadesk;

import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class Desk extends Presentation {
    static Desk current;
    static final List<String> DOCK = Arrays.asList("com.android.chrome", "com.google.android.youtube", "org.telegram.messenger",
            "com.google.android.gm", "com.android.settings", "com.mi.android.globalFileexplorer", "com.google.android.apps.docs",
            "com.miui.calculator", "com.google.android.keep", "com.termux");

    FrameLayout root, area, picker;
    LinearLayout dock, bar, fullControls, soundMenu;
    TextView soundLabel;
    TextView fullTitle;
    Win full;
    boolean dockShown, barShown = true;
    Pointer pointer;
    TextView clock, status;
    final List<Win> wins = new ArrayList<>();
    final List<App> apps = new ArrayList<>();
    int dpi;
    float cx, cy;
    boolean pressed;
    long downTime;

    Desk(Context outer, Display display) {
        super(outer, display);
    }

    int dp(float v) { return Math.round(v * getContext().getResources().getDisplayMetrics().density); }

    static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Context c = getContext();
        dpi = c.getResources().getDisplayMetrics().densityDpi;
        loadApps();
        root = new FrameLayout(c) {
            @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
                if (e.isFromSource(InputDevice.SOURCE_MOUSE)) pointerActive();
                if (e.isFromSource(InputDevice.SOURCE_MOUSE)) edge(e.getX(), e.getY());
                return super.dispatchGenericMotionEvent(e);
            }
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.isFromSource(InputDevice.SOURCE_MOUSE)) edge(e.getX(), e.getY());
                return super.dispatchTouchEvent(e);
            }
        };
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0xff16233f, 0xff35204a, 0xff0e3a3c });
        root.setBackground(bg);
        area = new FrameLayout(c);
        root.addView(area, new FrameLayout.LayoutParams(-1, -1));
        bar = topBar();
        bar.setElevation(dp(20));
        root.addView(bar, new FrameLayout.LayoutParams(-1, dp(28)));
        dock = dock();
        root.addView(dock);
        dock.setVisibility(View.INVISIBLE);
        dock.post(() -> { dock.setTranslationX(dock.getWidth() + dp(24)); dock.setVisibility(View.VISIBLE); });
        picker = picker();
        picker.setVisibility(View.GONE);
        picker.setElevation(dp(35));
        root.addView(picker, new FrameLayout.LayoutParams(-1, -1));
        soundMenu = new LinearLayout(c);
        soundMenu.setOrientation(LinearLayout.VERTICAL);
        soundMenu.setBackground(round(0xf2202126, dp(12)));
        soundMenu.setPadding(dp(6), dp(6), dp(6), dp(6));
        soundMenu.setElevation(dp(36));
        soundMenu.setVisibility(View.GONE);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(300), -2, Gravity.TOP | Gravity.END);
        sp.topMargin = dp(32);
        sp.rightMargin = dp(8);
        root.addView(soundMenu, sp);
        c.getSystemService(android.media.AudioManager.class).registerAudioDeviceCallback(new android.media.AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] d) { refreshSound(); }
            @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] d) { refreshSound(); }
        }, null);
        pointer = new Pointer(c);
        root.addView(pointer, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        cx = c.getResources().getDisplayMetrics().widthPixels / 2f;
        cy = c.getResources().getDisplayMetrics().heightPixels / 2f;
        current = this;
        tick();
    }

    @Override protected void onStop() {
        super.onStop();
        for (Win w : new ArrayList<>(wins)) w.close();
        if (current == this) current = null;
    }

    void refreshSound() {
        if (soundLabel == null) return;
        soundLabel.setText(Link.up() ? "♪  " + Sound.name(getContext(), Sound.current(getContext())) : "");
        if (soundMenu.getVisibility() == View.VISIBLE) fillSound();
    }

    void toggleSound() {
        if (soundMenu.getVisibility() == View.VISIBLE) { soundMenu.setVisibility(View.GONE); return; }
        fillSound();
        soundMenu.setVisibility(View.VISIBLE);
    }

    void fillSound() {
        soundMenu.removeAllViews();
        int now = Sound.current(getContext());
        TextView head = text("Вывод звука", 12, 0xff8a8a90);
        head.setPadding(dp(10), dp(6), dp(10), dp(6));
        soundMenu.addView(head);
        for (Sound.Output o : Sound.outputs(getContext())) {
            TextView row = text((o.id == now ? "✓  " : "     ") + o.label, 14, Color.WHITE);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setBackground(round(o.id == now ? 0x332f81f7 : 0x00000000, dp(8)));
            row.setOnClickListener(v -> pickSound(o.id));
            soundMenu.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    void pickSound(int id) {
        new Thread(() -> {
            Link.audio(id);
            root.post(() -> { soundMenu.setVisibility(View.GONE); refreshSound(); });
        }).start();
    }

    void tick() {
        clock.setText(new SimpleDateFormat("EEE d MMM  HH:mm", new Locale("ru")).format(new Date()));
        status.setText(Link.up() ? "" : "служба не запущена  ");
        refreshSound();
        root.postDelayed(this::tick, 5000);
    }

    void loadApps() {
        PackageManager pm = getContext().getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            if (r.activityInfo.packageName.equals(getContext().getPackageName())) continue;
            apps.add(new App(r.loadLabel(pm).toString(), r.activityInfo.packageName + "/" + r.activityInfo.name, r.activityInfo.packageName, r.loadIcon(pm)));
        }
        apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
    }

    App find(String what) {
        for (App a : apps) if (a.component.equals(what) || a.pkg.equals(what)) return a;
        return null;
    }

    LinearLayout topBar() {
        LinearLayout bar = new LinearLayout(getContext());
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0x88101014);
        bar.setPadding(dp(14), 0, dp(14), 0);
        TextView logo = text("Oma", 13, Color.WHITE);
        logo.setTypeface(null, android.graphics.Typeface.BOLD);
        bar.addView(logo);
        TextView all = text("Приложения", 13, 0xffdddddd);
        all.setPadding(dp(18), 0, 0, 0);
        all.setOnClickListener(v -> togglePicker());
        bar.addView(all);
        fullControls = new LinearLayout(getContext());
        fullControls.setGravity(Gravity.CENTER_VERTICAL);
        fullControls.setPadding(dp(28), 0, 0, 0);
        fullControls.addView(Win.dot(this, 0xffff5f57, v -> { if (full != null) full.close(); }));
        fullControls.addView(Win.dot(this, 0xff28c840, v -> { if (full != null) full.fullscreen(); }));
        fullTitle = text("", 13, 0xffdddddd);
        fullControls.addView(fullTitle);
        fullControls.setVisibility(View.GONE);
        bar.addView(fullControls);
        bar.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1));
        status = text("", 12, 0xffffb347);
        bar.addView(status);
        soundLabel = text("", 13, 0xffdddddd);
        soundLabel.setPadding(dp(10), 0, dp(18), 0);
        soundLabel.setOnClickListener(v -> toggleSound());
        bar.addView(soundLabel, new LinearLayout.LayoutParams(-2, -1));
        soundLabel.setGravity(Gravity.CENTER_VERTICAL);
        clock = text("", 13, Color.WHITE);
        bar.addView(clock);
        return bar;
    }

    TextView text(String s, float size, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setSingleLine();
        return t;
    }

    LinearLayout dock() {
        LinearLayout d = new LinearLayout(getContext());
        d.setOrientation(LinearLayout.VERTICAL);
        d.setBackground(round(0x99202026, dp(20)));
        d.setPadding(dp(8), dp(10), dp(8), dp(10));
        d.setElevation(dp(30));
        int n = 0;
        for (String p : DOCK) {
            App a = find(p);
            if (a == null || n >= 9) continue;
            n++;
            d.addView(icon(a, dp(48)));
        }
        TextView more = text("⋯", 26, Color.WHITE);
        more.setGravity(Gravity.CENTER);
        more.setBackground(round(0x33ffffff, dp(12)));
        more.setOnClickListener(v -> togglePicker());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.topMargin = dp(5);
        lp.bottomMargin = dp(5);
        d.addView(more, lp);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        fp.rightMargin = dp(8);
        d.setLayoutParams(fp);
        return d;
    }

    View icon(App a, int size) {
        ImageView v = new ImageView(getContext());
        v.setImageDrawable(a.icon);
        v.setOnClickListener(x -> open(a));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = dp(5);
        lp.bottomMargin = dp(5);
        v.setLayoutParams(lp);
        return v;
    }

    FrameLayout picker() {
        FrameLayout dim = new FrameLayout(getContext());
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> togglePicker());
        ScrollView scroll = new ScrollView(getContext());
        scroll.setBackground(round(0xee1c1d22, dp(18)));
        scroll.setPadding(dp(18), dp(18), dp(18), dp(18));
        GridLayout grid = new GridLayout(getContext());
        grid.setColumnCount(8);
        for (App a : apps) {
            LinearLayout cell = new LinearLayout(getContext());
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(6), dp(8), dp(6), dp(8));
            ImageView i = new ImageView(getContext());
            i.setImageDrawable(a.icon);
            cell.addView(i, new LinearLayout.LayoutParams(dp(46), dp(46)));
            TextView t = text(a.label, 11, 0xffdddddd);
            t.setGravity(Gravity.CENTER);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(t, new LinearLayout.LayoutParams(dp(84), -2));
            cell.setOnClickListener(v -> { togglePicker(); open(a); });
            grid.addView(cell);
        }
        scroll.addView(grid);
        dim.addView(scroll, new FrameLayout.LayoutParams(-2, dp(460), Gravity.CENTER));
        return dim;
    }

    final Runnable hidePointer = () -> { if (full != null) pointer.animate().alpha(0).setDuration(300).start(); };

    void pointerActive() {
        pointer.animate().cancel();
        pointer.setAlpha(1);
        root.removeCallbacks(hidePointer);
        if (full != null) root.postDelayed(hidePointer, 2500);
    }

    void enterFull(Win w) {
        full = w;
        for (Win o : wins) if (o != w) o.setVisibility(View.INVISIBLE);
        pointerActive();
        fullTitle.setText(w.app.label);
        fullControls.setVisibility(View.VISIBLE);
        bar.setBackgroundColor(0xf5141418);
        showBar(false);
        if (dockShown) showDock(false);
    }

    void exitFull(Win w) {
        if (full != w) return;
        full = null;
        for (Win o : wins) o.setVisibility(View.VISIBLE);
        Win t = top();
        if (t != null) t.raise();
        pointerActive();
        fullControls.setVisibility(View.GONE);
        bar.setBackgroundColor(0x88101014);
        showBar(true);
    }

    void showBar(boolean show) {
        barShown = show;
        bar.animate().translationY(show ? 0 : -bar.getHeight() - dp(2)).setDuration(show ? 150 : 220).start();
    }

    void edge(float x, float y) {
        int w = root.getWidth();
        if (w == 0) return;
        if (full != null) {
            if (!barShown && y <= dp(3)) showBar(true);
            else if (barShown && y > dp(28) + dp(48)) showBar(false);
        }
        if (!dockShown && x >= w - dp(4)) showDock(true);
        else if (dockShown && x < w - dock.getWidth() - dp(56)) showDock(false);
    }

    void showDock(boolean show) {
        dockShown = show;
        dock.animate().translationX(show ? 0 : dock.getWidth() + dp(24)).setDuration(show ? 150 : 220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    void togglePicker() {
        picker.setVisibility(picker.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    Win open(App a) {
        if (full != null) full.fullscreen();
        int W = getContext().getResources().getDisplayMetrics().widthPixels;
        int H = getContext().getResources().getDisplayMetrics().heightPixels;
        Win w = portrait(a) ? new Win(this, a, (int) (H * 0.42), (int) (H * 0.82)) : new Win(this, a, (int) (W * 0.52), (int) (H * 0.6));
        int n = wins.size();
        w.setX(dp(60) + (n % 6) * dp(36));
        w.setY(dp(52) + (n % 6) * dp(30));
        area.addView(w);
        wins.add(w);
        return w;
    }

    boolean portrait(App a) {
        try {
            int o = getContext().getPackageManager().getActivityInfo(android.content.ComponentName.unflattenFromString(a.component), 0).screenOrientation;
            return o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;
        } catch (Exception e) {
            return false;
        }
    }

    void focus(Win w) {
        if (!wins.isEmpty() && wins.get(wins.size() - 1) == w) return;
        wins.remove(w);
        wins.add(w);
        w.raise();
    }

    void remove(Win w) {
        wins.remove(w);
        area.removeView(w);
        exitFull(w);
    }

    Win top() { return wins.isEmpty() ? null : wins.get(wins.size() - 1); }

    void move(float dx, float dy) {
        cx = Math.max(0, Math.min(root.getWidth() - 1, cx + dx));
        cy = Math.max(0, Math.min(root.getHeight() - 1, cy + dy));
        pointer.invalidate();
        pointerActive();
        edge(cx, cy);
        if (pressed) touch(MotionEvent.ACTION_MOVE);
    }

    void touch(int action) {
        MotionEvent e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, cx, cy, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        root.dispatchTouchEvent(e);
        e.recycle();
    }

    void press() {
        pointerActive();
        pressed = true;
        downTime = SystemClock.uptimeMillis();
        touch(MotionEvent.ACTION_DOWN);
    }

    void release() {
        if (!pressed) return;
        touch(MotionEvent.ACTION_UP);
        pressed = false;
    }

    void click() {
        press();
        release();
    }

    void scroll(float h, float v) {
        MotionEvent.PointerProperties[] p = { new MotionEvent.PointerProperties() };
        p[0].id = 0;
        p[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] c = { new MotionEvent.PointerCoords() };
        c[0].x = cx;
        c[0].y = cy;
        c[0].setAxisValue(MotionEvent.AXIS_VSCROLL, v);
        c[0].setAxisValue(MotionEvent.AXIS_HSCROLL, h);
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        root.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    void key(int code) {
        Win w = top();
        if (w == null) return;
        long now = SystemClock.uptimeMillis();
        w.key(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        w.key(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
    }

    void type(CharSequence s) {
        Win w = top();
        if (w == null) return;
        KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\n') { key(KeyEvent.KEYCODE_ENTER); continue; }
            KeyEvent[] events = map.getEvents(new char[] { ch });
            if (events != null) for (KeyEvent e : events) w.key(e);
            else w.key(new KeyEvent(SystemClock.uptimeMillis(), String.valueOf(ch), KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
        }
    }

    String command(String m, String arg) {
        String[] a = arg.trim().isEmpty() ? new String[0] : arg.trim().split("\\s+");
        switch (m) {
            case "state": {
                StringBuilder s = new StringBuilder("shell=" + Link.up() + " desk=" + root.getWidth() + "x" + root.getHeight() + " dpi=" + dpi + " cursor=" + (int) cx + "," + (int) cy);
                for (int i = 0; i < wins.size(); i++) {
                    Win w = wins.get(i);
                    s.append("\n").append(i).append(" ").append(w.app.pkg).append(" display=").append(w.id).append(" ").append((int) w.getX()).append(",").append((int) w.getY()).append(" ").append(w.getWidth()).append("x").append(w.getHeight()).append(" title=").append(w.title.getText());
                }
                return s.toString();
            }
            case "open": {
                App app = find(a[0]);
                if (app == null) return "no app " + a[0];
                open(app);
                return "opened " + app.component;
            }
            case "at":
                cx = Float.parseFloat(a[0]);
                cy = Float.parseFloat(a[1]);
                pointer.invalidate();
                edge(cx, cy);
                return "dock " + dockShown;
            case "click":
                if (a.length == 2) { cx = Float.parseFloat(a[0]); cy = Float.parseFloat(a[1]); pointer.invalidate(); edge(cx, cy); }
                click();
                return "clicked " + (int) cx + "," + (int) cy;
            case "drag": {
                cx = Float.parseFloat(a[0]); cy = Float.parseFloat(a[1]);
                press();
                float tx = Float.parseFloat(a[2]), ty = Float.parseFloat(a[3]);
                float sx = cx, sy = cy;
                for (int i = 1; i <= 10; i++) move(sx + (tx - sx) * i / 10f - cx, sy + (ty - sy) * i / 10f - cy);
                release();
                return "dragged";
            }
            case "scroll":
                if (a.length == 3) { cx = Float.parseFloat(a[1]); cy = Float.parseFloat(a[2]); }
                scroll(0, Float.parseFloat(a[0]));
                return "scrolled";
            case "key":
                key(Integer.parseInt(a[0]));
                return "key";
            case "type":
                type(arg);
                return "typed";
            case "close":
                wins.get(Integer.parseInt(a[0])).close();
                return "closed";
            case "focus":
                focus(wins.get(Integer.parseInt(a[0])));
                return "focused";
            case "max":
                wins.get(Integer.parseInt(a[0])).fullscreen();
                return "max";
            case "sound": {
                if (a.length == 1) { boolean ok = Link.audio(Integer.parseInt(a[0])); refreshSound(); return "set " + ok + " now " + Sound.name(getContext(), Sound.current(getContext())); }
                StringBuilder b = new StringBuilder("current=" + Sound.current(getContext()));
                for (Sound.Output o : Sound.outputs(getContext())) b.append("\n").append(o.id).append(" ").append(o.label);
                return b.toString();
            }
            case "panel":
                return "panel " + Link.panel(a[0].equals("on"));
            case "soundmenu":
                toggleSound();
                return "menu " + (soundMenu.getVisibility() == View.VISIBLE);
            case "picker":
                togglePicker();
                return "picker " + (picker.getVisibility() == View.VISIBLE);
        }
        return "unknown " + m;
    }

    final class Pointer extends View {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path arrow = new Path();

        Pointer(Context c) {
            super(c);
            fill.setColor(Color.WHITE);
            edge.setColor(Color.BLACK);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(dp(1.2f));
            float s = dp(1);
            arrow.moveTo(0, 0);
            arrow.lineTo(0, 17 * s);
            arrow.lineTo(4.5f * s, 13 * s);
            arrow.lineTo(7.5f * s, 19.5f * s);
            arrow.lineTo(10 * s, 18.5f * s);
            arrow.lineTo(7 * s, 12 * s);
            arrow.lineTo(12.5f * s, 12 * s);
            arrow.close();
            setElevation(dp(40));
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.translate(cx, cy);
            c.drawPath(arrow, fill);
            c.drawPath(arrow, edge);
            c.restore();
        }
    }
}
