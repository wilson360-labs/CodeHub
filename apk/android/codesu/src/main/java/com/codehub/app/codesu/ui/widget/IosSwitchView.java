package com.codehub.app.codesu.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;

import androidx.appcompat.widget.AppCompatCheckBox;

/**
 * Interruptor estilo iOS / MIUI que sustituye al CheckBox. Extiende AppCompatCheckBox para que
 * ViewBinding, setChecked y los listeners existentes sigan funcionando igual.
 * La animación usa el reloj de frames (Choreographer) con un resorte propio, por lo que NO depende
 * de la escala de animaciones del dispositivo. Incluye: pulgar que se estira al presionar,
 * arrastre, rebote y onda (wave) que se expande desde el pulgar al cambiar.
 */
public class IosSwitchView extends AppCompatCheckBox implements Choreographer.FrameCallback {
    private static final int ON = 0xFF34C759, OFF = 0x33787880;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final float d;
    private final float sw, sh, gap, pad;
    private float pos, vel, stretch, stretchVel, wave = 1f;
    private float posTarget, stretchTarget;
    private long last;
    private boolean running, ready, dragging, moved;
    private float downX, dragPos;

    public IosSwitchView(Context c) { this(c, null); }
    public IosSwitchView(Context c, AttributeSet a) { this(c, a, androidx.appcompat.R.attr.checkboxStyle); }
    public IosSwitchView(Context c, AttributeSet a, int s) {
        super(c, a, s);
        d = c.getResources().getDisplayMetrics().density;
        sw = 51 * d; sh = 31 * d; gap = 12 * d; pad = 2 * d;
        setButtonDrawable(null);
        setBackground(null);
        setMinimumWidth((int) sw);
        setMinimumHeight((int) (sh + 8 * d));
        ready = true;
        updatePadding();
        pos = posTarget = isChecked() ? 1f : 0f;
    }

    private void updatePadding() {
        boolean hasText = getText() != null && getText().length() > 0;
        setPaddingRelative(getPaddingStart(), getPaddingTop(), (int) (sw + (hasText ? gap : 0)), getPaddingBottom());
    }

    @Override protected void onTextChanged(CharSequence t, int s, int b, int a) {
        super.onTextChanged(t, s, b, a);
        if (ready) updatePadding();
    }

    @Override public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        posTarget = checked ? 1f : 0f;
        if (!ready) return;
        if (changed && isAttachedToWindow() && isShown()) {
            wave = 0f;
            start();
        } else if (!dragging) {
            pos = posTarget; vel = 0f; invalidate();
        }
    }

    @Override public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        stretchTarget = pressed || dragging ? 1f : 0f;
        if (ready) start();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); moved = false; dragPos = pos;
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - downX) > 6 * d) {
                    moved = dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    float travel = sw - sh;
                    boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                    float dx = (e.getX() - downX) * (rtl ? -1 : 1);
                    pos = Math.max(0f, Math.min(1f, dragPos + dx / travel));
                    vel = 0f; stretchTarget = 1f; start();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
                if (moved) {
                    dragging = false; stretchTarget = 0f;
                    boolean want = pos > .5f;
                    setPressed(false);
                    if (want != isChecked()) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        toggle();
                    } else { posTarget = want ? 1f : 0f; start(); }
                    return true;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (moved) { dragging = false; posTarget = isChecked() ? 1f : 0f; stretchTarget = 0f; start(); return true; }
                break;
        }
        return super.onTouchEvent(e);
    }

    @Override public boolean performClick() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        return super.performClick();
    }

    private void start() {
        if (running) return;
        running = true; last = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public void doFrame(long nanos) {
        float dt = last == 0 ? 1f / 60f : Math.min((nanos - last) / 1e9f, 1f / 30f);
        last = nanos;
        if (!dragging) {
            float k = 520f, c = 30f;
            vel += ((posTarget - pos) * k - vel * c) * dt;
            pos += vel * dt;
        }
        float k2 = 700f, c2 = 38f;
        stretchVel += ((stretchTarget - stretch) * k2 - stretchVel * c2) * dt;
        stretch += stretchVel * dt;
        if (wave < 1f) wave = Math.min(1f, wave + dt / .45f);
        invalidate();
        boolean settled = !dragging && Math.abs(posTarget - pos) < .002f && Math.abs(vel) < .01f
                && Math.abs(stretchTarget - stretch) < .002f && Math.abs(stretchVel) < .01f && wave >= 1f;
        if (settled) { pos = posTarget; stretch = stretchTarget; running = false; invalidate(); }
        else Choreographer.getInstance().postFrameCallback(this);
    }

    @Override protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this);
        running = false;
        super.onDetachedFromWindow();
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = a >>> 24, rr = (a >> 16) & 255, gr = (a >> 8) & 255, br = a & 255;
        int a2 = b >>> 24, r2 = (b >> 16) & 255, g2 = (b >> 8) & 255, b2 = b & 255;
        return ((int) (ar + (a2 - ar) * t) << 24) | ((int) (rr + (r2 - rr) * t) << 16)
                | ((int) (gr + (g2 - gr) * t) << 8) | (int) (br + (b2 - br) * t);
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float left = rtl ? 0f : getWidth() - sw;
        float top = (getHeight() - sh) / 2f;
        float t = Math.max(0f, Math.min(1f, pos));
        float alpha = isEnabled() ? 1f : .45f;

        p.setStyle(Paint.Style.FILL);
        p.setColor(mix(OFF, ON, t));
        p.setAlpha((int) (p.getAlpha() * alpha));
        r.set(left, top, left + sw, top + sh);
        cv.drawRoundRect(r, sh / 2f, sh / 2f, p);

        // Onda (wave) expandiéndose desde el pulgar
        if (wave < 1f) {
            float cx = left + pad + (sh - 2 * pad) / 2f + (sw - sh) * t;
            float rad = (sw + sh) * wave;
            cv.save();
            clip.reset(); clip.addRoundRect(r, sh / 2f, sh / 2f, Path.Direction.CW);
            cv.clipPath(clip);
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (90 * (1f - wave) * alpha));
            cv.drawCircle(cx, top + sh / 2f, rad, p);
            cv.restore();
        }

        float h = sh - 2 * pad;
        float w = h + h * .22f * Math.max(0f, stretch);
        float travel = (sw - 2 * pad) - w;
        float x = left + pad + travel * t;
        // la sombra suave del pulgar
        p.setColor(0x33000000);
        p.setAlpha((int) (0x33 * alpha));
        r.set(x, top + pad + d, x + w, top + pad + h + d);
        cv.drawRoundRect(r, h / 2f, h / 2f, p);
        p.setColor(0xFFFFFFFF);
        p.setAlpha((int) (255 * alpha));
        r.set(x, top + pad, x + w, top + pad + h);
        cv.drawRoundRect(r, h / 2f, h / 2f, p);
    }
}
