package org.reipan.fatalframe3;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.libsdl.app.SDLActivity;

/**
 * SDLActivity with an on-screen DualShock laid over the game.  Fingers that
 * land on a control are handled here and never reach SDL; a tap anywhere else
 * still goes through to SDL as usual.
 */
public class ReiPanActivity extends SDLActivity {

    // Logical PS2 pad order, the same as reipan_touch.h.
    static final int UP = 0, DOWN = 1, LEFT = 2, RIGHT = 3;
    static final int TRIANGLE = 4, CROSS = 5, SQUARE = 6, CIRCLE = 7;
    static final int L1 = 8, L2 = 9, R1 = 10, R2 = 11;
    static final int START = 12, SELECT = 13, L3 = 14, R3 = 15;

    public static native void nativeTouchPad(int buttons, int lx, int ly, int rx, int ry);
    /* The renderer stops presenting while the app is in the background: the
     * window's surface is gone then and the GPU swapchain must not be touched. */
    public static native void nativeSetPaused(boolean paused);

    private final Handler ui = new Handler(Looper.getMainLooper());

    private PadView pad;
    private boolean consuming;
    private final int[] loc = new int[2];

    /* Render settings tuned for a Helio G99 class phone (Mali-G57 MC2).  The
     * renderer reads these from the environment when it starts; a value the
     * environment already holds is left alone.  Raise the scale for a sharper
     * picture, lower it for more speed.  "vertex" is the PS2's own lighting
     * and the cheapest mode; "fragment" is per-pixel and slower. */
    private static void envDefault(String name, String value) {
        try {
            if (android.system.Os.getenv(name) == null) {
                android.system.Os.setenv(name, value, true);
            }
        } catch (Throwable ignored) {
            /* the renderer keeps its own default */
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        envDefault("REIPAN_RENDER_RES", "window");
        envDefault("REIPAN_RENDER_SCALE", "0.6");
        envDefault("REIPAN_LIGHTING_MODE", "vertex");
        super.onCreate(savedInstanceState);
        try {
            getWindow().setSustainedPerformanceMode(true);
        } catch (Throwable ignored) {
            /* not every device offers it */
        }
        pad = new PadView(this);
        addContentView(pad, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onPause() {
        setPaused(true);
        if (pad != null) {
            pad.releaseAll();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        /* The surface comes back a moment after onResume. */
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                setPaused(false);
            }
        }, 500);
    }

    private static void setPaused(boolean paused) {
        try {
            nativeSetPaused(paused);
        } catch (UnsatisfiedLinkError ignored) {
            /* the native library is not loaded yet */
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (pad == null) {
            return super.dispatchTouchEvent(ev);
        }
        pad.getLocationInWindow(loc);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            consuming = pad.hitsControl(ev.getX(0) - loc[0], ev.getY(0) - loc[1]);
        }
        pad.onTouch(ev, loc[0], loc[1]);
        boolean handled = consuming;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            consuming = false;
        }
        return handled ? true : super.dispatchTouchEvent(ev);
    }

    /** The drawn pad.  It takes no touches itself; the activity feeds it. */
    static final class PadView extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        private float w, h, u;
        private float lsx, lsy, lsr, rsx, rsy, rsr;
        private float dpx, dpy, dpr;
        private float fbx, fby, fbo, fbr;
        private float l3x, l3y, r3x, r3y, thr;
        private final RectF rL1 = new RectF(), rL2 = new RectF(), rR1 = new RectF(), rR2 = new RectF();
        private final RectF rStart = new RectF(), rSelect = new RectF();

        private int buttons;
        private float lsDx, lsDy, rsDx, rsDy;
        private int lsId = -1, rsId = -1;

