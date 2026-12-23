package com.codehub.assistant

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.text.Normalizer

internal data class AssistantLaunchableApp(val label: String, val packageName: String, val launchIntent: Intent)

/** Lazily indexes launcher apps; aliases are local and refreshed if lookup misses. */
internal object AssistantAppIndex {
    @Volatile private var cached: List<AssistantLaunchableApp> = emptyList()
    @Volatile private var loaded = false
    private val aliases = mapOf(
        "yt" to "youtube", "yutub" to "youtube", "wa" to "whatsapp", "wsp" to "whatsapp",
        "ig" to "instagram", "fb" to "facebook", "maps" to "google maps", "play store" to "google play store",
    )

    fun find(context: Context, raw: String): List<AssistantLaunchableApp> {
        val query = normalize(aliases[normalize(raw)] ?: raw)
        val apps = if (loaded) cached else refresh(context)
        return match(apps, query).ifEmpty { match(refresh(context), query) }
    }

    private fun refresh(context: Context): List<AssistantLaunchableApp> = synchronized(this) {
        val manager = context.packageManager
        cached = manager.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { app: ApplicationInfo ->
            val intent = manager.getLaunchIntentForPackage(app.packageName) ?: return@mapNotNull null
            AssistantLaunchableApp(manager.getApplicationLabel(app).toString(), app.packageName, intent)
        }
        loaded = true
        cached
    }

    private fun match(apps: List<AssistantLaunchableApp>, query: String): List<AssistantLaunchableApp> = apps.filter {
        val label = normalize(it.label); val packageName = normalize(it.packageName)
        label == query || packageName == query || label.contains(query) || packageName.contains(query)
    }.sortedBy { normalize(it.label) != query }

    private fun normalize(value: String) = Normalizer.normalize(value.lowercase().trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
}
