package com.codehub.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/** Installed apps from CodeHub's Open Source catalog, rendered with Android UI. */
class NativeMyAppsActivity : Activity() {
    companion object {
        const val EXTRA_APK_URL = "native_store_apk_url"
        const val EXTRA_APP_ID = "native_store_app_id"
        const val EXTRA_PREFER_SILENT = "native_my_apps_prefer_silent"
    const val EXTRA_INITIAL_FILTER = "native_my_apps_initial_filter"
        private const val CATALOG_API = "https://codehub-backend.tail3316ae.ts.net/api/apps"
        private const val UPDATES_API = "https://codehub-backend.tail3316ae.ts.net/api/app-updates"
        private const val PREFS_STORE = "codehub_store"
        private const val PREF_CATALOG_CACHE = "managed_catalog_cache"
        private const val MAX_UPDATE_APK_BYTES = 250L * 1024L * 1024L
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val installed = mutableListOf<AppEntry>()
    private val activeTransfers = mutableMapOf<String, TransferProgress>()
    private val transferViews = mutableMapOf<String, Pair<NativeProgressRail, TextView>>()
    private val downloads = mutableListOf<DownloadEntry>()
    private val ignoredUpdateIds = mutableSetOf<String>()
    private lateinit var list: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var summaryInstalled: TextView
    private lateinit var summaryUpdates: TextView
    private lateinit var summaryLocal: TextView
    private lateinit var search: EditText
    private lateinit var status: TextView
    private var filter = Filter.ALL
    private var refreshing = false
    private var updateCheckFailed = false
    private var hasLoaded = false
    private var bulkUpdating = false
    private var pendingUninstallPackage: String? = null
    private var pendingUninstallAppId: String? = null
    private lateinit var pendingBadge: TextView

    private data class TransferProgress(val downloaded: Long, val total: Long)

    private enum class Filter { ALL, UPDATES, DOWNLOADED, LOCAL, IGNORED }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        SystemBars.fit(this)
        ignoredUpdateIds.addAll(getSharedPreferences("codehub_store", MODE_PRIVATE).getStringSet("ignored_updates", emptySet()).orEmpty())
        buildScreen()
        intent.getStringExtra(EXTRA_INITIAL_FILTER)?.let { name ->
            runCatching { filter = Filter.valueOf(name) }
        }
        refreshApps()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    /* A version-bound ignore (NativeAppUpdateTracker) hides exactly the catalog
       version it was granted for; a newly published version resurfaces. Permanent
       ignores stay in legacy ignoredUpdateIds. */
    private fun snoozedByTracker(app: AppEntry) =
        NativeAppUpdateTracker.isSnoozed(this, app.id, app.latestVersion)

    private fun pendingUpdateCount() =
        installed.count { it.hasUpdate && it.id !in ignoredUpdateIds && !snoozedByTracker(it) }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A1015.toInt())
            setPadding(dp(18), dp(12), dp(18), 0)
        }
        val title = TextView(this).apply {
            text = "Mis apps"
            textSize = 26f
            setTextColor(0xFFF2F5F1.toInt())
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }
        pendingBadge = TextView(this).apply {
            textSize = 12f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF091412.toInt())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackground(roundRect(0xFF52C8B6.toInt(), 0, dp(16)))
        }
        val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(pendingBadge)
        root.addView(titleRow)
        root.addView(label("Actualizaciones, instalaciones y descargas", 13f, 0xFFAAB8B8.toInt()))

        val summaryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val installedStat = summaryCard("Instaladas")
        val updatesStat = summaryCard("Actualizaciones")
        val localStat = summaryCard("Locales")
        summaryInstalled = installedStat.second
        summaryUpdates = updatesStat.second
        summaryLocal = localStat.second
        listOf(installedStat.first, updatesStat.first, localStat.first).forEachIndexed { index, view ->
            summaryRow.addView(view, LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                if (index > 0) marginStart = dp(7)
            })
        }
        root.addView(summaryRow, LinearLayout.LayoutParams(-1, dp(62)).apply { topMargin = dp(14) })

        val searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        search = EditText(this).apply {
            setSingleLine(true)
            textSize = 15f
            setTextColor(0xFFF2F5F1.toInt())
            setHintTextColor(0xFF74858B.toInt())
            hint = "Buscar en tus apps..."
            setPadding(dp(15), 0, dp(15), 0)
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14)))
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, dp(50), 1f))
        val refresh = ImageView(this).apply {
            setImageResource(R.drawable.ic_store_refresh)
            setColorFilter(0xFF52C8B6.toInt())
            contentDescription = "Actualizar apps"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { refreshApps() }
        }
        searchRow.addView(refresh, LinearLayout.LayoutParams(dp(52), dp(50)))
        LinearLayout.LayoutParams(-1, dp(50)).also { it.topMargin = dp(16); root.addView(searchRow, it) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = render()
            override fun afterTextChanged(editable: Editable?) = Unit
        })

        val filters = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.addView(filterRow)
        root.addView(filters, LinearLayout.LayoutParams(-1, dp(50)))

        status = label("Leyendo las apps instaladas…", 13f, 0xFFAAB8B8.toInt()).apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(34)))
        val scroll = ScrollView(this).apply { isFillViewport = true }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(20))
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        SystemBars.applyInsets(this)
    }

    private fun summaryCard(title: String): Pair<View, TextView> {
        val value = label("—", 18f, 0xFFF2F5F1.toInt(), true)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            addView(label(title, 9f, 0xFF9BAEB0.toInt(), true), LinearLayout.LayoutParams(-1, -2))
            addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        return card to value
    }

    private fun refreshApps() {
        if (refreshing || isFinishing || isDestroyed || executor.isShutdown) return
        refreshing = true
        status.text = "Buscando actualizaciones…"
        executor.execute {
            try {
                NativeStoreApkInstaller.cleanupStaleFiles(applicationContext)
                var failedUpdates = false
                val catalog = try { fetchCatalog() } catch (_: Exception) {
                    failedUpdates = true
                    loadCachedCatalog()
                }
                val byPackage = catalog.mapNotNull { app -> app.packageName?.let { it to app } }.toMap()
                val local = fetchInstalledApps(byPackage)
                val recentDownloads = fetchDownloads(catalog.associateBy { it.id })
                val managed = local.filter { it.repo.isNotBlank() && !it.id.startsWith("local:") }
                val updateCheck = try { fetchUpdates(managed) } catch (_: Exception) {
                    failedUpdates = true
                    UpdateCheckResult(emptyMap(), incomplete = true)
                }
                if (updateCheck.incomplete) failedUpdates = true
                local.forEach { app ->
                    val update = updateCheck.byAppId[app.id]
                    app.latestVersion = update?.first.orEmpty()
                    app.downloadUrl = update?.second.orEmpty()
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    installed.clear(); installed.addAll(local)
                    downloads.clear(); downloads.addAll(recentDownloads)
                    updateCheckFailed = failedUpdates
                    hasLoaded = true
                    renderFilters(); render()
                    refreshing = false
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    status.text = if (installed.isEmpty()) "No se pudo cargar. Toca Actualizar para reintentar."
                    else "Sin conexión · mostrando los datos anteriores"
                    refreshing = false
                }
            }
        }
    }

    private fun fetchDownloads(catalog: Map<String, AppEntry>): List<DownloadEntry> {
        val rows = mutableListOf<DownloadEntry>()
        val manager = getSystemService(DOWNLOAD_SERVICE) as? DownloadManager
        val cursor = manager?.let { runCatching { it.query(DownloadManager.Query()) }.getOrNull() }
        if (cursor != null) cursor.use {
            val titleIndex = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val statusIndex = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val bytesIndex = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIndex = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val timeIndex = it.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
            while (it.moveToNext()) {
                rows.add(DownloadEntry(
                    title = if (titleIndex >= 0) it.getString(titleIndex).orEmpty() else "Descarga",
                    status = if (statusIndex >= 0) it.getInt(statusIndex) else -1,
                    bytes = if (bytesIndex >= 0) it.getLong(bytesIndex) else 0L,
                    total = if (totalIndex >= 0) it.getLong(totalIndex) else 0L,
                    completedAt = if (timeIndex >= 0) it.getLong(timeIndex) else 0L,
                ))
            }
        }
        NativeApkInsights.downloads(this).forEach { record ->
            val catalogApp = catalog[record.appId]
            val name = record.appName.takeUnless { it == record.appId }
                ?: catalogApp?.name
                ?: record.appId
            rows.add(DownloadEntry(
                title = name,
                status = DownloadManager.STATUS_SUCCESSFUL,
                bytes = record.sizeBytes,
                total = record.sizeBytes,
                source = "CodeHub",
                appId = record.appId,
                packageName = record.packageName.ifBlank { catalogApp?.packageName.orEmpty() },
                version = record.version,
                completedAt = record.at,
            ))
        }
        return rows.sortedByDescending { it.completedAt }
    }

    private fun fetchInstalledApps(catalog: Map<String, AppEntry>): List<AppEntry> {
        @Suppress("DEPRECATION")
        val installedApps = packageManager.getInstalledApplications(0)
        return installedApps.asSequence()
            .filter { info -> info.packageName != packageName && (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
            .mapNotNull { info ->
                val version = try {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(info.packageName, 0).versionName ?: "desconocida"
                } catch (_: Exception) { return@mapNotNull null }
                val managed = catalog[info.packageName]
                if (managed != null) managed.copy(installedVersion = version)
                else AppEntry(
                    id = "local:${info.packageName}",
                    name = packageManager.getApplicationLabel(info).toString(),
                    description = "Aplicación instalada en este dispositivo.",
                    category = "Instalada local",
                    repo = "",
                    imageUrl = "",
                    packageName = info.packageName,
                    installedVersion = version,
                )
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
            .toList()
    }

    private fun fetchCatalog(): List<AppEntry> {
        val json = request(CATALOG_API)
        val parsed = parseCatalog(json)
        if (parsed.isEmpty()) error("El catálogo no contiene aplicaciones administradas.")
        getSharedPreferences(PREFS_STORE, MODE_PRIVATE).edit()
            .putString(PREF_CATALOG_CACHE, json).apply()
        return parsed
    }

    private fun loadCachedCatalog(): List<AppEntry> = runCatching {
        val cached = getSharedPreferences(PREFS_STORE, MODE_PRIVATE).getString(PREF_CATALOG_CACHE, null)
            ?: return emptyList()
        parseCatalog(cached)
    }.getOrDefault(emptyList())

    private fun parseCatalog(json: String): List<AppEntry> {
        val rows = if (json.trimStart().startsWith("[")) JSONArray(json) else JSONObject(json).optJSONArray("apps")
        val result = mutableListOf<AppEntry>()
        for (i in 0 until (rows?.length() ?: 0)) {
            val row = rows?.optJSONObject(i) ?: continue
            if (row.optString("source_repo").isBlank() || row.optString("packageName").isBlank()) continue
            result.add(AppEntry.from(row))
        }
        return result
    }

    private fun fetchUpdates(apps: List<AppEntry>): UpdateCheckResult {
        if (apps.isEmpty()) return UpdateCheckResult(emptyMap(), incomplete = false)
        val payload = JSONObject().put("apps", JSONArray().apply {
            apps.forEach { app ->
                put(JSONObject()
                    .put("appId", app.id)
                    .put("version", app.installedVersion)
                    .put("source_repo", app.repo))
            }
        })
        val response = postJson(UPDATES_API, payload.toString())
        val rows = JSONArray(response)
        val updates = mutableMapOf<String, Pair<String, String>>()
        var incomplete = false
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            // Older backend responses don't contain `checked`; a successful
            // legacy row has a version and a download endpoint, while failed
            // lookups returned a null URL. Never turn those failures into "Al día".
            val hasLegacyResult = row.optString("latestVersion").isNotBlank()
                && row.optString("downloadUrl").startsWith("https://", ignoreCase = true)
            val checked = row.optBoolean("checked", hasLegacyResult)
            if (!checked) { incomplete = true; continue }
            if (!row.optBoolean("hasUpdate")) continue
            val id = row.optString("appId")
            if (id.isNotBlank()) updates[id] = row.optString("latestVersion") to row.optString("downloadUrl")
        }
        if (rows.length() < apps.size) incomplete = true
        return UpdateCheckResult(updates, incomplete)
    }

    private fun request(url: String): String = openConnection(url, null)

    private fun postJson(url: String, body: String): String = openConnection(url, body)

    private fun openConnection(url: String, body: String?): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            return BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally { connection.disconnect() }
    }

    private fun renderFilters() {
        filterRow.removeAllViews()
        Filter.values().forEach { option ->
            val selected = filter == option
            val pending = pendingUpdateCount()
            val title = when (option) {
                Filter.ALL -> "Instaladas (${installed.size})"
                Filter.UPDATES -> "Actualizaciones ($pending)"
                Filter.DOWNLOADED -> "Descargas (${downloads.size})"
                Filter.LOCAL -> "Locales (${installed.count { it.repo.isBlank() }})"
                Filter.IGNORED -> "Ignoradas (${installed.count { it.hasUpdate && (it.id in ignoredUpdateIds || snoozedByTracker(it)) }})"
            }
            val chip = label(title,
                13f, if (selected) 0xFF091412.toInt() else 0xFFC6D0CD.toInt(), true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(15), 0, dp(15), 0)
                setBackground(roundRect(if (selected) 0xFF52C8B6.toInt() else 0xFF121A20.toInt(), if (selected) 0 else 0xFF2A3C42.toInt(), dp(22)))
                setOnClickListener { filter = option; renderFilters(); render() }
            }
            filterRow.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(8); topMargin = dp(7) })
        }
        // NativeAppUpdateTracker: pending updates including version-bound snoozes.
        val pending = pendingUpdateCount()
        summaryInstalled.text = installed.size.toString()
        summaryUpdates.text = pending.toString()
        summaryLocal.text = installed.count { it.repo.isBlank() }.toString()
        pendingBadge.text = if (pending > 0) "$pending sin actualizar" else "Al día"
        pendingBadge.visibility = if (pending > 0) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun render() {
        if (!::list.isInitialized) return
        transferViews.clear()
        list.removeAllViews()
        val query = if (::search.isInitialized) search.text.toString().trim().lowercase(Locale.ROOT) else ""
        if (filter == Filter.DOWNLOADED) {
            val visibleDownloads = downloads.filter { it.title.lowercase(Locale.ROOT).contains(query) }
            status.text = "${downloads.size} descargas · historial de CodeHub y del dispositivo"
            if (visibleDownloads.isEmpty()) list.addView(label("Aún no hay descargas. Los APK que bajes desde CodeHub aparecerán aquí.", 14f, 0xFFAAB8B8.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, dp(140)))
            else visibleDownloads.forEach { entry ->
                val installedApp = entry.packageName?.takeIf { it.isNotBlank() }
                    ?.let { pkg -> installed.firstOrNull { it.packageName == pkg } }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(15), dp(13), dp(15), dp(13))
                    setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(16)))
                }
                row.addView(label(entry.title, 14f, 0xFFF2F5F1.toInt(), true))
                val progress = if (entry.total > 0) " · ${entry.bytes * 100 / entry.total}%" else ""
                val detail = if (entry.source == "CodeHub") {
                    val date = if (entry.completedAt > 0) java.text.SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(java.util.Date(entry.completedAt)) else ""
                    listOf("CodeHub", entry.version.takeIf { it.isNotBlank() }?.let { "v$it" }, date, android.text.format.Formatter.formatShortFileSize(this, entry.bytes))
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                } else downloadStatus(entry.status) + progress
                row.addView(label(detail, 12f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(5), 0, 0) })
                if (entry.source == "CodeHub") {
                    val action = Button(this).apply {
                        text = if (installedApp != null) "Administrar app instalada" else "Volver a la tienda"
                        isAllCaps = false
                        setTextColor(0xFFC6D0CD.toInt())
                        background = roundRect(0xFF17252B.toInt(), 0, dp(12))
                        setOnClickListener {
                            if (installedApp != null) showAppActions(installedApp)
                            else startActivity(Intent(this@NativeMyAppsActivity, NativeStoreActivity::class.java))
                        }
                    }
                    row.addView(action, LinearLayout.LayoutParams(-2, dp(42)).apply { topMargin = dp(9) })
                } else {
                    row.setOnClickListener { startActivity(Intent(this@NativeMyAppsActivity, DownloadsActivity::class.java)) }
                }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            if (downloads.any { it.source != "CodeHub" }) list.addView(Button(this).apply { text = "Administrar descargas del dispositivo"; isAllCaps = false; setTextColor(0xFFC6D0CD.toInt()); background = roundRect(0xFF17252B.toInt(), 0, dp(12)); setOnClickListener { startActivity(Intent(this@NativeMyAppsActivity, DownloadsActivity::class.java)) } })
            return
        }
        val visible = installed.filter { app ->
            when (filter) {
                Filter.UPDATES -> app.hasUpdate && app.id !in ignoredUpdateIds && !snoozedByTracker(app)
                Filter.LOCAL -> app.repo.isBlank()
                Filter.IGNORED -> app.hasUpdate && (app.id in ignoredUpdateIds || snoozedByTracker(app))
                else -> true
            } &&
                "${app.name} ${app.category} ${app.repo} ${app.packageName}".lowercase(Locale.ROOT).contains(query)
        }
        val updateCount = pendingUpdateCount()
        status.text = when {
            refreshing -> "Buscando actualizaciones…"
            bulkUpdating -> status.text
            updateCheckFailed -> "${installed.size} instaladas · no se pudieron verificar actualizaciones"
            else -> "${installed.size} instaladas · $updateCount actualizaciones · ${installed.count { it.repo.isBlank() }} locales"
        }
        if (filter == Filter.UPDATES && updateCount > 0) {
            list.addView(Button(this).apply {
                text = "Actualizar todo · $updateCount"
                isAllCaps = false
                setTextColor(0xFF091412.toInt())
                background = roundRect(0xFF52C8B6.toInt(), 0, dp(14))
                setOnClickListener { updateAll(updates = installed.filter { it.hasUpdate && it.id !in ignoredUpdateIds && !snoozedByTracker(it) }) }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) })
        }
        if (filter == Filter.UPDATES && visible.isNotEmpty()) {
            list.addView(label(
                "Estas versiones instaladas están obsoletas: actualízalas o bórralas con la papelera para liberar espacio.",
                13f, 0xFFAAB8B8.toInt(),
            ).apply { setPadding(dp(4), 0, dp(4), dp(10)) })
        }
        if (visible.isEmpty()) {
            val message = when {
                refreshing -> "Buscando apps instaladas en este dispositivo…"
                installed.isEmpty() && updateCheckFailed -> "No pudimos leer las apps del dispositivo. Toca Actualizar para reintentar."
                installed.isEmpty() -> "No hay aplicaciones de usuario instaladas en este dispositivo."
                filter == Filter.UPDATES && updateCheckFailed -> "No pudimos comprobar las actualizaciones. Toca Actualizar para reintentar."
                filter == Filter.UPDATES -> "Tus apps administradas por CodeHub están al día."
                filter == Filter.LOCAL -> "No hay apps locales que coincidan."
                filter == Filter.IGNORED -> "No has ignorado actualizaciones ni versiones específicas."
                else -> "No encontramos apps instaladas con esa búsqueda."
            }
            list.addView(label(message, 14f, 0xFFAAB8B8.toInt()).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(-1, dp(140)))
        } else visible.forEach { list.addView(appCard(it)) }
    }

    private fun appCard(app: AppEntry): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(11))
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(18)))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = roundRect(0xFF17252B.toInt(), 0, dp(14))
            clipToOutline = true
            try {
                setImageDrawable(packageManager.getApplicationIcon(app.packageName!!))
            } catch (_: Exception) {
                loadCodeHubImage(app.imageUrl)
            }
        }
        card.addView(icon, LinearLayout.LayoutParams(dp(50), dp(50)))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, dp(8), 0) }
        info.addView(label(app.name, 15f, 0xFFF2F5F1.toInt(), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val versionLine = if (app.hasUpdate) "v${app.installedVersion}  →  v${app.latestVersion}" else "v${app.installedVersion} · ${if (app.repo.isBlank()) "Local" else "Al día"}"
        val shownVersion = if (updateCheckFailed && !app.hasUpdate) "v${app.installedVersion} · sin verificar" else versionLine
        info.addView(label(shownVersion, 12f, if (app.hasUpdate) 0xFFF4C783.toInt() else 0xFFAAB8B8.toInt()))
        info.addView(label(app.category, 11f, 0xFFAAB8B8.toInt()))
        card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        card.setOnClickListener { showAppActions(app) }
        if (app.hasUpdate) {
            val hasDirectApk = isDirectApkUrl(app.downloadUrl)
            val update = Button(this).apply {
                text = when {
                    app.id in activeTransfers -> "Descargando…"
                    hasDirectApk -> "Actualizar"
                    else -> "Ver release"
                }
                isAllCaps = false
                textSize = 12f
                setTextColor(if (hasDirectApk) 0xFF091412.toInt() else 0xFFC6D0CD.toInt())
                background = roundRect(if (hasDirectApk) 0xFF52C8B6.toInt() else 0xFF17252B.toInt(), 0, dp(12))
                isEnabled = app.id !in activeTransfers
                setOnClickListener { if (hasDirectApk) confirmUpdate(app) else openRelease(app) }
            }
            card.addView(update, LinearLayout.LayoutParams(-2, dp(42)))
        }
        val uninstall = android.widget.ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_delete)
            setColorFilter(0xFFF08783.toInt())
            contentDescription = "Desinstalar ${app.name} y liberar espacio"
            background = roundRect(0xFF251D20.toInt(), 0xFF50363A.toInt(), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { requestUninstall(app) }
        }
        card.addView(uninstall, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(5) })
        container.addView(card)
        activeTransfers[app.id]?.let { transfer ->
            val percent = if (transfer.total > 0) (transfer.downloaded * 100 / transfer.total).toInt().coerceIn(0, 100) else 0
            val progressText = label(
                if (transfer.total > 0) "Actualizando · $percent%" else "Descargando actualización · ${android.text.format.Formatter.formatShortFileSize(this, transfer.downloaded)}",
                10f, 0xFF5BD6C1.toInt(), true,
            )
            val progress = NativeProgressRail(this).apply {
                trackColor = 0xFF223A37.toInt()
                indicatorColor = 0xFF5BD6C1.toInt()
                setProgress(if (transfer.total > 0) percent else -1)
            }
            container.addView(progressText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            container.addView(progress, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(5) })
            transferViews[app.id] = progress to progressText
        }
        return container
    }

    private fun isDirectApkUrl(url: String): Boolean =
        url.endsWith(".apk", true) || url.contains(".apk?", true) ||
            (url.startsWith("$CATALOG_API/", true) && url.endsWith("/download", true))

    private fun confirmUpdate(app: AppEntry) {
        val url = app.downloadUrl
        if (url.isBlank() || url == "#") {
            Toast.makeText(this, "No hay un APK directo disponible para esta versión", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Actualizar ${app.name}")
            .setMessage("Versión instalada: ${app.installedVersion}\nNueva versión: ${app.latestVersion}")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                NativeStoreInstallFlow.request(this) { preferSilent ->
                    if (app.id in activeTransfers) return@request
                    activeTransfers[app.id] = TransferProgress(0, -1)
                    render()
                    NativeStoreApkInstaller.start(applicationContext, url, app.id, app.packageName, preferSilent, app.name, this,
                        object : NativeStoreApkInstaller.Listener {
                            override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                                if (isFinishing || isDestroyed) return
                                activeTransfers[app.id] = TransferProgress(downloadedBytes, totalBytes)
                                transferViews[app.id]?.let { (bar, text) ->
                                    val percent = if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0
                                    bar.setProgress(if (totalBytes > 0) percent else -1)
                                    val status = if (totalBytes > 0) "ACTUALIZANDO  ·  $percent%" else "DESCARGANDO ACTUALIZACIÓN  ·  ${android.text.format.Formatter.formatShortFileSize(this@NativeMyAppsActivity, downloadedBytes)}"
                                    if (totalBytes <= 0 || percent == 100 || percent % 5 == 0) text.text = status
                                }
                            }

                            override fun onInstalling(detail: String) {
                                if (isFinishing || isDestroyed) return
                                val msg = detail.ifBlank { "Instalando con el motor autorizado…" }
                                transferViews[app.id]?.let { (bar, text) ->
                                    bar.setProgress(-1)
                                    NativeMotion.morphText(text, msg.uppercase(Locale.getDefault()))
                                }
                            }

                            override fun onFinished(status: NativeStoreApkInstaller.Status, message: String) {
                                activeTransfers.remove(app.id)
                                if (isFinishing || isDestroyed) return
                                renderFilters(); render()
                                when (status) {
                                    NativeStoreApkInstaller.Status.INSTALLED -> {
                                        Toast.makeText(this@NativeMyAppsActivity, "${app.name} se actualizó.", Toast.LENGTH_LONG).show()
                                        NativeAppUpdateTracker.recordInstalled(applicationContext, app.id, app.latestVersion)
                                    }
                                    NativeStoreApkInstaller.Status.INSTALLER_OPENED -> Toast.makeText(this@NativeMyAppsActivity,
                                        (message.takeIf { it.isNotBlank() }?.plus(" · ") ?: "") + "APK lista · confirma la actualización de ${app.name}.", Toast.LENGTH_LONG).show()
                                    NativeStoreApkInstaller.Status.SIGNATURE_MISMATCH -> AlertDialog.Builder(this@NativeMyAppsActivity)
                                        .setTitle("La firma de ${app.name} cambió")
                                        .setMessage(message)
                                        .setNegativeButton("Cancelar", null)
                                        .setPositiveButton("Desinstalar y reinstalar") { _, _ ->
                                            val packageName = app.packageName?.takeIf { it.isNotBlank() }
                                            if (packageName == null) {
                                                Toast.makeText(
                                                    this@NativeMyAppsActivity,
                                                    "No se pudo identificar el paquete de ${app.name}; no se desinstaló nada.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                NativeStoreApkInstaller.reinstallAfterSignatureChange(
                                                    applicationContext, app.id, packageName, this@NativeMyAppsActivity, this)
                                            }
                                        }
                                        .show()
                                    NativeStoreApkInstaller.Status.READY_BACKGROUND -> Toast.makeText(this@NativeMyAppsActivity,
                                        (message.takeIf { it.isNotBlank() }?.plus(" · ") ?: "") + "Actualización lista en segundo plano · toca la notificación para instalar.", Toast.LENGTH_LONG).show()
                                    NativeStoreApkInstaller.Status.CANCELLED -> Toast.makeText(this@NativeMyAppsActivity, "Actualización cancelada.", Toast.LENGTH_SHORT).show()
                                    NativeStoreApkInstaller.Status.FAILED -> AlertDialog.Builder(this@NativeMyAppsActivity)
                                        .setTitle("No se pudo actualizar ${app.name}")
                                        .setMessage(message)
                                        .setPositiveButton("Entendido", null)
                                        .show()
                                }
                            }
                        },
                        emptyList(),
                        app.repo.takeIf { it.isNotBlank() },
                    )
                }
            }
            .show()
    }

    private fun openRelease(app: AppEntry) {
        startActivity(Intent(this, NativeStoreActivity::class.java)
            .putExtra(NativeStoreActivity.EXTRA_SEARCH_QUERY, app.name))
    }

    private fun showAppActions(app: AppEntry) {
        val pkg = app.packageName ?: return
        val actions = mutableListOf("Abrir", "Desinstalar")
        if (app.hasUpdate) actions.add(if (app.id in ignoredUpdateIds || snoozedByTracker(app)) "Mostrar actualización" else "Ignorar actualización")
        AlertDialog.Builder(this)
            .setTitle(app.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        val launch = packageManager.getLaunchIntentForPackage(pkg)
                        if (launch != null) startActivity(launch)
                        else Toast.makeText(this, "Esta app no tiene una pantalla de inicio", Toast.LENGTH_SHORT).show()
                    }
                    1 -> requestUninstall(app)
                    else -> toggleIgnoredUpdate(app)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun requestUninstall(app: AppEntry) {
        val pkg = app.packageName ?: return
        val storeTransfer = NativeStoreApkInstaller.transfers.value[app.id]
        val storeInstallInProgress = storeTransfer?.isActive() == true
        if (app.id in activeTransfers || storeInstallInProgress) {
            Toast.makeText(this, "Espera a que termine la descarga o instalación de ${app.name}.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Desinstalar ${app.name}")
            .setMessage("Android abrirá su desinstalador para confirmar. Al completar, Android eliminará la app y sus datos; CodeHub limpiará los APK temporales de esta app.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                try {
                    pendingUninstallPackage = pkg
                    pendingUninstallAppId = app.id
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                } catch (_: Exception) {
                    pendingUninstallPackage = null
                    pendingUninstallAppId = null
                    Toast.makeText(this, "No se pudo abrir el desinstalador", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun toggleIgnoredUpdate(app: AppEntry) {
        val permanent = app.id in ignoredUpdateIds
        val snoozed = snoozedByTracker(app)
        if (permanent || snoozed) {
            ignoredUpdateIds.remove(app.id)
            NativeAppUpdateTracker.restoreIgnored(this, app.id)
            getSharedPreferences("codehub_store", MODE_PRIVATE).edit()
                .putStringSet("ignored_updates", ignoredUpdateIds.toSet()).apply()
            renderFilters(); render()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Ignorar actualización de ${app.name}")
            .setItems(arrayOf(
                "Sólo la versión v${app.latestVersion} (reaparece si hay otra)",
                "Todas las versiones (siempre)",
            )) { _, which ->
                if (which == 0) {
                    NativeAppUpdateTracker.ignoreVersion(this, app.id, app.latestVersion)
                } else {
                    ignoredUpdateIds.add(app.id)
                    getSharedPreferences("codehub_store", MODE_PRIVATE).edit()
                        .putStringSet("ignored_updates", ignoredUpdateIds.toSet()).apply()
                }
                renderFilters(); render()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun updateAll(updates: List<AppEntry>) {
        if (bulkUpdating || updates.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Actualizar ${updates.size} apps")
            .setMessage("CodeHub descargará e instalará las actualizaciones en secuencia con el motor autorizado. Mantén la app abierta hasta que termine.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                NativeStoreInstallFlow.request(this) { preferSilent ->
                    if (!preferSilent) {
                        Toast.makeText(this, "La actualización por lotes requiere el motor de instalación activo y autorizado.", Toast.LENGTH_LONG).show()
                        return@request
                    }
                    bulkUpdating = true
                    executor.execute {
                        var completed = 0
                        val failures = mutableListOf<String>()
                        updates.forEachIndexed { index, app ->
                            if (Thread.currentThread().isInterrupted || isFinishing || isDestroyed)
                                return@forEachIndexed
                            val url = app.downloadUrl
                            if (!url.startsWith("https://")) {
                                failures.add("${app.name}: no hay un APK directo disponible.")
                                return@forEachIndexed
                            }
                            val file = File(cacheDir, "codehub-update-$index.apk")
                            try {
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed)
                                        status.text = "Actualizando ${index + 1}/${updates.size}: ${app.name}"
                                }
                                val connection = URL(url).openConnection() as HttpURLConnection
                                try {
                                    connection.connectTimeout = 15_000
                                    connection.readTimeout = 90_000
                                    if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
                                    val length = connection.contentLengthLong
                                    if (length > MAX_UPDATE_APK_BYTES) error("APK supera el límite de 250 MB")
                                    connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                                    if (!file.isFile || file.length() < 1024L) error("el archivo descargado está vacío o incompleto")
                                    if (file.length() > MAX_UPDATE_APK_BYTES) error("APK supera el límite de 250 MB")
                                } finally { connection.disconnect() }
                                ShizukuInstaller.installSilently(applicationContext, file.absolutePath)
                                completed++
                                NativeAppUpdateTracker.recordInstalled(applicationContext, app.id, app.latestVersion)
                            } catch (error: Exception) {
                                failures.add("${app.name}: ${error.message ?: "falló la instalación"}")
                            } finally { file.delete() }
                        }
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            bulkUpdating = false
                            val result = if (failures.isEmpty()) "$completed apps actualizadas"
                                else "$completed actualizadas · ${failures.size} con error: ${failures.first()}"
                            Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                            refreshApps()
                        }
                    }
                }
            }
            .show()
    }

    private fun downloadStatus(status: Int): String = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Descarga completada"
        DownloadManager.STATUS_RUNNING -> "Descargando"
        DownloadManager.STATUS_PENDING -> "En espera"
        DownloadManager.STATUS_PAUSED -> "Pausada"
        DownloadManager.STATUS_FAILED -> "Error de descarga"
        else -> "Estado de descarga"
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun roundRect(color: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        NativeStorePresence.visible = true
        if (!hasLoaded) return
        val packageToCheck = pendingUninstallPackage
        val appIdToClean = pendingUninstallAppId
        pendingUninstallPackage = null
        pendingUninstallAppId = null
        if (packageToCheck == null) {
            refreshApps()
            return
        }
        executor.execute {
            val stillInstalled = runCatching {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageToCheck, 0)
            }.isSuccess
            val cleanedBytes = if (!stillInstalled && appIdToClean != null)
                NativeStoreApkInstaller.cleanupAppFiles(applicationContext, appIdToClean) else 0L
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!stillInstalled) {
                    val reclaimed = android.text.format.Formatter.formatShortFileSize(this, cleanedBytes)
                    Toast.makeText(this, "App desinstalada · ${if (cleanedBytes > 0) "$reclaimed temporales limpiados" else "Android limpió sus datos"}", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "La app sigue instalada; no se eliminaron archivos.", Toast.LENGTH_SHORT).show()
                }
                refreshApps()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        NativeStorePresence.visible = false
    }

    private data class AppEntry(
        val id: String,
        val name: String,
        val description: String,
        val category: String,
        val repo: String,
        val imageUrl: String,
        val packageName: String?,
        val installedVersion: String? = null,
        var latestVersion: String = "",
        var downloadUrl: String = "",
    ) {
        val hasUpdate get() = latestVersion.isNotBlank()

        companion object {
            fun from(row: JSONObject) = AppEntry(
                id = row.optString("appId"),
                name = row.optString("nombre", row.optString("appId")),
                description = row.optString("descripcion"),
                category = row.optString("categoria", "Utilidades"),
                repo = row.optString("source_repo"),
                imageUrl = row.optString("imagen"),
                packageName = row.optString("packageName").takeIf { it.isNotBlank() },
            )
        }
    }

    private data class UpdateCheckResult(
        val byAppId: Map<String, Pair<String, String>>,
        val incomplete: Boolean,
    )

    private data class DownloadEntry(
        val title: String,
        val status: Int,
        val bytes: Long,
        val total: Long,
        val source: String = "Dispositivo",
        val appId: String? = null,
        val packageName: String? = null,
        val version: String = "",
        val completedAt: Long = 0,
    )
}