        PadView(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            fill.setStyle(Paint.Style.FILL);
            text.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onSizeChanged(int nw, int nh, int ow, int oh) {
            w = nw;
            h = nh;
            u = nh;
            line.setStrokeWidth(Math.max(2f, 0.006f * u));
            text.setTextSize(0.05f * u);

            dpx = 0.20f * u;  dpy = 0.56f * u;  dpr = 0.16f * u;
            lsx = 0.62f * u;  lsy = 0.72f * u;  lsr = 0.19f * u;
            l3x = lsx;        l3y = 0.44f * u;  thr = 0.045f * u;

            fbx = w - 0.20f * u; fby = 0.56f * u; fbo = 0.115f * u; fbr = 0.075f * u;
            rsx = w - 0.62f * u; rsy = 0.72f * u; rsr = 0.19f * u;
            r3x = rsx;        r3y = 0.44f * u;

            rL2.set(0.05f * u, 0.10f * u, 0.31f * u, 0.21f * u);
            rL1.set(0.05f * u, 0.23f * u, 0.31f * u, 0.34f * u);
            rR2.set(w - 0.31f * u, 0.10f * u, w - 0.05f * u, 0.21f * u);
            rR1.set(w - 0.31f * u, 0.23f * u, w - 0.05f * u, 0.34f * u);
            rSelect.set(w / 2f - 0.27f * u, 0.86f * u, w / 2f - 0.07f * u, 0.94f * u);
            rStart.set(w / 2f + 0.07f * u, 0.86f * u, w / 2f + 0.27f * u, 0.94f * u);
        }

        private static boolean near(float x, float y, float cx, float cy, float r) {
            float dx = x - cx, dy = y - cy;
            return dx * dx + dy * dy <= r * r;
        }

        private static boolean in(RectF r, float x, float y, float pad) {
            return x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad;
        }

        boolean hitsControl(float x, float y) {
            return near(x, y, lsx, lsy, lsr * 1.35f)
                    || near(x, y, rsx, rsy, rsr * 1.35f)
                    || buttonsAt(x, y) != 0;
        }

        /** The buttons a finger at (x, y) is pressing. */
        private int buttonsAt(float x, float y) {
            int b = 0;
            if (near(x, y, dpx, dpy, dpr * 1.15f)) {
                float dx = x - dpx, dy = y - dpy, t = dpr * 0.30f;
                if (dy < -t) b |= 1 << UP;
                if (dy > t) b |= 1 << DOWN;
                if (dx < -t) b |= 1 << LEFT;
                if (dx > t) b |= 1 << RIGHT;
            }
            float fr = fbr * 1.3f;
            if (near(x, y, fbx, fby - fbo, fr)) b |= 1 << TRIANGLE;
            if (near(x, y, fbx, fby + fbo, fr)) b |= 1 << CROSS;
            if (near(x, y, fbx - fbo, fby, fr)) b |= 1 << SQUARE;
            if (near(x, y, fbx + fbo, fby, fr)) b |= 1 << CIRCLE;
            float p = 0.02f * u;
            if (in(rL1, x, y, p)) b |= 1 << L1;
            if (in(rL2, x, y, p)) b |= 1 << L2;
            if (in(rR1, x, y, p)) b |= 1 << R1;
            if (in(rR2, x, y, p)) b |= 1 << R2;
            if (in(rStart, x, y, p)) b |= 1 << START;
            if (in(rSelect, x, y, p)) b |= 1 << SELECT;
            if (near(x, y, l3x, l3y, thr * 1.4f)) b |= 1 << L3;
            if (near(x, y, r3x, r3y, thr * 1.4f)) b |= 1 << R3;
            return b;
        }

        private void setStick(boolean left, float x, float y) {
            float cx = left ? lsx : rsx, cy = left ? lsy : rsy, r = left ? lsr : rsr;
            float dx = (x - cx) / r, dy = (y - cy) / r;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1f) {
                dx /= len;
                dy /= len;
            } else if (len < 0.10f) {
                dx = 0f;
                dy = 0f;
            }
            if (left) {
                lsDx = dx;
                lsDy = dy;
            } else {
                rsDx = dx;
                rsDy = dy;
            }
        }

