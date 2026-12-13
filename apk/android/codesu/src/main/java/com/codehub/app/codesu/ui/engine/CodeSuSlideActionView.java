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
import com.codehub.app.codesu.R;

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
        int trackColor = getResources().getColor(isEnabled() ? R.color.codesu_selected_surface : R.color.codesu_background);
        int accentColor = getResources().getColor(isEnabled() ? R.color.codesu_accent : R.color.codesu_text_muted);
        int thumbColor = getResources().getColor(R.color.codesu_surface);
        int iconColor = getResources().getColor(isEnabled() ? R.color.codesu_accent_text : R.color.codesu_text_muted);
        int textColor = getResources().getColor(R.color.codesu_text_primary);
        rect.set(0f, 0f, getWidth(), h);
        paint.setColor(trackColor);
        canvas.drawRoundRect(rect, radius, radius, paint);

        if (fraction > 0f) {
            rect.set(0f, 0f, cx + thumbRadius, h);
            paint.setColor(accentColor);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        paint.setColor(thumbColor);
        canvas.drawCircle(cx, h / 2f, thumbRadius, paint);
        paint.setColor(iconColor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        icon.reset();
        float centerY = h / 2f;
        float chevron = 4.2f * density;
        for (int index = 0; index < 2; index++) {
            float left = cx - 4f * density + index * 5.5f * density;
            icon.moveTo(left - chevron * .5f, centerY - chevron);
            icon.lineTo(left + chevron * .5f, centerY);
            icon.lineTo(left - chevron * .5f, centerY + chevron);
        }
        canvas.drawPath(icon, paint);
        paint.setStyle(Paint.Style.FILL);

        if (fraction < .36f) {
            int labelColor = fraction >= .24f && isEnabled()
                    ? getResources().getColor(R.color.codesu_on_accent)
                    : textColor;
            paint.setColor(labelColor);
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
