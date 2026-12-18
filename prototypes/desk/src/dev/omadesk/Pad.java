package dev.omadesk;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

public class Pad extends Activity implements DisplayManager.DisplayListener {
    DisplayManager dm;
    Desk desk;
    TextView status;
    EditText keys;
    boolean clearing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dm = getSystemService(DisplayManager.class);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xff0b0b0d);
        col.setFitsSystemWindows(true);
        status = new TextView(this);
        status.setTextColor(0xffbbbbbb);
        status.setTextSize(13);
        status.setPadding(dp(16), dp(12), dp(16), dp(12));
        col.addView(status);
        Button dark = button("Погасить экран телефона — монитор продолжит работать", v -> panel(false));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        dp.setMargins(dp(12), 0, dp(12), dp(8));
        col.addView(dark, dp);
        Pad.Surface pad = new Pad.Surface(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, 0, 1);
        pp.setMargins(dp(12), 0, dp(12), dp(8));
        col.addView(pad, pp);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(8), 0, dp(8), dp(8));
        row.addView(button("Назад", v -> { if (desk != null) desk.key(KeyEvent.KEYCODE_BACK); }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(button("Клавиатура", v -> showKeys()), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(button("Стереть", v -> { if (desk != null) desk.key(KeyEvent.KEYCODE_DEL); }), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(button("Звук", v -> pickSound()), new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(row);
        keys = new EditText(this);
        keys.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        keys.setAlpha(0.01f);
        keys.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (clearing || desk == null) return;
                if (count > 0) desk.type(s.subSequence(start, start + count));
            }
            @Override public void afterTextChanged(Editable e) {
                if (clearing || e.length() == 0) return;
                clearing = true;
                e.clear();
                clearing = false;
            }
        });
        keys.setOnKeyListener((v, code, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_ENTER) && desk != null) {
                desk.key(code);
                return true;
            }
            return false;
        });
        col.addView(keys, new LinearLayout.LayoutParams(-1, dp(1)));
        setContentView(col);
        Link.onChange = this::refresh;
        dm.registerDisplayListener(this, null);
    }

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    void pickSound() {
        if (!Link.up()) return;
        java.util.List<Sound.Output> list = Sound.outputs(this);
        int now = Sound.current(this);
        String[] names = new String[list.size()];
        int checked = 0;
        for (int i = 0; i < list.size(); i++) { names[i] = list.get(i).label; if (list.get(i).id == now) checked = i; }
        new android.app.AlertDialog.Builder(this).setTitle("Вывод звука")
                .setSingleChoiceItems(names, checked, (d, i) -> {
                    int id = list.get(i).id;
                    new Thread(() -> { Link.audio(id); runOnUiThread(() -> { if (desk != null) desk.refreshSound(); }); }).start();
                    d.dismiss();
                }).show();
    }

    boolean panelOff;

    void panel(boolean on) {
        if (!on && desk == null) return;
        if (panelOff == !on) return;
        panelOff = !on;
        new Thread(() -> Link.panel(on)).start();
    }

    @Override protected void onPause() {
        super.onPause();
        panel(true);
    }

    void showKeys() {
        keys.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(keys, 0);
    }

    Display monitor() {
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (!d.getName().startsWith("oma-")) return d;
        return null;
    }

    void refresh() {
        Display d = monitor();
        if (d == null && desk != null) { desk.dismiss(); desk = null; panel(true); }
        if (d != null && (desk == null || desk.getDisplay().getDisplayId() != d.getDisplayId())) {
            if (desk != null) desk.dismiss();
            desk = new Desk(this, d);
            desk.show();
        }
        String s = d == null ? "Монитор не подключён" : "Монитор: " + d.getName() + " " + d.getMode().getPhysicalWidth() + "×" + d.getMode().getPhysicalHeight();
        s += Link.up() ? "\nСлужба окон: работает" : "\nСлужба окон: не запущена (запускается через ADB)";
        s += "\n1 палец — курсор, тап — клик, двойной тап с удержанием — перетаскивание, 2 пальца — прокрутка, тап 2 пальцами — назад, тап 3 пальцами — включить экран";
        status.setText(s);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override protected void onDestroy() { super.onDestroy(); dm.unregisterDisplayListener(this); if (desk != null) desk.dismiss(); }
    @Override public void onDisplayAdded(int id) { refresh(); }
    @Override public void onDisplayRemoved(int id) { refresh(); }
    @Override public void onDisplayChanged(int id) { }

    final class Surface extends View {
        float lx, ly, my;
        long downAt, lastTap;
        boolean moved, two, three, dragging;

        Surface(Context c) {
            super(c);
            setBackground(Desk.round(0xff1a1a1f, dp(18)));
        }

        float speed() {
            float ratio = desk == null ? 1 : desk.getContext().getResources().getDisplayMetrics().density / getResources().getDisplayMetrics().density;
            return 1.6f * Math.max(ratio, 0.5f);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (desk == null) return true;
            long now = SystemClock.uptimeMillis();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lx = e.getX(); ly = e.getY(); downAt = now; moved = false; two = false; three = false;
                    if (now - lastTap < 280) { dragging = true; desk.press(); }
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    two = true;
                    if (e.getPointerCount() >= 3) three = true;
                    my = (e.getY(0) + e.getY(1)) / 2;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (two && e.getPointerCount() >= 2) {
                        float y = (e.getY(0) + e.getY(1)) / 2;
                        float dy = y - my;
                        if (Math.abs(dy) > dp(2)) { moved = true; desk.scroll(0, dy / dp(36)); my = y; }
                        break;
                    }
                    float dx = e.getX() - lx, dy = e.getY() - ly;
                    if (Math.abs(dx) + Math.abs(dy) > dp(3)) moved = true;
                    float v = (float) Math.hypot(dx, dy);
                    float k = speed() * (1 + Math.min(v / dp(12), 2.5f));
                    desk.move(dx * k, dy * k);
                    lx = e.getX(); ly = e.getY();
                    break;
                }
                case MotionEvent.ACTION_UP:
                    if (three && !moved && now - downAt < 400) panel(true);
                    else if (dragging) { desk.release(); dragging = false; lastTap = 0; }
                    else if (two && !moved && now - downAt < 300) desk.key(KeyEvent.KEYCODE_BACK);
                    else if (!moved && !two && now - downAt < 250) { desk.click(); lastTap = now; }
                    break;
            }
            return true;
        }
    }
}