        void onTouch(MotionEvent ev, int offX, int offY) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_CANCEL) {
                releaseAll();
                return;
            }
            boolean allUp = action == MotionEvent.ACTION_UP;
            int upIndex = action == MotionEvent.ACTION_POINTER_UP ? ev.getActionIndex() : -1;
            int downIndex = (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                    ? ev.getActionIndex() : -1;

            int nb = 0;
            boolean lsSeen = false, rsSeen = false;
            if (!allUp) {
                for (int i = 0; i < ev.getPointerCount(); i++) {
                    if (i == upIndex) {
                        continue;
                    }
                    int id = ev.getPointerId(i);
                    float x = ev.getX(i) - offX, y = ev.getY(i) - offY;
                    if (id == lsId) {
                        setStick(true, x, y);
                        lsSeen = true;
                    } else if (id == rsId) {
                        setStick(false, x, y);
                        rsSeen = true;
                    } else if (i == downIndex && near(x, y, lsx, lsy, lsr * 1.35f)) {
                        lsId = id;
                        setStick(true, x, y);
                        lsSeen = true;
                    } else if (i == downIndex && near(x, y, rsx, rsy, rsr * 1.35f)) {
                        rsId = id;
                        setStick(false, x, y);
                        rsSeen = true;
                    } else {
                        nb |= buttonsAt(x, y);
                    }
                }
            }
            if (!lsSeen) {
                lsId = -1;
                lsDx = 0f;
                lsDy = 0f;
            }
            if (!rsSeen) {
                rsId = -1;
                rsDx = 0f;
                rsDy = 0f;
            }
            buttons = nb;
            push();
        }

        void releaseAll() {
            buttons = 0;
            lsId = rsId = -1;
            lsDx = lsDy = rsDx = rsDy = 0f;
            push();
        }

        private void push() {
            try {
                nativeTouchPad(buttons,
                        (int) (lsDx * 32767f), (int) (lsDy * 32767f),
                        (int) (rsDx * 32767f), (int) (rsDy * 32767f));
            } catch (UnsatisfiedLinkError e) {
                // the native library is not up yet
            }
            invalidate();
        }

        // ---- drawing -------------------------------------------------------

        private boolean down(int b) {
            return (buttons & (1 << b)) != 0;
        }

        private void ring(float cx, float cy, float r, boolean pressed) {
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(pressed ? 110 : 18);
            canvas.drawCircle(cx, cy, r, fill);
            line.setColor(0xFFFFFFFF);
            line.setAlpha(pressed ? 230 : 120);
            canvas.drawCircle(cx, cy, r, line);
        }

        private Canvas canvas;

        private void label(RectF r, String s, boolean pressed) {
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(pressed ? 110 : 18);
            canvas.drawRoundRect(r, 0.02f * u, 0.02f * u, fill);
            line.setColor(0xFFFFFFFF);
            line.setAlpha(pressed ? 230 : 120);
            canvas.drawRoundRect(r, 0.02f * u, 0.02f * u, line);
            text.setColor(0xFFFFFFFF);
            text.setAlpha(pressed ? 255 : 170);
            canvas.drawText(s, r.centerX(), r.centerY() + 0.018f * u, text);
        }

        private void stick(float cx, float cy, float r, float dx, float dy) {
            ring(cx, cy, r, false);
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(dx != 0f || dy != 0f ? 130 : 50);
            canvas.drawCircle(cx + dx * r * 0.55f, cy + dy * r * 0.55f, r * 0.42f, fill);
        }

        private void arrow(float cx, float cy, float dirX, float dirY, boolean pressed) {
            float s = dpr * 0.16f;
            path.reset();
            path.moveTo(cx + dirX * s * 1.2f, cy + dirY * s * 1.2f);
            path.lineTo(cx - dirX * s * 0.8f + dirY * s, cy - dirY * s * 0.8f + dirX * s);
            path.lineTo(cx - dirX * s * 0.8f - dirY * s, cy - dirY * s * 0.8f - dirX * s);
            path.close();
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(pressed ? 230 : 110);
            canvas.drawPath(path, fill);
        }

        private void symbol(int kind, float cx, float cy, float r, int color, boolean pressed) {
            ring(cx, cy, r, pressed);
            line.setColor(color);
            line.setAlpha(pressed ? 255 : 210);
            float s = r * 0.5f;
            switch (kind) {
                case TRIANGLE:
                    path.reset();
                    path.moveTo(cx, cy - s);
                    path.lineTo(cx + s, cy + s * 0.8f);
                    path.lineTo(cx - s, cy + s * 0.8f);
                    path.close();
                    canvas.drawPath(path, line);
                    break;
                case CIRCLE:
                    canvas.drawCircle(cx, cy, s, line);
                    break;
                case CROSS:
                    canvas.drawLine(cx - s, cy - s, cx + s, cy + s, line);
                    canvas.drawLine(cx + s, cy - s, cx - s, cy + s, line);
                    break;
                default:
                    rect.set(cx - s, cy - s, cx + s, cy + s);
                    canvas.drawRect(rect, line);
                    break;
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            canvas = c;
            ring(dpx, dpy, dpr, false);
            float k = dpr * 0.62f;
            arrow(dpx, dpy - k, 0f, -1f, down(UP));
            arrow(dpx, dpy + k, 0f, 1f, down(DOWN));
            arrow(dpx - k, dpy, -1f, 0f, down(LEFT));
            arrow(dpx + k, dpy, 1f, 0f, down(RIGHT));

            symbol(TRIANGLE, fbx, fby - fbo, fbr, 0xFF4CD964, down(TRIANGLE));
            symbol(CROSS, fbx, fby + fbo, fbr, 0xFF5AA0FF, down(CROSS));
            symbol(SQUARE, fbx - fbo, fby, fbr, 0xFFFF7FC8, down(SQUARE));
            symbol(CIRCLE, fbx + fbo, fby, fbr, 0xFFFF5A5A, down(CIRCLE));

            stick(lsx, lsy, lsr, lsDx, lsDy);
            stick(rsx, rsy, rsr, rsDx, rsDy);

            label(rL1, "L1", down(L1));
            label(rL2, "L2", down(L2));
            label(rR1, "R1", down(R1));
            label(rR2, "R2", down(R2));
            label(rSelect, "SELECT", down(SELECT));
            label(rStart, "START", down(START));

            ring(l3x, l3y, thr, down(L3));
            ring(r3x, r3y, thr, down(R3));
            text.setColor(0xFFFFFFFF);
            text.setAlpha(150);
            canvas.drawText("L3", l3x, l3y + 0.016f * u, text);
            canvas.drawText("R3", r3x, r3y + 0.016f * u, text);
        }
    }
}
