package com.codehub.app.codesu.ui.engine;

import android.content.Context;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/** MIUI/iOS-inspired, accessible slide-to-run control for one-shot CodeSu tasks. */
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
    private OnSlideCompleteListener listener;
    private ValueAnimator resetAnimator;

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
        float thumbRadius = h * .39f;
        float side = 5f * density;
        float travel = Math.max(0f, getWidth() - 2f * side - thumbRadius * 2f);
        float cx = side + thumbRadius + travel * fraction;
        rect.set(0f, 0f, getWidth(), h);
        paint.setColor(isEnabled() ? 0xFF202A2A : 0xFF2C3030);
        canvas.drawRoundRect(rect, radius, radius, paint);

        if (fraction > 0f) {
            rect.set(0f, 0f, cx + thumbRadius, h);
            paint.setColor(isEnabled() ? 0xFF246E63 : 0xFF373B3B);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        paint.setColor(isEnabled() ? 0xFF70D8C7 : 0xFF777B7B);
        canvas.drawCircle(cx, h / 2f, thumbRadius, paint);
        paint.setColor(isEnabled() ? 0xFF071311 : 0xFF222525);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        icon.reset();
        float morph = Math.max(0f, Math.min(1f, fraction));
        float sx = 7.5f * density;
        float p1x = cx + sx * (-.55f - .45f * morph);
        float p1y = h / 2f - sx * (1f - morph);
        float p2x = cx + sx * (.45f - .65f * morph);
        float p2y = h / 2f + sx * .8f * morph;
        float p3x = cx + sx * (-.55f + 1.55f * morph);
        float p3y = h / 2f + sx * (1f - 1.8f * morph);
        icon.moveTo(p1x, p1y);
        icon.lineTo(p2x, p2y);
        icon.lineTo(p3x, p3y);
        canvas.drawPath(icon, paint);
        paint.setStyle(Paint.Style.FILL);

        if (fraction < .36f) {
            paint.setColor(isEnabled() ? 0xFFF3F6F5 : 0xFF9B9F9E);
            paint.setAlpha((int) (255f * (1f - fraction / .36f)));
            paint.setTextSize(14f * density);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            canvas.drawText(label, getWidth() * .60f, h / 2f + 5f * density, paint);
            paint.setAlpha(255);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float side = 5f * density;
        float thumbRadius = getHeight() * .39f;
        float travel = Math.max(1f, getWidth() - 2f * side - thumbRadius * 2f);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (resetAnimator != null) resetAnimator.cancel();
                float thumbX = side + thumbRadius + Math.max(0f, getWidth() - 2f * side - thumbRadius * 2f) * fraction;
                if (Math.abs(event.getX() - thumbX) > thumbRadius + 12f * density) return false;
                downX = event.getX();
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                fraction = Math.max(0f, Math.min(1f, fraction + (event.getX() - downX) / travel));
                downX = event.getX();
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
                    invalidate();
                    performClick();
                }
                animateReset();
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

    private void animateReset() {
        if (resetAnimator != null) resetAnimator.cancel();
        resetAnimator = ValueAnimator.ofFloat(fraction, 0f);
        resetAnimator.setDuration(190L);
        resetAnimator.addUpdateListener(value -> {
            fraction = (float) value.getAnimatedValue();
            invalidate();
        });
        resetAnimator.start();
    }
}
