package com.codehub.app.codesu.ui.engine;

import android.content.Context;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import com.codehub.app.codesu.R;

/** Slide-to-run control for one-shot CodeSu tasks. Estilo TWRP con acabado iOS. */
public final class CodeSuSlideActionView extends View {
    public interface OnSlideCompleteListener { void onComplete(); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path icon = new Path();
    private final float density = getResources().getDisplayMetrics().density;
    private String label = "Desliza para ejecutar";
    private float fraction;
    private float downX;
    private boolean dragging;
    private boolean endHaptic;
    private boolean success;
    private OnSlideCompleteListener listener;
    private ValueAnimator resetAnimator;
    private Runnable resetRunnable;

    public CodeSuSlideActionView(Context context) { super(context); init(); }
    public CodeSuSlideActionView(Context context, AttributeSet attrs) { super(context, attrs); init(); }
    public CodeSuSlideActionView(Context context, AttributeSet attrs, int style) { super(context, attrs, style); init(); }

    private void init() {
        setClickable(true);
        setFocusable(true);
        setContentDescription(label);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    public void setLabel(String value) {
        label = value == null ? "Desliza para ejecutar" : value;
        setContentDescription(label);
        invalidate();
    }

    public void setOnSlideCompleteListener(OnSlideCompleteListener value) { listener = value; }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desired = (int) (58f * density + .5f);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                resolveSize(desired, heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float h = getHeight();
        float radius = h / 2f;
        float thumbRadius = h * .38f;
        float side = 5f * density;
        float travel = Math.max(0f, getWidth() - 2f * side - thumbRadius * 2f);
        float cx = side + thumbRadius + travel * fraction;
        boolean on = isEnabled();
        int track = color(on ? R.color.codesu_selected_surface : R.color.codesu_background, on ? 255 : 130);
        int fill = color(R.color.codesu_accent, on ? 255 : 110);
        int thumb = color(R.color.codesu_surface, on ? 255 : 150);
        int accent = color(R.color.codesu_service_active, on ? 255 : 130);
        int border = color(R.color.codesu_border, on ? 34 : 20);

        rect.set(0f, 0f, getWidth(), h);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(track);
        canvas.drawRoundRect(rect, radius, radius, paint);

        if (fraction > 0f) {
            rect.set(0f, 0f, cx + thumbRadius, h);
            paint.setShader(new LinearGradient(0f, 0f, Math.max(1f, cx + thumbRadius), h,
                    color(R.color.codesu_accent_dark, on ? 255 : 110), fill, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setShader(null);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(color(R.color.codesu_service_active, on ? 210 : 70));
        rect.set(.5f, .5f, getWidth() - .5f, h - .5f);
        canvas.drawRoundRect(rect, radius, radius, paint);

        float centerY = h / 2f;
        float labelAlpha = 1f - Math.min(1f, fraction / .22f);
        if (labelAlpha > 0f) {
            paint.setStyle(Paint.Style.FILL);
            int labelBaseAlpha = on ? 255 : 190;
            paint.setColor(color(R.color.codesu_text_primary, labelBaseAlpha));
            paint.setAlpha((int) (labelBaseAlpha * labelAlpha));
            paint.setTextSize(14f * density);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            canvas.drawText(label, getWidth() / 2f + thumbRadius + side, centerY + 5f * density, paint);
            paint.setAlpha(255);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x26000000);
        canvas.drawCircle(cx, centerY + .6f * density, thumbRadius, paint);
        paint.setColor(thumb);
        canvas.drawCircle(cx, centerY, thumbRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(border);
        canvas.drawCircle(cx, centerY, thumbRadius - .5f * density, paint);

        paint.setColor(accent);
        if (success) {
            paint.setStrokeWidth(2.4f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            icon.reset();
            icon.moveTo(cx - 4.5f * density, centerY);
            icon.lineTo(cx - 1f * density, centerY + 3.2f * density);
            icon.lineTo(cx + 5f * density, centerY - 3.8f * density);
            canvas.drawPath(icon, paint);
            paint.setStyle(Paint.Style.FILL);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            icon.reset();
            icon.moveTo(cx - 4.2f * density, centerY);
            icon.lineTo(cx + 4.2f * density, centerY);
            icon.moveTo(cx + .5f * density, centerY - 4f * density);
            icon.lineTo(cx + 4.5f * density, centerY);
            icon.lineTo(cx + .5f * density, centerY + 4f * density);
            canvas.drawPath(icon, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float side = 5f * density;
        float thumbRadius = getHeight() * .38f;
        float travel = Math.max(1f, getWidth() - 2f * side - thumbRadius * 2f);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelReset();
                float thumbX = side + thumbRadius + Math.max(0f, getWidth() - 2f * side - thumbRadius * 2f) * fraction;
                if (Math.abs(event.getX() - thumbX) > thumbRadius + 12f * density) return false;
                downX = event.getX();
                dragging = true;
                endHaptic = false;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                fraction = Math.max(0f, Math.min(1f, fraction + (event.getX() - downX) / travel));
                downX = event.getX();
                if (fraction >= .88f && !endHaptic) {
                    endHaptic = true;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                boolean complete = event.getActionMasked() == MotionEvent.ACTION_UP && fraction >= .88f;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (complete) {
                    fraction = 1f;
                    success = true;
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    invalidate();
                    performClick();
                    cancelReset();
                    resetRunnable = () -> { success = false; animateReset(); };
                    postDelayed(resetRunnable, 280L);
                } else {
                    animateReset();
                }
                return true;
            default:
                return true;
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        if (listener != null) listener.onComplete();
        return true;
    }

    private void cancelReset() {
        if (resetAnimator != null) { resetAnimator.cancel(); resetAnimator = null; }
        if (resetRunnable != null) { removeCallbacks(resetRunnable); resetRunnable = null; }
    }

    private void animateReset() {
        cancelReset();
        resetAnimator = ValueAnimator.ofFloat(fraction, 0f);
        resetAnimator.setDuration(220L);
        resetAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        resetAnimator.addUpdateListener(value -> {
            fraction = (float) value.getAnimatedValue();
            invalidate();
        });
        resetAnimator.start();
    }

    @Override protected void onDetachedFromWindow() {
        cancelReset();
        super.onDetachedFromWindow();
    }

    private int color(int res, int alpha) {
        int base = getResources().getColor(res);
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base));
    }
}
