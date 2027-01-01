package com.codehub.app

import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView

/** Short, low-cost morph transitions shared by native store surfaces. */
object NativeMotion {
    /** Entrada breve para superficies destacadas. Evita animar cada elemento de una lista. */
    fun enter(view: View) {
        view.animate().cancel()
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = 6f * view.resources.displayMetrics.density
        view.animate().alpha(1f).translationY(0f).setDuration(240L)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    fun morphText(view: TextView?, value: String) {
        view ?: return
        view.animate().cancel()
        if (view.text?.toString() == value) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            view.text = value
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val shift = 4f * view.resources.displayMetrics.density
        view.animate().alpha(0f).translationY(-shift).setDuration(90L).withEndAction {
            view.text = value
            view.translationY = shift
            view.animate().alpha(1f).translationY(0f).setDuration(150L).start()
        }.start()
    }

    fun morphIcon(view: ImageView?, drawable: Int) {
        view ?: return
        view.animate().cancel()
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            view.setImageResource(drawable)
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.animate().alpha(0f).scaleX(.72f).scaleY(.72f).setDuration(90L).withEndAction {
            view.setImageResource(drawable)
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160L).start()
        }.start()
    }
}
