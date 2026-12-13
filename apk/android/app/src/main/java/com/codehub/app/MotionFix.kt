package com.codehub.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Fuerza la escala de animaciones de CodeHub a 1x para que ValueAnimator / ObjectAnimator /
 * ViewPropertyAnimator / transiciones no dependan de "Escala de animación" del dispositivo
 * (ni se desactiven con 0x). Se reaplica en cada Activity porque el sistema la restablece.
 */
object MotionFix {
    private val method by lazy {
        runCatching { ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType).apply { isAccessible = true } }.getOrNull()
    }

    fun apply() {
        runCatching { method?.invoke(null, 1f) }
    }

    fun install(app: Application) {
        apply()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(a: Activity, s: Bundle?) = apply()
            override fun onActivityCreated(a: Activity, s: Bundle?) = apply()
            override fun onActivityStarted(a: Activity) = apply()
            override fun onActivityResumed(a: Activity) = apply()
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, o: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}
