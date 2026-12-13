package com.codehub.app

import android.widget.ImageView
import android.widget.TextView

/** Short, low-cost morph transitions shared by native store surfaces. */
object NativeMotion {
    fun morphText(view: TextView?, value: String) {
        view ?: return
        if (view.text?.toString() == value) return
        view.animate().cancel()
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
        view.animate().alpha(0f).scaleX(.72f).scaleY(.72f).setDuration(90L).withEndAction {
            view.setImageResource(drawable)
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160L).start()
        }.start()
    }
}
