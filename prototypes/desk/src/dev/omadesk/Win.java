package dev.omadesk;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

@SuppressLint("ViewConstructor")
final class Win extends FrameLayout implements SurfaceHolder.Callback {
    final Desk desk;
    final App app;
    final FrameLayout body;
    final TextView title;
    LinearLayout bar;
    SurfaceView surface;
    int id = -1;
    int sw, sh;
    boolean closed;
    Rect restore;

    Win(Desk desk, App app, int w, int h) {
        super(desk.getContext());
        this.desk = desk;
        this.app = app;
        setBackground(Desk.round(0xff202126, desk.dp(10)));
        setClipToOutline(true);
        setElevation(desk.dp(16));
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(getContext());
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(desk.dp(12), 0, desk.dp(12), 0);
        bar.addView(dot(desk, 0xffff5f57, v -> close()));
        bar.addView(dot(desk, 0xff28c840, v -> fullscreen()));
        ImageView icon = new ImageView(getContext());
        icon.setImageDrawable(app.icon);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(desk.dp(18), desk.dp(18));
        ip.leftMargin = desk.dp(14);
        bar.addView(icon, ip);
        title = new TextView(getContext());
        title.setText(app.label);
        title.setTextColor(0xffdddddd);
        title.setTextSize(13);
        title.setSingleLine();
        title.setPadding(desk.dp(8), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        bar.setOnTouchListener(new Mover());
        column.addView(bar, new LinearLayout.LayoutParams(-1, desk.dp(34)));
        body = new FrameLayout(getContext());
        body.setBackgroundColor(Color.BLACK);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        addView(column, new LayoutParams(-1, -1));
        View grip = new View(getContext());
        grip.setOnTouchListener(new Sizer());
        addView(grip, new LayoutParams(desk.dp(22), desk.dp(22), Gravity.BOTTOM | Gravity.END));
        setLayoutParams(new LayoutParams(w, h));
        attachSurface();
    }

    static View dot(Desk desk, int color, OnClickListener click) {
        View v = new View(desk.getContext());
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        v.setBackground(d);
        v.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(desk.dp(13), desk.dp(13));
        p.rightMargin = desk.dp(8);
        v.setLayoutParams(p);
        return v;
    }

    @SuppressLint("ClickableViewAccessibility")
    void attachSurface() {
        if (surface != null) body.removeView(surface);
        surface = new SurfaceView(getContext());
        surface.getHolder().addCallback(this);
        surface.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) desk.focus(this);
            forward(e, e.isFromSource(InputDevice.SOURCE_MOUSE) ? InputDevice.SOURCE_MOUSE : InputDevice.SOURCE_TOUCHSCREEN);
            return true;
        });
        surface.setOnGenericMotionListener((v, e) -> { forward(e, e.getSource()); return true; });
        body.addView(surface, new LayoutParams(-1, -1));
    }

    void raise() {
        bringToFront();
        attachSurface();
    }

    void forward(MotionEvent e, int source) {
        if (id < 0) return;
        int n = e.getPointerCount();
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            e.getPointerProperties(i, props[i]);
            coords[i] = new MotionEvent.PointerCoords();
            e.getPointerCoords(i, coords[i]);
            coords[i].x = e.getX(i);
            coords[i].y = e.getY(i);
        }
        MotionEvent c = MotionEvent.obtain(e.getDownTime(), e.getEventTime(), e.getAction(), n, props, coords,
                e.getMetaState(), e.getButtonState(), 1, 1, 0, 0, source, 0);
        Link.event(id, c);
        c.recycle();
    }

    void key(KeyEvent e) {
        if (id >= 0) Link.event(id, e);
    }

    Rect content() {
        int[] at = new int[2];
        body.getLocationInWindow(at);
        return new Rect(at[0], at[1], at[0] + body.getWidth(), at[1] + body.getHeight());
    }

    void close() {
        closed = true;
        if (id >= 0) Link.release(id);
        desk.remove(this);
    }

    void fullscreen() {
        LayoutParams lp = (LayoutParams) getLayoutParams();
        if (restore == null) {
            restore = new Rect((int) getX(), (int) getY(), lp.width, lp.height);
            desk.focus(this);
            bar.setVisibility(GONE);
            setBackground(null);
            setElevation(desk.dp(18));
            setX(0);
            setY(0);
            lp.width = desk.root.getWidth();
            lp.height = desk.root.getHeight();
            desk.enterFull(this);
        } else {
            bar.setVisibility(VISIBLE);
            setBackground(Desk.round(0xff202126, desk.dp(10)));
            setElevation(desk.dp(16));
            setX(restore.left);
            setY(restore.top);
            lp.width = restore.right;
            lp.height = restore.bottom;
            restore = null;
            desk.exitFull(this);
        }
        setLayoutParams(lp);
    }

    @Override public void surfaceCreated(SurfaceHolder h) {
        if (id >= 0 && !closed) Link.surface(id, h.getSurface());
    }

    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
        if (closed || w < 2 || hh < 2) return;
        if (id < 0) {
            if (!Link.up()) {
                title.setText(app.label + " — нет службы");
                return;
            }
            id = Link.create(h.getSurface(), w, hh, desk.dpi);
            sw = w;
            sh = hh;
            if (id < 0) {
                title.setText(app.label + " — экран не создан");
                return;
            }
            int display = id;
            new Thread(() -> {
                String r = Link.launch(display, app.component);
                if (r.contains("Error") || r.contains("Exception")) post(() -> title.setText(app.label + " — " + r));
            }).start();
        } else if (w != sw || hh != sh) {
            sw = w;
            sh = hh;
            Link.resize(id, w, hh, desk.dpi);
        }
    }

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        if (id >= 0 && !closed) Link.surface(id, null);
    }

    final class Mover implements OnTouchListener {
        float x0, y0, sx, sy;

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    desk.focus(Win.this);
                    x0 = e.getRawX(); y0 = e.getRawY(); sx = getX(); sy = getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    setX(sx + e.getRawX() - x0);
                    setY(Math.max(desk.dp(28), sy + e.getRawY() - y0));
                    return true;
            }
            return true;
        }
    }

    final class Sizer implements OnTouchListener {
        float x0, y0;
        int w0, h0;

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouch(View v, MotionEvent e) {
            LayoutParams lp = (LayoutParams) getLayoutParams();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    desk.focus(Win.this);
                    x0 = e.getRawX(); y0 = e.getRawY(); w0 = getWidth(); h0 = getHeight();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lp.width = Math.max(desk.dp(320), (int) (w0 + e.getRawX() - x0));
                    lp.height = Math.max(desk.dp(220), (int) (h0 + e.getRawY() - y0));
                    setLayoutParams(lp);
                    return true;
            }
            return true;
        }
    }
}
