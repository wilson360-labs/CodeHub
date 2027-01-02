package com.codehub.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

/** Native Open Source catalog for the Android app. The web catalog remains the source of truth. */
class NativeStoreActivity : Activity() {
    companion object {
        const val EXTRA_APK_URL = "native_store_apk_url"
        const val EXTRA_APP_ID = "native_store_app_id"
        const val EXTRA_SEARCH_QUERY = "native_store_search_query"
        const val EXTRA_PACKAGE_NAME = "native_store_package_name"
        private const val API = "https://codehub-backend.tail3316ae.ts.net/api/apps"
        private const val RATINGS_API = "https://codehub-backend.tail3316ae.ts.net/api/ratings"
        private const val CATALOG_CACHE_FILE = "native_store_catalog_v1.json"
        private val WINDOWS_APIS = listOf(
            "https://raw.githubusercontent.com/RookieEnough/Orion-Data/main/apps.json",
            "https://cdn.jsdelivr.net/gh/RookieEnough/Orion-Data@main/apps.json",
            "https://raw.githack.com/RookieEnough/Orion-Data/main/apps.json",
        )
        private val OPEN_SOURCE_ICON_ASSETS = mapOf(
            "os-app-manager" to "app-manager.png",
            "os-key-mapper" to "key-mapper.png",
            "os-simpmusic" to "simpmusic.png",
            "os-metrolist" to "metrolist.png",
            "os-spotube" to "spotube.png",
            "os-auxio" to "auxio.png",
            "os-newpipe" to "newpipe.png",
            "os-libretube" to "libretube.png",
            "os-ytdlnis" to "ytdlnis.png",
            "os-next-player" to "next-player.png",
            "os-protonvpn" to "protonvpn.png",
            "os-mullvad-vpn" to "mullvadvpn.png",
            "os-rustdesk" to "rustdesk.png",
            "os-duckduckgo-privacy-browser" to "duckduckgo-browser.png",
            "os-obtainium" to "obtainium.png",
            "os-aurora-store" to "aurora-store.png",
            "os-bitwarden" to "bitwarden.png",
            "os-librera-reader" to "librera-reader.png",
            "os-komikku" to "komikku.png",
            "os-termux" to "termux.png",
            "os-orbot" to "orbot.png",
            "os-signal" to "os-signal.png",
            "os-mihon" to "mihon.png",
            "os-shizuku" to "os-shizuku.png",
            "os-lsposed" to "os-lsposed.png",
            "os-vlc-para-android" to "os-vlc-para-android.png",
            "os-seal" to "os-seal.png",
            "os-netguard" to "os-netguard.png",
            "os-adaway" to "os-adaway.png",
            "os-antennapod" to "os-antennapod.png",
            "os-nextcloud" to "os-nextcloud.png",
            "os-amaze-file-manager" to "os-amaze-file-manager.png",
            "os-tusky" to "os-tusky.png",
            "os-k-9-mail" to "os-k-9-mail.png",
            "os-acca" to "acca.png",
            "os-hail" to "hail.png",
            "os-canta" to "canta.png",
            "os-fossify-gallery" to "fossify-gallery.png",
            "os-fossify-file-manager" to "fossify-file-manager.png",
            "os-refreezer" to "refreezer.png",
            "os-whatsave" to "whatsave.png",
            "os-tasks" to "os-tasks.png",
            "os-material-files" to "os-material-files.png",
            "os-syncthing" to "os-syncthing.png",
            "tool-ashellyou" to "tool-ashellyou.svg",
            "tool-shizuku" to "os-shizuku.png",
            "tool-dirtyfrag" to "tool-dirtyfrag.svg",
            "tool-ksu-samsung" to "tool-ksu-samsung.svg",
            "tool-ghostsam" to "tool-ghostsam.svg",
            "tool-kernelsu" to "tool-kernelsu.svg",
            "tool-kernelsu-next" to "tool-kernelsu-next.svg",
            "tool-kowsu" to "tool-kowsu.svg",
            "tool-bakasu" to "tool-bakasu.svg",
        )
        /** Iconos empaquetados en el APK: las herramientas curadas se ven sin depender del CDN. */
        private val CURATED_TOOL_ICONS = mapOf(
            "tool-ashellyou" to R.drawable.ic_tool_ashellyou,
            "tool-shizuku" to R.drawable.ic_tool_shizuku,
            "tool-dirtyfrag" to R.drawable.ic_tool_dirtyfrag,
            "tool-ksu-samsung" to R.drawable.ic_tool_ksu_samsung,
            "tool-ghostsam" to R.drawable.ic_tool_ghostsam,
            "tool-kernelsu" to R.drawable.ic_tool_kernelsu,
            "tool-kernelsu-next" to R.drawable.ic_tool_kernelsu_next,
            "tool-kowsu" to R.drawable.ic_tool_kowsu,
            "tool-bakasu" to R.drawable.ic_tool_bakasu,
        )
        private const val MY_APPS_REQUEST = 301
    }

    private enum class StoreSort(val label: String) { HOME("Inicio"), NAME("A–Z"), RATING("Mejor valoradas"), UPDATED("Novedades") }
    private enum class Collection(val label: String, val terms: List<String>) {
        ALL("Todas", emptyList()),
        PRODUCTIVITY("Productividad", listOf("productividad", "tareas", "notas", "office", "calendario")),
        MEDIA("Multimedia", listOf("multimedia", "música", "musica", "video", "vídeo", "audio", "reproductor")),
        READING("Lectura", listOf("lectura", "lector", "libros", "reader", "rss")),
        FILES("Archivos", listOf("archivos", "file manager", "files", "gestor de archivos"));

        fun matches(app: AppEntry): Boolean {
            if (this == ALL) return true
            val text = "${app.category} ${app.name} ${app.description}".lowercase(Locale.ROOT)
            return terms.any { text.contains(it) }
        }
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val apps = mutableListOf<AppEntry>()
    private val activeTransfers = mutableMapOf<String, TransferProgress>()
    private val transferViews = mutableMapOf<String, Pair<NativeProgressRail, TextView>>()
    private val heroHandler = Handler(Looper.getMainLooper())
    private lateinit var appList: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var collectionChips: LinearLayout
    private lateinit var search: EditText
    private lateinit var status: TextView
    private lateinit var platformDock: LinearLayout
    private lateinit var subtitle: TextView
    private lateinit var favoritesButton: Button
    private lateinit var sortButton: Button
    private var category = "Todas"
    private var collection = Collection.ALL
    private var selectedPlatform = "Android"
    private var sort = StoreSort.HOME
    private var favoritesOnly = false
    private val favoriteIds = mutableSetOf<String>()
    private var windowsCatalogFailed = false
    private var windowsCatalogLoading = true
    private var catalogLoaded = false
    private var catalogFailed = false
    private var detailDialog: android.app.Dialog? = null
    private var detailRing: NativeRingButton? = null
    private var detailActionIcon: ImageView? = null
    private var detailAppId: String? = null
    private var detailCta: TextView? = null
    private var detailButtonTitle: TextView? = null
    private var heroFrame: FrameLayout? = null
    private var heroApps: List<AppEntry> = emptyList()
    private var heroIndex = 0
    private var storeVisible = false
    private val searchRender = Runnable { if (!isFinishing && !isDestroyed) render() }

    private val heroRotator = object : Runnable {
        override fun run() {
            val frame = heroFrame ?: return
            if (heroApps.size < 2 || isFinishing || isDestroyed) return
            heroIndex = (heroIndex + 1) % heroApps.size
            val next = featuredCard(heroApps[heroIndex]).apply { alpha = 0f; translationY = dp(6).toFloat() }
            frame.removeAllViews()
            frame.addView(next, FrameLayout.LayoutParams(-1, -2))
            NativeMotion.enter(next)
            heroHandler.postDelayed(this, 6_000)
        }
    }

    private data class TransferProgress(val downloaded: Long, val total: Long)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        SystemBars.fit(this)
        favoriteIds.addAll(getSharedPreferences("codehub_store", MODE_PRIVATE).getStringSet("favorites", emptySet()).orEmpty())
        buildScreen()
        consumeSearchQuery()
        loadCatalog()
        NativeStoreAdGateway.preload()
    }

    override fun onResume() {
        super.onResume()
        storeVisible = true
        NativeStorePresence.visible = true
        heroHandler.removeCallbacks(heroRotator)
        if (heroApps.size > 1 && heroFrame != null) heroHandler.postDelayed(heroRotator, 6_000)
        consumePendingInstallTap()
    }

    override fun onPause() {
        storeVisible = false
        heroHandler.removeCallbacks(heroRotator)
        super.onPause()
        NativeStorePresence.visible = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeSearchQuery()
        consumePendingInstallTap()
    }

    private fun consumeSearchQuery() {
        val query = intent?.getStringExtra(EXTRA_SEARCH_QUERY).orEmpty()
        if (query.isBlank() || !::search.isInitialized) return
        intent.removeExtra(EXTRA_SEARCH_QUERY)
        search.setText(query)
        search.setSelection(search.text.length)
    }

    /** Notification "Listo para instalar": completes the APK user-confirmation flow. */
    private fun consumePendingInstallTap() {
        val wantedCategory = intent?.getStringExtra("category").orEmpty()
        if (wantedCategory.isNotBlank()) {
            selectedPlatform = "Android"
            category = wantedCategory
            intent.removeExtra("category")
            if (::favoritesButton.isInitialized) { renderControls(); renderChips(); render() }
        }
        val appId = intent?.getStringExtra(NativeStoreDownloadService.EXTRA_TAP_APP_ID).orEmpty()
        if (appId.isBlank()) return
        if (NativeStoreApkInstaller.pendingApkFile(appId) == null) {
            Toast.makeText(this, "El APK debe descargarse de nuevo: reinicia la instalación desde la ficha.",
                Toast.LENGTH_LONG).show()
            intent.removeExtra(NativeStoreDownloadService.EXTRA_TAP_APP_ID)
            return
        }
        if (NativeStoreApkInstaller.launchUserInstall(this, appId)) {
            NativeStoreApkInstaller.clearState(appId)
            Toast.makeText(this, "Instalación de ${NativeStoreApkInstaller.displayName(appId)} · confirma en Android.",
                Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "No se pudo preparar la instalación", Toast.LENGTH_SHORT).show()
        }
        intent.removeExtra(NativeStoreDownloadService.EXTRA_TAP_APP_ID)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A1015.toInt())
            setPadding(dp(18), dp(14), dp(18), 0)
        }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(label("CodeHub · código abierto", 10f, 0xFF6BD6C4.toInt(), true))
        titleBlock.addView(label("CodeHub Store", 25f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(2), 0, 0) })
        top.addView(titleBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val myApps = Button(this).apply {
            text = "Mis apps"
            textSize = 12f
            isAllCaps = false
            setTextColor(0xFF091412.toInt())
            background = roundRect(0xFF52C8B6.toInt(), 0, dp(14))
            elevation = dp(2).toFloat()
            setOnClickListener { startActivityForResult(Intent(this@NativeStoreActivity, NativeMyAppsActivity::class.java), MY_APPS_REQUEST) }
        }
        top.addView(myApps, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(6) })
        val downloads = ImageView(this).apply {
            setImageResource(R.drawable.ic_store_download)
            setColorFilter(0xFFC6D0CD.toInt())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            contentDescription = "Descargas"
            isClickable = true
            isFocusable = true
            setOnClickListener { startActivity(Intent(this@NativeStoreActivity, NativeMyAppsActivity::class.java).putExtra(NativeMyAppsActivity.EXTRA_INITIAL_FILTER, "DOWNLOADED")) }
        }
        top.addView(downloads, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(5) })
        val refresh = ImageView(this).apply {
            setImageResource(R.drawable.ic_store_refresh)
            setColorFilter(0xFFC6D0CD.toInt())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            contentDescription = "Actualizar catálogo"
            isClickable = true
            isFocusable = true
            setOnClickListener { loadCatalog() }
        }
        top.addView(refresh, LinearLayout.LayoutParams(dp(42), dp(42)))
        refresh.contentDescription = "Actualizar catálogo"
        root.addView(top)
        subtitle = label("Catálogo · descargas y versiones", 13f, 0xFFB3C2C0.toInt()).apply {
            setPadding(0, dp(3), 0, 0)
        }
        root.addView(subtitle)

        search = EditText(this).apply {
            setSingleLine(true)
            textSize = 15f
            setTextColor(0xFFF2F5F1.toInt())
            setHintTextColor(0xFF74858B.toInt())
            hint = "Buscar apps, categorías..."
            setPadding(dp(16), 0, dp(16), 0)
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(16)))
        }
        search.setOnFocusChangeListener { _, hasFocus ->
            search.setBackground(roundRect(0xFF121A20.toInt(), if (hasFocus) 0xFF6CDCCB.toInt() else 0xFF2A3C42.toInt(), dp(16)))
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                heroHandler.removeCallbacks(searchRender)
                heroHandler.postDelayed(searchRender, 180L)
            }
            override fun afterTextChanged(editable: Editable?) = Unit
        })

        val browseControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        favoritesButton = Button(this).apply {
            isAllCaps = false
            setTextColor(0xFFE7EEEB.toInt())
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            setOnClickListener { favoritesOnly = !favoritesOnly; renderControls(); render() }
        }
        browseControls.addView(favoritesButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) })
        sortButton = Button(this).apply {
            isAllCaps = false
            setTextColor(0xFFE7EEEB.toInt())
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            setOnClickListener { showSortOptions() }
        }
        browseControls.addView(sortButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(browseControls, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        renderControls()

        val collectionScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        collectionChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        collectionScroll.addView(collectionChips)
        root.addView(collectionScroll, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) })
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipScroll.addView(chips)
        root.addView(chipScroll, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })

        status = label("Conectando al catálogo…", 13f, 0xFFAAB8B8.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(34)))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        var downY = 0f
        scroll.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> downY = event.y
                android.view.MotionEvent.ACTION_UP -> {
                    if (view.scrollY == 0 && event.y - downY > dp(88)) {
                        loadCatalog()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        appList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(20))
        }
        scroll.addView(appList)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(buildPlatformDock(), LinearLayout.LayoutParams(-1, dp(68)).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        setContentView(root)
        SystemBars.applyInsets(this)
    }

    private fun buildPlatformDock(): View {
        platformDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(24)))
        }
        renderPlatformDock()
        return platformDock
    }

    private fun renderPlatformDock() {
        platformDock.removeAllViews()
        listOf("Android", "Windows").forEach { platform ->
            val active = selectedPlatform == platform
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                setBackground(roundRect(if (active) 0xFF1D4644.toInt() else 0x00151522, 0, dp(19)))
                contentDescription = "Mostrar apps para $platform"
                setOnClickListener { selectPlatform(platform) }
            }
            item.addView(View(this@NativeStoreActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) 0xFF52C8B6.toInt() else 0xFF74858B.toInt())
                }
            }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
            item.addView(label(platform, 14f, if (active) 0xFF80DBCB.toInt() else 0xFFC6D0CD.toInt(), true))
            platformDock.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
    }

    private fun selectPlatform(platform: String) {
        if (selectedPlatform == platform) return
        selectedPlatform = platform
        category = "Todas"
        collection = Collection.ALL
        if (::search.isInitialized) search.setText("")
        subtitle.text = if (platform == "Android") "Apps Open Source para Android" else "Aplicaciones para Windows · requieren una PC"
        renderPlatformDock()
        renderChips()
        render()
    }

    private fun loadCatalog() {
        status.text = "Actualizando catálogo…"
        catalogFailed = false
        windowsCatalogLoading = true
        executor.execute {
            var connection: HttpURLConnection? = null
            val cachedCatalog = mergeCuratedApps(readCatalogCache())
            val cachedWindows = cachedCatalog.filter { it.platform == "Windows" }
            if (cachedCatalog.isNotEmpty()) runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                apps.clear()
                apps.addAll(cachedCatalog)
                catalogLoaded = true
                renderControls()
                renderChips()
                render()
            }
            try {
                connection = URL(API).openConnection() as HttpURLConnection
                connection.connectTimeout = 12_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("Accept", "application/json")
                val code = connection.responseCode
                if (code !in 200..299) error("HTTP $code")
                val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
                val json = body.trim()
                val rows: JSONArray? = if (json.startsWith("[")) JSONArray(json)
                    else JSONObject(json).optJSONArray("apps")
                val loaded = mutableListOf<AppEntry>()
                for (index in 0 until (rows?.length() ?: 0)) {
                    val row = rows?.optJSONObject(index) ?: continue
                    if (row.optString("source_repo").isEmpty()) continue
                    val app = AppEntry.from(row)
                    if (app.id.isNotEmpty()) loaded.add(app)
                }
                val ratings = fetchRatings()
                loaded.replaceAll { app -> ratings[app.id]?.let { app.copy(ratingAverage = it.first, ratingCount = it.second) } ?: app }
                loaded.sortBy { it.name.lowercase(Locale.ROOT) }
                val withCachedWindows = mergeCuratedApps(loaded + cachedWindows)
                writeCatalogCache(withCachedWindows)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    apps.clear()
                    apps.addAll(withCachedWindows)
                    catalogLoaded = true
                    renderControls()
                    if (apps.none { it.category == category } && category != "Todas") category = "Todas"
                    renderChips()
                    render()
                }
                val windows = fetchWindowsCatalog()
                windowsCatalogFailed = windows == null
                windowsCatalogLoading = false
                val refreshedCatalog = mergeCuratedApps(loaded + (windows ?: cachedWindows))
                if (windows != null) writeCatalogCache(refreshedCatalog)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    apps.clear()
                    apps.addAll(refreshedCatalog)
                    if (selectedPlatform == "Windows") renderChips()
                    render()
                }
            } catch (error: Exception) {
                windowsCatalogLoading = false
                catalogFailed = true
                runOnUiThread {
                    status.text = if (apps.isEmpty()) "No se pudo conectar. Toca ⟳ para reintentar."
                    else "No se pudo actualizar · mostrando el catálogo anterior"
                    render()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    /** Windows entries are browse-only on Android; the source catalog stays owned by Orion Data. */
    private fun curatedLocalApps(): List<AppEntry> = listOf(
        AppEntry(
            id = "tool-ashellyou",
            name = "aShell You",
            description = "Terminal ADB local para ejecutar comandos en el dispositivo (útil para guía CodeService/ADB).",
            category = "Herramientas ADB",
            version = "latest",
            repo = "DP-Hridayan/aShellYou",
            imageUrl = "",
            changelog = "Herramienta open source para comandos ADB locales.",
            verified = true,
            tag = "ADB",
            platform = "Android",
            downloadUrl = "",
            packageName = "in.hridayan.ashell"
        ),
        AppEntry(
            id = "tool-shizuku",
            name = "Shizuku",
            description = "Servicio ADB/Root para apps. Útil como referencia de conexión ADB; CodeSu ya incluye su propio CodeService.",
            category = "Herramientas ADB",
            version = "latest",
            repo = "RikkaApps/Shizuku",
            imageUrl = "",
            changelog = "Herramienta open source de referencia ADB/Root.",
            verified = true,
            tag = "ADB",
            platform = "Android",
            downloadUrl = "",
            packageName = "moe.shizuku.privileged.api"
        ),
        AppEntry(
            id = "tool-dirtyfrag",
            name = "DirtyFrag Root",
            description = "Root temporal para Samsung vía CVE-2026-43284. Requiere SU manager con libksud.so; el root se pierde al reiniciar.",
            category = "Herramientas ADB",
            version = "1.19",
            repo = "mitschud/DirtyFrag",
            imageUrl = "",
            changelog = "Exploit de página de caché para Samsung; sigue la guía del repo para tu modelo y kernel.",
            verified = true,
            tag = "ROOT",
            platform = "Android",
            downloadUrl = "https://github.com/mitschud/DirtyFrag/releases/download/v1.19/DirtyFrag-v1.19.apk",
            packageName = "df.root"
        ),
        AppEntry(
            id = "tool-ksu-samsung",
            name = "KSU para Samsung (recomendado)",
            description = "KernelSU de diabl0w para Samsung: SU manager con libksud.so requerido por DirtyFrag Root.",
            category = "Herramientas ADB",
            version = "samsung-v2.2",
            repo = "diabl0w/KernelSU",
            imageUrl = "",
            changelog = "Build Samsung v2.2 recomendada en la guía de root temporal; instala después del loader.",
            verified = true,
            tag = "ROOT",
            platform = "Android",
            downloadUrl = "https://github.com/diabl0w/KernelSU/releases/download/samsung-v2.2/KernelSU_samsung-v2.2_32687-release.apk",
            packageName = "me.weishu.kernelsu"
        ),
        AppEntry(
            id = "tool-ghostsam",
            name = "GhostSam Root",
            description = "Toolkit de root temporal para Galaxy S22/S26/Z Fold8 con cadenas Ghostlock y DirtyFrag + app gestora ADB.",
            category = "Herramientas ADB",
            version = "0.2.4",
            repo = "snothin/GhostSam",
            imageUrl = "",
            changelog = "Instalación vía ADB con KernelSU late-load; revisa modelos y kernels compatibles en el repo.",
            verified = true,
            tag = "ROOT",
            platform = "Android",
            downloadUrl = "https://github.com/snothin/GhostSam/releases/download/v0.2.4/GhostSam_0.2.4_62_release.apk",
            packageName = "com.snothin.ghostsam"
        ),
        AppEntry(
            id = "tool-kernelsu",
            name = "KernelSU",
            description = "SU manager oficial de tiann con libksud.so. Alternativa a diabl0w's KernelSU para equipos no Samsung.",
            category = "Herramientas ADB",
            version = "v3.3.2",
            repo = "tiann/KernelSU",
            imageUrl = "",
            changelog = "Requerido por DirtyFrag desde v1.10: libksud.so se toma del manager seleccionado.",
            verified = true,
            tag = "SU",
            platform = "Android",
            downloadUrl = "https://github.com/tiann/KernelSU/releases/download/v3.3.2/KernelSU_v3.3.2_32767-release.apk",
            packageName = "me.weishu.kernelsu"
        ),
        AppEntry(
            id = "tool-kernelsu-next",
            name = "KernelSU-Next",
            description = "KernelSU-Next con libksud.so; variante avanzada para DirtyFrag en equipos no Samsung.",
            category = "Herramientas ADB",
            version = "v3.4.2",
            repo = "KernelSU-Next/KernelSU-Next",
            imageUrl = "",
            changelog = "Release v3.4.2 con APK estándar y variante spoofed.",
            verified = true,
            tag = "SU",
            platform = "Android",
            downloadUrl = "https://github.com/KernelSU-Next/KernelSU-Next/releases/download/v3.4.2/KernelSU_Next_v3.4.2_33355-release.apk",
            packageName = "com.rifsxd.ksunext"
        ),
        AppEntry(
            id = "tool-kowsu",
            name = "KowSU",
            description = "Fork de KernelSU (KOWX712) con libksud.so. Sin APK en Releases: usa el canal oficial t.me/kowsu_build.",
            category = "Herramientas ADB",
            version = "canal oficial",
            repo = "KOWX712/KernelSU",
            imageUrl = "",
            changelog = "Abre el repositorio o t.me/kowsu_build para obtener la variante de tu dispositivo.",
            verified = true,
            tag = "SU",
            platform = "Android",
            downloadUrl = "",
            packageName = "com.kowx712.supermanager"
        ),
        AppEntry(
            id = "tool-bakasu",
            name = "BakaSU (antes ReSukiSU)",
            description = "SU manager basado en KernelSU con libksud.so; sucesor de ReSukiSU para DirtyFrag.",
            category = "Herramientas ADB",
            version = "v1.0.0",
            repo = "Baka-SU/BakaSU",
            imageUrl = "",
            changelog = "Release v1.0.0; elige la variante arm64-v8a o universal para tu dispositivo.",
            verified = true,
            tag = "SU",
            platform = "Android",
            downloadUrl = "https://github.com/Baka-SU/BakaSU/releases/download/v1.0.0/BakaSU_v1.0.0_35341-arm64-v8a-release.apk",
            packageName = "com.resukisu.resukisu"
        )
    )

    private fun mergeCuratedApps(remote: List<AppEntry>): List<AppEntry> {
        val ids = remote.map { it.id }.toMutableSet()
        val merged = remote.toMutableList()
        curatedLocalApps().forEach { if (ids.add(it.id)) merged.add(it) }
        return merged
    }

    private fun readCatalogCache(): List<AppEntry> {
        val file = File(filesDir, CATALOG_CACHE_FILE)
        if (!file.isFile) return emptyList()
        return runCatching {
            val rows = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    AppEntry.fromCache(row)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeCatalogCache(entries: List<AppEntry>) {
        runCatching {
            val rows = JSONArray()
            entries.forEach { rows.put(it.toCacheJson()) }
            val target = File(filesDir, CATALOG_CACHE_FILE)
            val temporary = File(filesDir, "$CATALOG_CACHE_FILE.tmp")
            temporary.writeText(rows.toString(), Charsets.UTF_8)
            if (!temporary.renameTo(target)) {
                target.writeText(rows.toString(), Charsets.UTF_8)
                temporary.delete()
            }
        }
    }

    private fun fetchWindowsCatalog(): List<AppEntry>? {
        WINDOWS_APIS.forEach { endpoint ->
            var connection: HttpURLConnection? = null
            try {
                connection = URL(endpoint).openConnection() as HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 12_000
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode !in 200..299) return@forEach
                val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
                val rows = JSONArray(body)
                val entries = mutableListOf<AppEntry>()
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    if (!row.optString("platform").equals("PC", ignoreCase = true)) continue
                    AppEntry.fromWindows(row)?.let(entries::add)
                }
                return entries
            } catch (_: Exception) {
                // Try Orion Data's CDN mirrors when raw GitHub is unavailable.
            } finally {
                connection?.disconnect()
            }
        }
        return null
    }

    private fun fetchRatings(): Map<String, Pair<Double, Int>> = runCatching {
        val connection = URL(RATINGS_API).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            if (connection.responseCode !in 200..299) return@runCatching emptyMap()
            val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
            val source = JSONObject(body).optJSONObject("ratings") ?: return@runCatching emptyMap()
            buildMap {
                val keys = source.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val rating = source.optJSONObject(id) ?: continue
                    put(id, rating.optDouble("avg") to rating.optInt("count"))
                }
            }
        } finally { connection.disconnect() }
    }.getOrDefault(emptyMap())

    private fun renderChips() {
        if (::collectionChips.isInitialized) {
            collectionChips.removeAllViews()
            Collection.values().forEach { item ->
                val selected = collection == item
                val chip = label(item.label, 12f, if (selected) 0xFF0A1015.toInt() else 0xFFA1E8DC.toInt(), true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), 0, dp(12), 0)
                    background = roundRect(if (selected) 0xFF8AE4D5.toInt() else 0xFF16262B.toInt(), 0xFF365258.toInt(), dp(20))
                    setOnClickListener { collection = item; category = "Todas"; renderChips(); render() }
                }
                collectionChips.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(7); topMargin = dp(4) })
            }
        }
        chips.removeAllViews()
        val categories = linkedSetOf("Todas")
        val collectionApps = apps.filter { it.platform == selectedPlatform && collection.matches(it) }
        collectionApps.forEach { categories.add(it.category) }
        categories.forEach { value ->
            val count = collectionApps.count { value == "Todas" || it.category == value }
            val chip = label("$value · $count", 13f, if (category == value) 0xFF0A1015.toInt() else 0xFFDCE3DF.toInt(), true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(15), 0, dp(15), 0)
                setBackground(roundRect(if (category == value) 0xFF8AE4D5.toInt() else 0xFF121A20.toInt(), if (category == value) 0 else 0xFF2A3C42.toInt(), dp(22)))
                setOnClickListener {
                    category = value
                    renderChips()
                    render()
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(-2, dp(36)).apply {
                rightMargin = dp(8)
                topMargin = dp(8)
            })
        }
    }

    private fun renderControls() {
        if (!::favoritesButton.isInitialized) return
        val count = apps.count { it.platform == selectedPlatform && it.id in favoriteIds }
        favoritesButton.text = (if (favoritesOnly) "♥" else "♡") + " Favoritos ($count)"
        sortButton.text = "Ordenar · ${sort.label}"
    }

    private fun showSortOptions() {
        val options = StoreSort.values()
        AlertDialog.Builder(this)
            .setTitle("Ordenar catálogo")
            .setSingleChoiceItems(options.map { it.label }.toTypedArray(), options.indexOf(sort)) { dialog, which ->
                sort = options[which]
                dialog.dismiss()
                renderControls()
                render()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun toggleFavorite(app: AppEntry) {
        if (!favoriteIds.add(app.id)) favoriteIds.remove(app.id)
        getSharedPreferences("codehub_store", MODE_PRIVATE).edit().putStringSet("favorites", favoriteIds.toSet()).apply()
        renderControls()
        render()
    }

    private fun render() {
        if (!::appList.isInitialized) return
        heroHandler.removeCallbacks(heroRotator)
        heroFrame = null
        transferViews.clear()
        appList.removeAllViews()
        val query = if (::search.isInitialized) search.text.toString().trim().lowercase(Locale.ROOT) else ""
        val matches = apps.filter { app ->
            app.id != "os-kernelsu" && app.platform == selectedPlatform && collection.matches(app) && (category == "Todas" || app.category == category) &&
                (!favoritesOnly || app.id in favoriteIds) &&
                ("${app.name} ${app.description} ${app.category} ${app.repo}".lowercase(Locale.ROOT).contains(query))
        }
        val filtered = when (sort) {
            StoreSort.HOME -> matches
            StoreSort.NAME -> matches.sortedBy { it.name.lowercase(Locale.ROOT) }
            StoreSort.RATING -> matches.sortedWith(compareByDescending<AppEntry> { it.ratingAverage }.thenByDescending { it.ratingCount }.thenBy { it.name })
            StoreSort.UPDATED -> matches.sortedWith(compareByDescending<AppEntry> { it.tag.contains("Actualizada", true) }.thenByDescending { it.updatedAt })
        }
        status.text = when {
            apps.none { it.platform == selectedPlatform } && selectedPlatform == "Windows" && windowsCatalogLoading -> "Cargando catálogo de Windows…"
            apps.none { it.platform == selectedPlatform } && selectedPlatform == "Windows" && windowsCatalogFailed -> "No se pudo cargar el catálogo de Windows. Toca ↻ para reintentar."
            catalogFailed && selectedPlatform == "Android" && apps.any { it.platform == "Android" } -> "Sin conexión · mostrando ${apps.count { it.platform == "Android" }} apps del catálogo"
            apps.none { it.platform == selectedPlatform } -> status.text
            else -> "${filtered.size} aplicaciones disponibles"
        }
        val updatedApps = filtered.filter { it.platform == "Android" && it.tag.contains("Actualizada", ignoreCase = true) }
        val home = selectedPlatform == "Android" && collection == Collection.ALL && category == "Todas" && query.isBlank() && !favoritesOnly && sort == StoreSort.HOME
        val topRated = filtered.filter { it.ratingCount > 0 }
            .sortedWith(compareByDescending<AppEntry> { it.ratingAverage }.thenByDescending { it.ratingCount }).take(8)
        val showcasedIds = mutableSetOf<String>()
        if (home && filtered.isNotEmpty()) {
            heroApps = (topRated.ifEmpty { filtered }).take(5)
            showcasedIds.addAll(heroApps.map { it.id })
            heroIndex %= heroApps.size
            val frame = FrameLayout(this)
            heroFrame = frame
            frame.addView(featuredCard(heroApps[heroIndex]), FrameLayout.LayoutParams(-1, -2))
            appList.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
            if (storeVisible) heroHandler.postDelayed(heroRotator, 6_000)
        }
        val favoriteCategories = if (home) apps.filter { it.id in favoriteIds && it.platform == selectedPlatform }
            .groupingBy { it.category }.eachCount() else emptyMap()
        val recommended = if (favoriteCategories.isNotEmpty()) filtered.filter {
            it.id !in favoriteIds && it.id !in showcasedIds && it.category in favoriteCategories
        }.sortedWith(compareByDescending<AppEntry> { favoriteCategories[it.category] ?: 0 }
            .thenByDescending { it.ratingAverage }.thenBy { it.name }).take(6) else emptyList()
        if (recommended.isNotEmpty()) {
            appList.addView(label("Para ti · según tus favoritos", 18f, 0xFFF2F5F1.toInt(), true).apply {
                setPadding(0, dp(8), 0, dp(10))
            })
            val rail = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            recommended.forEach { row.addView(updateCard(it, it.ratingCount > 0), LinearLayout.LayoutParams(dp(230), -2).apply { rightMargin = dp(10) }) }
            rail.addView(row)
            appList.addView(rail, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            showcasedIds.addAll(recommended.map { it.id })
        }
        val ratedToShow = if (home) topRated.filterNot { it.id in showcasedIds } else emptyList()
        if (home && ratedToShow.isNotEmpty()) {
            appList.addView(label("Mejor valoradas", 18f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(8), 0, dp(10)) })
            val rail = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            ratedToShow.forEach { row.addView(updateCard(it, true), LinearLayout.LayoutParams(dp(230), -2).apply { rightMargin = dp(10) }) }
            rail.addView(row)
            appList.addView(rail, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            showcasedIds.addAll(ratedToShow.map { it.id })
        }
        val updatesToShow = if (home) updatedApps.filterNot { it.id in showcasedIds } else emptyList()
        if (home && updatesToShow.isNotEmpty()) {
            appList.addView(label("Actualizadas recientemente", 18f, 0xFFF2F5F1.toInt(), true).apply {
                setPadding(0, dp(8), 0, dp(10))
            })
            val rail = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            updatesToShow.forEach { row.addView(updateCard(it), LinearLayout.LayoutParams(dp(210), -2).apply { rightMargin = dp(10) }) }
            rail.addView(row)
            appList.addView(rail, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
            showcasedIds.addAll(updatesToShow.map { it.id })
        }
        val catalogApps = if (home) filtered.filterNot { it.id in showcasedIds } else filtered
        if (home && catalogApps.isNotEmpty()) {
            appList.addView(label("Explorar catálogo", 18f, 0xFFF2F5F1.toInt(), true).apply {
                setPadding(0, dp(8), 0, dp(10))
            })
        }
        val useGrid = resources.configuration.smallestScreenWidthDp >= 600
        if (useGrid) {
            catalogApps.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
                pair.forEach { item ->
                    row.addView(appCard(item), LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(6) })
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
                appList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
            }
        } else catalogApps.forEach { appList.addView(appCard(it)) }
        if (filtered.isEmpty() && selectedPlatform == "Windows" && apps.none { it.platform == "Windows" }) {
            val message = when {
                windowsCatalogLoading -> "Cargando catálogo de Windows…"
                windowsCatalogFailed -> "No se pudo cargar el catálogo de Windows. Toca ↻ para reintentar."
                else -> "No hay aplicaciones de Windows disponibles."
            }
            appList.addView(label(message, 14f, 0xFFAAB8B8.toInt()).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(-1, dp(120)))
            return
        }
        if (filtered.isEmpty() && selectedPlatform == "Android") {
            val title: String
            val detail: String
            when {
                !catalogLoaded && !catalogFailed -> {
                    title = "Cargando tienda…"
                    detail = "Conectando con el catálogo Open Source de CodeHub."
                }
                catalogFailed && apps.none { it.platform == "Android" } -> {
                    title = "No pudimos cargar la tienda"
                    detail = "Revisa tu conexión e inténtalo de nuevo."
                }
                apps.none { it.platform == "Android" } -> {
                    title = "El catálogo está vacío"
                    detail = "Vuelve a actualizar para buscar aplicaciones disponibles."
                }
                favoritesOnly && favoriteIds.none { id -> apps.any { it.id == id && it.platform == "Android" } } -> {
                    title = "Aún no guardaste favoritos"
                    detail = "Toca el corazón en una app para tenerla a mano."
                }
                else -> {
                    title = "No encontramos resultados"
                    detail = "Prueba otra búsqueda o limpia los filtros."
                }
            }
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(20), dp(24), dp(20))
                setBackground(roundRect(0xFF121A20.toInt(), 0xFF29383C.toInt(), dp(18)))
            }
            empty.addView(label(title, 17f, 0xFFF2F5F1.toInt(), true).apply { gravity = Gravity.CENTER })
            empty.addView(label(detail, 13f, 0xFFAAB8B8.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(7), 0, dp(10))
            })
            if (title != "Cargando tienda…") {
                val hasAndroidApps = apps.any { it.platform == "Android" }
                val hasActiveFilters = query.isNotBlank() || category != "Todas" || favoritesOnly || sort != StoreSort.HOME
                val actionText = if (hasAndroidApps && hasActiveFilters) "Limpiar filtros" else "Actualizar catálogo"
                empty.addView(Button(this).apply {
                    text = actionText
                    isAllCaps = false
                    setOnClickListener { if (actionText == "Limpiar filtros") clearFilters() else loadCatalog() }
                })
            }
            appList.addView(empty, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
    }

    private fun clearFilters() {
        category = "Todas"
        collection = Collection.ALL
        favoritesOnly = false
        sort = StoreSort.HOME
        if (::search.isInitialized) search.setText("")
        renderControls()
        renderChips()
        render()
    }

    private fun android.widget.ImageView.loadStoreAppIcon(app: AppEntry) {
        val bundled = CURATED_TOOL_ICONS[app.id]
        if (bundled != null) {
            setImageResource(bundled)
            return
        }
        val shouldUseLocalLogo = app.platform == "Android" &&
            (app.imageUrl.isBlank() || app.imageUrl.contains("opengraph.githubassets.com", ignoreCase = true))
        val localLogo = if (shouldUseLocalLogo) OPEN_SOURCE_ICON_ASSETS[app.id] else null
        loadCodeHubImage(localLogo?.let { "/img/opensource/$it" } ?: app.imageUrl)
    }

    private fun featuredCard(app: AppEntry): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF21353A.toInt(), 0xFF121A20.toInt()),
            ).apply { cornerRadius = dp(22).toFloat(); setStroke(dp(1), 0xFF48636A.toInt()) }
            elevation = dp(4).toFloat()
            contentDescription = "Aplicación destacada: ${app.name}"
            setOnClickListener { showDetails(app) }
        }
        card.addView(label("Selección de CodeHub · código abierto", 10f, 0xFFA1E8DC.toInt(), true))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(10))
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundRect(0xFF17252B.toInt(), 0xFF40565A.toInt(), dp(16))
            clipToOutline = true
            loadStoreAppIcon(app)
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(64), dp(64)))
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        info.addView(label(app.name, 18f, 0xFFF2F5F1.toInt(), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        info.addView(label(app.category + if (app.ratingCount > 0) "  ·  ★ ${"%.1f".format(Locale.ROOT, app.ratingAverage)}" else "", 12f, 0xFFA1E8DC.toInt()))
        info.addView(label(cleanReleaseNotes(app.description).ifBlank { "Descubre esta aplicación de código abierto." }, 12f, 0xFFD1DBD8.toInt()).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row)
        card.addView(label("Ver aplicación  ›", 12f, 0xFFA1E8DC.toInt(), true).apply { gravity = Gravity.END })
        if (heroApps.size > 1) {
            val dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
            heroApps.indices.forEach { index ->
                val dot = View(this).apply {
                    background = roundRect(if (index == heroIndex) 0xFF80DBCB.toInt() else 0xFF55666A.toInt(), 0, dp(8))
                    setOnClickListener {
                        heroIndex = index
                        heroHandler.removeCallbacks(heroRotator)
                        val frame = heroFrame ?: return@setOnClickListener
                        val next = featuredCard(heroApps[index]).apply { alpha = 0f; translationY = dp(6).toFloat() }
                        frame.removeAllViews()
                        frame.addView(next, FrameLayout.LayoutParams(-1, -2))
                        NativeMotion.enter(next)
                        if (storeVisible) heroHandler.postDelayed(heroRotator, 6_000)
                    }
                }
                dots.addView(dot, LinearLayout.LayoutParams(if (index == heroIndex) dp(18) else dp(6), dp(6)).apply { marginEnd = dp(5) })
            }
            card.addView(dots)
        }
        return card
    }

    private fun updateCard(app: AppEntry, showRating: Boolean = false): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(18)))
            setOnClickListener { showDetails(app) }
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundRect(0xFF121A20.toInt(), 0, dp(13))
            clipToOutline = true
            loadStoreAppIcon(app)
        }
        card.addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        info.addView(label(app.name, 14f, 0xFFF2F5F1.toInt(), true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val supporting = if (showRating) "★ ${"%.1f".format(Locale.ROOT, app.ratingAverage)} · ${app.ratingCount} reseñas" else "Versión ${app.version} · catálogo"
        info.addView(label(supporting, 11f, 0xFFA1E8DC.toInt()).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(favoriteControl(app))
        return card
    }

    private fun appBadge(app: AppEntry): TextView {
        val text = app.tag.ifBlank { "OPEN SOURCE" }.let { if (app.verified) "✓ $it" else it }
        val isRoot = app.tag.contains("ROOT", true) || app.tag.contains("SU", true)
        val fg = if (isRoot) 0xFFF4C783.toInt() else 0xFF80DBCB.toInt()
        val bg = if (isRoot) 0xFF332716.toInt() else 0xFF152C30.toInt()
        return label(text, 10f, fg, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = roundRect(bg, 0, dp(10))
        }
    }

    private fun appCard(app: AppEntry): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            setBackground(roundRect(0xFF121A20.toInt(), 0xFF29383C.toInt(), dp(20)))
            elevation = dp(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { showDetails(app) }
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = roundRect(0xFF17252B.toInt(), 0xFF40565A.toInt(), dp(14))
            clipToOutline = true
            loadStoreAppIcon(app)
        }
        top.addView(icon, LinearLayout.LayoutParams(dp(54), dp(54)))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(2), 0)
        }
        info.addView(label(app.name, 15f, 0xFFF2F5F1.toInt(), true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        info.addView(label(app.category + if (app.version.isEmpty()) "" else " · ${app.version}", 11f, 0xFF80DBCB.toInt()).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (app.ratingCount > 0) {
            info.addView(label("★ ${"%.1f".format(Locale.ROOT, app.ratingAverage)} · ${app.ratingCount} valoraciones", 11f, 0xFFFFD580.toInt(), true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        info.addView(label(if (app.verified) "Ficha revisada por CodeHub" else "CodeHub Store", 10f, 0xFFAAB8B8.toInt()).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        info.addView(label(cleanReleaseNotes(app.description).ifEmpty { "Aplicación de código abierto disponible en CodeHub Store." }, 11f, 0xFFAAB8B8.toInt()).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(favoriteControl(app))
        container.addView(top)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, 0)
        }
        actions.addView(appBadge(app), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val transfer = activeTransfers[app.id]
        val busy = transfer != null
        val dl = label(if (busy) "↓ Descargando" else "⬇ Descargar", 12f, 0xFFF2F5F1.toInt(), true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            contentDescription = if (busy) "Descargando" else "Descargar ${app.name}"
            setPadding(dp(11), dp(8), dp(11), dp(8))
            background = roundRect(if (busy) 0xFF17252B.toInt() else 0xFF52C8B6.toInt(), 0, dp(14))
            setTextColor(if (busy) 0xFF80DBCB.toInt() else 0xFF091412.toInt())
            setOnClickListener { if (!busy) startInstall(app) }
        }
        actions.addView(dl)
        container.addView(actions)
        if (transfer != null) {
            val percent = if (transfer.total > 0) (transfer.downloaded * 100 / transfer.total).toInt().coerceIn(0, 100) else 0
            val progressText = label(
                if (transfer.total > 0) "Descargando · $percent%" else "Descargando · ${android.text.format.Formatter.formatShortFileSize(this, transfer.downloaded)}",
                10f, 0xFF80DBCB.toInt(), true,
            )
            val progress = NativeProgressRail(this).apply {
                trackColor = 0xFF223A37.toInt()
                indicatorColor = 0xFF80DBCB.toInt()
                setProgress(if (transfer.total > 0) percent else -1)
            }
            container.addView(progressText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            container.addView(progress, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(5) })
            transferViews[app.id] = progress to progressText
        }
        return container
    }

    private fun favoriteControl(app: AppEntry): TextView = label(if (app.id in favoriteIds) "♥" else "♡", 23f, 0xFFF08783.toInt(), true).apply {
        contentDescription = if (app.id in favoriteIds) "Quitar de favoritos" else "Añadir a favoritos"
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setOnClickListener { toggleFavorite(app) }
    }

    private fun showDetails(app: AppEntry) {
        if (app.platform != "Android") {
            showDetailsWindows(app)
            return
        }
        detailAppId = app.id
        detailRing = null
        detailActionIcon = null
        detailCta = null
        detailButtonTitle = null

        val sheetContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(12))
        }

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundRect(0xFF121A20.toInt(), 0, dp(18))
            clipToOutline = true
            loadStoreAppIcon(app)
        }
        hero.addView(icon, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) })
        hero.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(app.category.uppercase(Locale.ROOT), 11f, 0xFF69D9C8.toInt(), true))
            addView(label(app.name, 21f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(4), 0, dp(3)) })
            addView(label(if (app.ratingCount > 0) "★ ${"%.1f".format(Locale.ROOT, app.ratingAverage)} · ${app.ratingCount} valoraciones" else "Aún sin valoraciones", 13f, 0xFFF4C783.toInt(), true))
            addView(label(if (app.verified) "Ficha revisada por CodeHub" else "Open Source", 11f, 0xFF80DBCB.toInt()).apply { setPadding(0, dp(3), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        sheetContent.addView(hero, LinearLayout.LayoutParams(-1, -2))

        // CTA principal: UNA botón visible con texto "Descargar" + icono.
        // El anillo sigue mostrando el progreso (detalle visual), pero el
        // botón entero es el que inicia la descarga.
        val ctaButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { if (app.id !in activeTransfers) startInstall(app) }
            setPadding(dp(16), dp(11), dp(10), dp(11))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF52C8B6.toInt(), 0xFF06B6D4.toInt()),
            ).apply { cornerRadius = dp(20).toFloat(); setStroke(dp(1), 0xFF8AE4D5.toInt()) }
            elevation = dp(3).toFloat()
        }
        val currentTransfer = activeTransfers[app.id]
        val transferActive = currentTransfer != null
        val ring = NativeRingButton(this).apply {
            ringColor = 0xFFF2F5F1.toInt()
            doneColor = 0xFFF2F5F1.toInt()
            idleColor = 0xFFF2F5F1.toInt()
            sizeDp { value -> dp(value) }
            setOnClickListener(null)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (currentTransfer != null) {
                setProgress(if (currentTransfer.total > 0) currentTransfer.downloaded.toFloat() / currentTransfer.total else -1f)
            } else setIdle()
        }
        detailRing = ring
        val actionIcon = ImageView(this).apply {
            setImageResource(if (transferActive) R.drawable.ic_store_refresh else R.drawable.ic_store_download)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(0xFFF2F5F1.toInt())
            contentDescription = if (transferActive) "Descargando" else "Descargar"
        }
        detailActionIcon = actionIcon
        ctaButton.addView(actionIcon, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(11) })
        val title = label(if (transferActive) "Descargando…" else "Descargar", 19f, 0xFFF2F5F1.toInt(), true)
        detailButtonTitle = title
        ctaButton.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        ctaButton.addView(ring, LinearLayout.LayoutParams(dp(52), dp(52)))
        sheetContent.addView(ctaButton, LinearLayout.LayoutParams(-1, dp(72)).apply { bottomMargin = dp(4) })
        val initialPhase = if (currentTransfer != null && currentTransfer.total > 0) {
            "Descargando · ${(currentTransfer.downloaded * 100 / currentTransfer.total).toInt().coerceIn(0, 100)}%"
        } else installPhaseText(app)
        val phaseText = label(initialPhase, 12f, 0xFFAAB8B8.toInt()).apply {
            setPadding(0, dp(4), 0, 0)
            gravity = Gravity.CENTER
        }
        detailCta = phaseText
        sheetContent.addView(phaseText, LinearLayout.LayoutParams(-1, -2))
        val directBtn = Button(this).apply {
            text = "⬇  Descargar directo · sin anuncio"
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFF2F5F1.toInt())
            background = roundRect(0xFF21353A.toInt(), 0xFF52C8B6.toInt(), dp(16))
            setOnClickListener { proceedInstall(app, null) }
        }
        sheetContent.addView(directBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        sheetContent.addView(label(
            "Antes de instalar, CodeHub valida el paquete, la firma y el SHA-256 publicado. Google Play Protect permanece activo y Android puede analizar la app.",
            12f, 0xFFD6DEDA.toInt(),
        ).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundRect(0xFF121A20.toInt(), 0xFF2A3C42.toInt(), dp(14))
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Tab strip.
        val panels = LinkedHashMap<String, LinearLayout>()
        val tabButtons = LinkedHashMap<String, TextView>()
        val deferredTabs = mutableMapOf<String, () -> Unit>()
        val tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabLabels = listOf("Descripción", "Versiones", "Seguridad", "Reseñas")
        fun selectTab(key: String) {
            panels.forEach { (k, p) -> p.visibility = if (k == key) android.view.View.VISIBLE else android.view.View.GONE }
            tabButtons.forEach { (k, b) ->
                b.setTextColor(if (k == key) 0xFF0A1015.toInt() else 0xFFDCE3DF.toInt())
                b.background = roundRect(if (k == key) 0xFF69D9C8.toInt() else 0xFF0A1015.toInt(), 0, dp(16))
            }
            deferredTabs.remove(key)?.invoke()
        }
        tabLabels.forEach { key ->
            val btn = label(key, 12f, 0xFFDCE3DF.toInt(), true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                setOnClickListener { selectTab(key) }
            }
            tabButtons[key] = btn
            tabStrip.addView(btn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(4) })
        }
        sheetContent.addView(tabStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // --- Panel: Descripción ---
        val descPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        descPanel.addView(label(cleanReleaseNotes(app.description).ifEmpty { "Aplicación de código abierto." }, 14f, 0xFFD6DEDA.toInt()).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(14), 0, dp(4))
        })
        descPanel.addView(label("Versión ${app.version.ifEmpty { "disponible" }}", 12f, 0xFFAAB8B8.toInt()).apply {
            setPadding(0, dp(2), 0, 0)
        })
        if (app.changelog.isNotBlank()) {
            descPanel.addView(label("Novedades", 14f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(14), 0, dp(5)) })
            descPanel.addView(label(cleanReleaseNotes(app.changelog), 13f, 0xFFB7C1BF.toInt()).apply {
                maxLines = 6
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        val chipsRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        chipsRow.addView(pill("★ Reseñas", 0xFF121A20.toInt(), 0xFFA1E8DC.toInt()) { showReviews(app) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        chipsRow.addView(pill(if (app.id in favoriteIds) "♥" else "♡", 0xFF121A20.toInt(), 0xFFF08783.toInt()) {
            toggleFavorite(app); detailDialog?.dismiss()
        }, LinearLayout.LayoutParams(-2, -2))
        descPanel.addView(chipsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        panels["Descripción"] = descPanel
        sheetContent.addView(descPanel, LinearLayout.LayoutParams(-1, -2))

        // --- Panel: Versiones ---
        val versionsPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val releaseStatus = label("Consultando versiones y variantes…", 13f, 0xFFAAB8B8.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        }
        versionsPanel.addView(releaseStatus)
        val releaseImages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val imageScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(releaseImages) }
        versionsPanel.addView(imageScroll, LinearLayout.LayoutParams(-1, dp(132)).apply { topMargin = dp(10) })
        val releaseActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        versionsPanel.addView(releaseActions)
        panels["Versiones"] = versionsPanel
        versionsPanel.visibility = android.view.View.GONE
        sheetContent.addView(versionsPanel, LinearLayout.LayoutParams(-1, -2))

        // --- Panel: Seguridad ---
        val securityPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val securityStatus = label("Analizando la app descargada…", 13f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(12), 0, 0) }
        securityPanel.addView(securityStatus)
        val securityBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        securityPanel.addView(securityBody, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panels["Seguridad"] = securityPanel
        securityPanel.visibility = android.view.View.GONE
        sheetContent.addView(securityPanel, LinearLayout.LayoutParams(-1, -2))
        loadSecurityPanel(app, securityStatus, securityBody)

        // --- Panel: Reseñas ---
        val reviewsPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panels["Reseñas"] = reviewsPanel
        reviewsPanel.visibility = android.view.View.GONE
        sheetContent.addView(reviewsPanel, LinearLayout.LayoutParams(-1, -2))
        deferredTabs["Reseñas"] = { loadReviewsInto(app, reviewsPanel) }
        deferredTabs["Versiones"] = { loadReleaseSection(app, releaseStatus, releaseImages, releaseActions) }

        selectTab("Descripción")

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF0A1015.toInt())
                setCornerRadii(floatArrayOf(dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), 0f, 0f, 0f, 0f))
            }
            setPadding(dp(16), dp(18), dp(16), dp(22))
        }
        sheet.addView(sheetContent)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToOutline = true
            addView(sheet)
        }
        val dialog = android.app.Dialog(this)
        detailDialog = dialog
        dialog.setContentView(scroll)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener {
            if (detailDialog === dialog) {
                detailDialog = null; detailAppId = null; detailRing = null
                detailActionIcon = null; detailCta = null; detailButtonTitle = null
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.86f).toInt())
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.55f)
        }
        scroll.translationY = dp(48).toFloat()
        scroll.alpha = 0.35f
        scroll.postDelayed({
            scroll.animate().translationY(0f).alpha(1f).setDuration(280).start()
        }, 40)
    }

    private fun loadSecurityPanel(app: AppEntry, status: TextView, body: LinearLayout) {
        body.removeAllViews()
        val insight = NativeApkInsights.cache(this, app.id)
            ?: NativeStoreApkInstaller.pendingApkFile(app.id)?.let { file ->
                NativeApkInsights.analyze(this, app.id, file)?.also { NativeApkInsights.cacheInsight(this, it) }
            }
        if (insight != null) {
            status.text = "Seguridad · análisis local (sin claves externas)"
            body.addView(label("Google Play Protect sigue activo y puede revisar la app durante la instalación.", 12f, 0xFF80DBCB.toInt()).apply { setPadding(0, 0, 0, dp(8)) })
            body.addView(label("Paquete: ${insight.packageName}", 13f, 0xFFF2F5F1.toInt()))
            body.addView(label("Versión: ${insight.versionName} (${insight.versionCode})", 13f, 0xFFD6DEDA.toInt()).apply { setPadding(0, dp(3), 0, 0) })
            body.addView(label("minSdk ${insight.minSdk} · targetSdk ${insight.targetSdk}", 12f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(3), 0, 0) })
            body.addView(label("SHA-256: ${insight.sha256.take(16)}…", 11f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(3), 0, 0) })
            body.addView(label("Firma: ${insight.signerDigest.take(16)}…", 11f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(3), 0, 0) })
            if (insight.dangerousPermissions.isNotEmpty()) {
                body.addView(label("Permisos sensibles:", 13f, 0xFFF4C783.toInt(), true).apply { setPadding(0, dp(10), 0, dp(4)) })
                insight.dangerousPermissions.forEach { body.addView(label("• $it", 12f, 0xFFD6DEDA.toInt()).apply { setPadding(dp(6), dp(2), 0, dp(2)) }) }
            } else {
                body.addView(label("Sin permisos sensibles declarados.", 12f, 0xFF80DBCB.toInt()).apply { setPadding(0, dp(8), 0, 0) })
            }
            body.addView(label("Permisos totales: ${insight.permissions.size}", 11f, 0xFFAAB8B8.toInt()).apply { setPadding(0, dp(6), 0, 0) })
        } else {
            status.text = "Seguridad · descarga primero la app"
            body.addView(label("Descarga la app para analizar su firma, permisos y hash SHA-256 aquí.", 13f, 0xFFD6DEDA.toInt()))
            body.addView(label("CodeHub no desactiva ni sustituye Google Play Protect.", 12f, 0xFF80DBCB.toInt()).apply { setPadding(0, dp(8), 0, 0) })
        }
        // Download history.
        val history = NativeApkInsights.downloads(this, app.id)
        if (history.isNotEmpty()) {
            body.addView(label("Historial de descargas", 13f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(12), 0, dp(4)) })
            history.take(5).forEach { record ->
                val whenText = android.text.format.DateUtils.getRelativeTimeSpanString(record.at).toString()
                body.addView(label("v${record.version} · ${android.text.format.Formatter.formatShortFileSize(this, record.sizeBytes)} · $whenText", 12f, 0xFFAAB8B8.toInt()).apply { setPadding(dp(6), dp(2), 0, dp(2)) })
            }
        }
        // Mis apps shortcut.
        body.addView(pill("Ir a Mis apps →", 0xFF121A20.toInt(), 0xFF80DBCB.toInt()) {
            try { startActivity(Intent(this, NativeMyAppsActivity::class.java)) } catch (_: Exception) { }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
    }

    private fun loadReviewsInto(app: AppEntry, container: LinearLayout) {
        container.removeAllViews()
        container.addView(label("Cargando reseñas…", 13f, 0xFFAAB8B8.toInt()))
        executor.execute {
            val reviews = fetchReviews(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                container.removeAllViews()
                if (reviews.length() == 0) container.addView(label("Todavía no hay reseñas. Puedes ser la primera persona en valorar esta app.", 14f, 0xFFB7C1BF.toInt()))
                for (i in 0 until reviews.length()) {
                    val review = reviews.optJSONObject(i) ?: continue
                    container.addView(label("${"★".repeat(review.optInt("stars").coerceIn(1, 5))}  ${review.optString("autor", "Anónimo")}", 13f, 0xFFF4C783.toInt(), true).apply { setPadding(0, dp(12), 0, dp(4)) })
                    container.addView(label(review.optString("texto"), 13f, 0xFFD6DEDA.toInt()))
                }
                container.addView(pill("Valorar", 0xFF121A20.toInt(), 0xFFA1E8DC.toInt()) { showRatingDialog(app) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            }
        }
    }

    private fun fetchReviews(app: AppEntry): JSONArray = runCatching {
        val url = "https://codehub-backend.tail3316ae.ts.net/api/apps/${URLEncoder.encode(app.id, "UTF-8")}/reviews"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
            JSONObject(body).optJSONArray("reviews") ?: JSONArray()
        } finally { connection.disconnect() }
    }.getOrDefault(JSONArray())


    private fun installPhaseText(app: AppEntry): String = when {
        app.id in activeTransfers -> "Descargando… deja la ficha abierta para ver el progreso."
        else -> "Instalación full-offline · descarga + instalador de Android."
    }

    private fun pill(text: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            setText(text)
            textSize = 12f
            setTextColor(fg)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(11), dp(10), dp(11))
            background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(16).toFloat() }
            setOnClickListener { onClick() }
        }
    }

    /** Página de ficha para apps Windows (flujo previo, sin cambios de contrato). */
    private fun showDetailsWindows(app: AppEntry) {
        detailAppId = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val icon = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundRect(0xFF121A20.toInt(), 0, dp(18))
            clipToOutline = true
            loadStoreAppIcon(app)
        }
        content.addView(icon, LinearLayout.LayoutParams(dp(72), dp(72)).apply { bottomMargin = dp(12) })
        content.addView(label(app.category.uppercase(Locale.ROOT), 12f, 0xFF69D9C8.toInt(), true))
        content.addView(label(app.name, 23f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(7), 0, dp(8)) })
        content.addView(label(if (app.ratingCount > 0) "★ ${"%.1f".format(Locale.ROOT, app.ratingAverage)} · ${app.ratingCount} valoraciones" else "Aún sin valoraciones", 13f, 0xFFF4C783.toInt(), true))
        content.addView(Button(this).apply {
            text = "Ver reseñas y valorar"
            isAllCaps = false
            setOnClickListener { showReviews(app) }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) })
        content.addView(label(cleanReleaseNotes(app.description).ifEmpty { "Aplicación de código abierto." }, 14f, 0xFFD6DEDA.toInt()).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        content.addView(label("Versión ${app.version.ifEmpty { "disponible" }}", 12f, 0xFFAAB8B8.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        })
        val releaseStatus = label("Consultando versiones y variantes…", 13f, 0xFFAAB8B8.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        }
        content.addView(releaseStatus)
        val releaseImages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val imageScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(releaseImages) }
        content.addView(imageScroll, LinearLayout.LayoutParams(-1, dp(150)).apply { topMargin = dp(10) })
        val releaseActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(releaseActions)
        if (app.changelog.isNotBlank()) {
            content.addView(label("Novedades", 14f, 0xFFF2F5F1.toInt(), true).apply { setPadding(0, dp(14), 0, dp(5)) })
            content.addView(label(cleanReleaseNotes(app.changelog), 13f, 0xFFB7C1BF.toInt()).apply {
                maxLines = 6
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        content.addView(label("Catálogo Windows", 12f, 0xFF69D9C8.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        })
        content.addView(label("Ficha informativa: abre el enlace desde una PC con Windows para instalar la aplicación.", 12f, 0xFFF4C783.toInt()).apply {
            setPadding(0, dp(10), 0, 0)
        })
        val directApk = app.downloadUrl.takeIf { it.startsWith("https://", true) && it.substringBefore('?').endsWith(".apk", true) }
        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { isFillViewport = true; addView(content) })
            .setNegativeButton("Cerrar", null)
            .setPositiveButton(if (directApk != null) "Descargar APK" else "Sin APK directo", null)
            .create()
        detailDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = directApk != null
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                directApk?.let { url ->
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this, "No hay una aplicación para abrir la descarga.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        loadReleaseSection(app, releaseStatus, releaseImages, releaseActions)
    }

    /** Carga async de releases de GitHub (compartida por las dos fichas). */
    private fun loadReleaseSection(app: AppEntry, releaseStatus: TextView, releaseImages: LinearLayout, releaseActions: LinearLayout) {
        if (app.platform != "Android" || !app.repo.matches(Regex("^[\\w.-]+/[\\w.-]+$"))) {
            releaseStatus.text = "Versión del catálogo · ${app.version.ifBlank { "sin versión indicada" }}"
            return
        }
        executor.execute {
            val releases = fetchReleases(app.repo)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                releaseActions.removeAllViews()
                releaseImages.removeAllViews()
                if (releases.isEmpty()) {
                    releaseStatus.text = "No hay releases públicos con APKs disponibles."
                } else {
                    releaseStatus.text = "Versiones y variantes APK · elige una versión para instalar"
                    releases.forEach { release ->
                        val apkAssets = release.assets.filter { it.name.endsWith(".apk", true) }
                        val imageAssets = release.assets.filter { it.name.matches(Regex(".*\\.(png|jpe?g|webp)$", RegexOption.IGNORE_CASE)) }.take(5)
                        imageAssets.forEach { asset ->
                            val image = android.widget.ImageView(this).apply {
                                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                                background = roundRect(0xFF121A20.toInt(), 0, dp(12))
                                clipToOutline = true
                                loadCodeHubImage(asset.url)
                                contentDescription = "Captura de ${app.name} · ${release.name}"
                            }
                            releaseImages.addView(image, LinearLayout.LayoutParams(dp(220), dp(132)).apply { marginEnd = dp(10) })
                        }
                        val button = Button(this).apply {
                            text = "${release.name}${if (release.prerelease) " · Beta" else " · Estable"}  (${apkAssets.size} variantes APK)"
                            isAllCaps = false
                            setOnClickListener {
                                if (apkAssets.isEmpty()) Toast.makeText(this@NativeStoreActivity, "Esta versión no incluye un APK descargable.", Toast.LENGTH_SHORT).show()
                                else showReleaseAssets(app, release, apkAssets)
                            }
                        }
                        releaseActions.addView(button, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
                        if (release.notes.isNotBlank()) {
                            releaseActions.addView(label(cleanReleaseNotes(release.notes), 12f, 0xFFB7C1BF.toInt()).apply {
                                maxLines = 4
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setPadding(dp(8), dp(3), dp(8), dp(5))
                            })
                        }
                    }
                }
            }
        }
    }

    private data class ReleaseAsset(val name: String, val url: String)
    private data class AppRelease(val name: String, val url: String, val prerelease: Boolean, val notes: String, val assets: List<ReleaseAsset>)

    private fun cleanReleaseNotes(raw: String): String = raw
        .replace(Regex("(?is)\\[([^]]+)]\\(https?://[^)]+\\)"), "$1")
        .replace(Regex("(?i)https?://\\S+"), "")
        .replace(Regex("(?im)^\\s*(?:full changelog|changelog|source code|repository|repo)\\s*:?\\s*.*$"), "")
        .replace(Regex("(?m)^\\s*[-*]\\s*$"), "")
        .replace(Regex("\\n{3,}"), "\\n\\n")
        .trim()
        .take(1_800)

    private fun fetchReleases(repo: String): List<AppRelease> = runCatching {
        val connection = URL("https://api.github.com/repos/$repo/releases?per_page=10").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (connection.responseCode !in 200..299) return@runCatching emptyList()
            val rows = JSONArray(BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() })
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val assetsJson = row.optJSONArray("assets") ?: JSONArray()
                val assets = (0 until assetsJson.length()).mapNotNull { assetIndex ->
                    val item = assetsJson.optJSONObject(assetIndex) ?: return@mapNotNull null
                    val url = item.optString("browser_download_url")
                    if (url.startsWith("https://")) ReleaseAsset(item.optString("name"), url) else null
                }
                AppRelease(row.optString("name").ifBlank { row.optString("tag_name") }, row.optString("html_url"), row.optBoolean("prerelease"), row.optString("body").trim(), assets)
            }
        } finally { connection.disconnect() }
    }.getOrDefault(emptyList())

    private fun showReleaseAssets(app: AppEntry, release: AppRelease, assets: List<ReleaseAsset>) {
        AlertDialog.Builder(this)
            .setTitle("${app.name} · ${release.name}")
            .setItems(assets.map { it.name }.toTypedArray()) { _, which -> startInstall(app, assets[which].url) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun startInstall(app: AppEntry, assetUrl: String? = null) {
        if (app.platform != "Android") return
        NativeStoreAdGateway.requestDownloadReward(this, app.name) {
            runOnUiThread { proceedInstall(app, assetUrl) }
        }
    }

    private fun proceedInstall(app: AppEntry, assetUrl: String?) {
        NativeStoreInstallFlow.request(this) { preferSilent ->
            try {
                if (app.id in activeTransfers) {
                    Toast.makeText(this, "La descarga de ${app.name} ya está en curso.", Toast.LENGTH_SHORT).show()
                    return@request
                }
                activeTransfers[app.id] = TransferProgress(0, -1)
                if (detailAppId == app.id) {
                    detailRing?.setProgress(-1f)
                    detailButtonTitle?.text = "Descargando…"
                    NativeMotion.morphText(detailCta, "La descarga puede continuar en segundo plano.")
                    NativeMotion.morphIcon(detailActionIcon, R.drawable.ic_store_refresh)
                }
                render()
                val listener = object : NativeStoreApkInstaller.Listener {
                    override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                        if (isFinishing || isDestroyed) return
                        activeTransfers[app.id] = TransferProgress(downloadedBytes, totalBytes)
                        transferViews[app.id]?.let { (bar, text) ->
                            val percent = if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else 0
                            bar.setProgress(if (totalBytes > 0) percent else -1)
                            text.text = if (totalBytes > 0) "DESCARGANDO  ·  $percent%" else "DESCARGANDO  ·  ${android.text.format.Formatter.formatShortFileSize(this@NativeStoreActivity, downloadedBytes)}"
                        }
                        if (detailAppId == app.id) {
                            val ratio = if (totalBytes > 0) downloadedBytes.toFloat() / totalBytes else -1f
                            detailRing?.setProgress(ratio)
                            val phase = if (totalBytes > 0) "Descargando · ${(ratio * 100).toInt().coerceIn(0, 100)}%" else "Descargando · tamaño pendiente"
                            if (detailCta?.text != phase) detailCta?.text = phase
                        }
                    }

                    override fun onInstalling(detail: String) {
                        if (isFinishing || isDestroyed) return
                        val msg = detail.ifBlank { "Instalando con el motor autorizado…" }
                        transferViews[app.id]?.let { (bar, text) ->
                            bar.setProgress(-1)
                            NativeMotion.morphText(text, msg.uppercase(Locale.getDefault()))
                        }
                        if (detailAppId == app.id) {
                            detailRing?.setProgress(-1f)
                            detailRing?.setPhaseLabel("Instalando aplicación")
                            detailButtonTitle?.text = "Instalando…"
                            NativeMotion.morphText(detailCta, msg)
                        }
                    }

                    override fun onFinished(status: NativeStoreApkInstaller.Status, message: String) {
                        activeTransfers.remove(app.id)
                        if (isFinishing || isDestroyed) return
                        render()
                        if (detailAppId == app.id) {
                            detailButtonTitle?.text = when (status) {
                                NativeStoreApkInstaller.Status.INSTALLED -> "Instalada"
                                NativeStoreApkInstaller.Status.INSTALLER_OPENED,
                                NativeStoreApkInstaller.Status.READY_BACKGROUND -> "Lista para instalar"
                                else -> "Descargar"
                            }
                        }
                        val visibleRing = detailRing.takeIf { detailAppId == app.id }
                        val visibleCta = detailCta.takeIf { detailAppId == app.id }
                        val visibleIcon = detailActionIcon.takeIf { detailAppId == app.id }
                        when (status) {
                            NativeStoreApkInstaller.Status.INSTALLED -> {
                                visibleRing?.setDone()
                                NativeMotion.morphText(visibleCta, "${app.name} instalada.")
                                NativeMotion.morphIcon(visibleIcon, R.drawable.ic_music_download_done)
                                // ADS-COMPLIANCE: interstitial solo en pausa natural con
                                // el usuario dentro de la app (no tras salir de ella).
                                if (NativeStorePresence.visible) {
                                    NativeStoreAdGateway.showCompletionInterstitial(this@NativeStoreActivity)
                                }
                                Toast.makeText(this@NativeStoreActivity, "${app.name} se instaló correctamente.", Toast.LENGTH_LONG).show()
                            }
                            NativeStoreApkInstaller.Status.INSTALLER_OPENED -> {
                                visibleRing?.setDone()
                                NativeMotion.morphText(visibleCta, if (message.isBlank()) "Descarga lista · confirma la instalación de ${app.name}."
                                    else "Instalador Android abierto · revisa el motivo de fallback."
                                )
                                NativeMotion.morphIcon(visibleIcon, R.drawable.ic_music_download_done)
                                val text = if (message.isBlank()) "Descarga lista · confirma la instalación de ${app.name}."
                                    else "$message. Confirma la instalación de ${app.name} en Android."
                                Toast.makeText(this@NativeStoreActivity, text, Toast.LENGTH_LONG).show()
                            }
                            NativeStoreApkInstaller.Status.SIGNATURE_MISMATCH -> {
                                AlertDialog.Builder(this@NativeStoreActivity)
                                    .setTitle("La firma de ${app.name} cambió")
                                    .setMessage(message)
                                    .setNegativeButton("Cancelar", null)
                                    .setPositiveButton("Desinstalar y reinstalar") { _, _ ->
                                        val packageName = app.packageName?.takeIf { it.isNotBlank() }
                                        if (packageName == null) {
                                            Toast.makeText(
                                                this@NativeStoreActivity,
                                                "No se pudo identificar el paquete de ${app.name}; no se desinstaló nada.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            NativeStoreApkInstaller.reinstallAfterSignatureChange(
                                                applicationContext, app.id, packageName, this@NativeStoreActivity, this)
                                        }
                                    }
                                    .show()
                            }
                            NativeStoreApkInstaller.Status.READY_BACKGROUND -> {
                                visibleRing?.setDone()
                                NativeMotion.morphText(visibleCta, "Descarga lista en segundo plano · toca la notificación para instalar.")
                                NativeMotion.morphIcon(visibleIcon, R.drawable.ic_music_download_done)
                            }
                            NativeStoreApkInstaller.Status.CANCELLED -> {
                                visibleRing?.setIdle()
                                NativeMotion.morphText(visibleCta, "Descarga cancelada · toca para reintentar.")
                                NativeMotion.morphIcon(visibleIcon, R.drawable.ic_store_download)
                            }
                            NativeStoreApkInstaller.Status.FAILED -> {
                                visibleRing?.setIdle()
                                NativeMotion.morphText(visibleCta, "No se pudo completar · cierra este aviso y reintentar.")
                                NativeMotion.morphIcon(visibleIcon, R.drawable.ic_store_download)
                                AlertDialog.Builder(this@NativeStoreActivity)
                                    .setTitle("No se pudo instalar ${app.name}")
                                    .setMessage(message)
                                    .setPositiveButton("Entendido", null)
                                    .show()
                            }
                        }
                    }
                }
                // El host principal de la tienda puede devolver HTTP 502/503
                // (se duerme): se resuelven alternativas (release de GitHub)
                // antes de empezar, y el motor reintenta solo si falla.
                executor.execute {
                    val candidates = downloadCandidates(app, assetUrl)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        NativeStoreApkInstaller.start(
                            applicationContext,
                            candidates.first(),
                            app.id,
                            app.packageName,
                            preferSilent,
                            app.name,
                            this,
                            listener,
                            candidates.drop(1),
                            app.repo.takeIf { it.isNotBlank() },
                        )
                    }
                }
            } catch (_: Exception) {
                Toast.makeText(this, "No se pudo preparar la instalación", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * URLs de descarga en orden de preferencia: la variante que eligió el
     * usuario, el APK del release de GitHub que coincide con la versión del
     * catálogo (CDN estable) y la API de la tienda (puede devolver HTTP 502
     * si el host está dormido).
     */
    private fun downloadCandidates(app: AppEntry, assetUrl: String?): List<String> {
        val urls = mutableListOf<String>()
        assetUrl?.takeIf { it.startsWith("https://") }?.let { urls += it }
        app.downloadUrl.takeIf { it.startsWith("https://", true) && it.substringBefore('?').endsWith(".apk", true) }?.let { urls += it }
        releaseApkUrl(app.repo, app.version)?.let { urls += it }
        urls += "https://codehub-backend.tail3316ae.ts.net/api/apps/${URLEncoder.encode(app.id, "UTF-8")}/download"
        return urls.distinct()
    }

    /**
     * APK del release de GitHub para ese repo. Prioriza el release que
     * coincide con la versión del catálogo y, si no hay, el más reciente con
     * APK (respaldo cuando el host de la tienda devuelve HTTP 502).
     */
    private fun releaseApkUrl(repo: String, version: String): String? {
        if (!repo.matches(Regex("^[\\w.-]+/[\\w.-]+$"))) return null
        val releases = fetchReleases(repo)
        val wanted = version.trim().removePrefix("v").removePrefix("V")
        if (wanted.isNotBlank()) {
            releases.firstOrNull { release ->
                release.name.trim().removePrefix("v").removePrefix("V").equals(wanted, ignoreCase = true)
            }?.assets?.firstOrNull { it.name.endsWith(".apk", true) }?.let { return it.url }
        }
        val apks = releases.flatMap { release -> release.assets }.filter { it.name.endsWith(".apk", true) }
        val preferred = apks.firstOrNull { it.name.contains("release", true) } ?: apks.firstOrNull()
        return preferred?.url
    }

    private fun showReviews(app: AppEntry) {
        val loading = AlertDialog.Builder(this).setMessage("Cargando reseñas…").setNegativeButton("Cerrar", null).create()
        loading.show()
        executor.execute {
            val reviews = fetchReviews(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading.dismiss()
                val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10)) }
                if (reviews.length() == 0) content.addView(label("Todavía no hay reseñas. Puedes ser la primera persona en valorar esta app.", 14f, 0xFFB7C1BF.toInt()))
                for (i in 0 until reviews.length()) {
                    val review = reviews.optJSONObject(i) ?: continue
                    content.addView(label("${"★".repeat(review.optInt("stars").coerceIn(1, 5))}  ${review.optString("autor", "Anónimo")}", 13f, 0xFFF4C783.toInt(), true).apply { setPadding(0, dp(12), 0, dp(4)) })
                    content.addView(label(review.optString("texto"), 13f, 0xFFD6DEDA.toInt()))
                }
                val scroll = ScrollView(this).apply { addView(content) }
                AlertDialog.Builder(this)
                    .setTitle("Reseñas · ${app.name}")
                    .setView(scroll)
                    .setNeutralButton("Valorar") { _, _ -> showRatingDialog(app) }
                    .setPositiveButton("Listo", null)
                    .show()
            }
        }
    }

    private fun showRatingDialog(app: AppEntry) {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        val stars = android.widget.NumberPicker(this).apply { minValue = 1; maxValue = 5; value = 5; wrapSelectorWheel = false }
        content.addView(label("Puntuación (1–5 estrellas)", 13f, 0xFFB7C1BF.toInt()))
        content.addView(stars, LinearLayout.LayoutParams(-1, dp(76)))
        val author = EditText(this).apply { hint = "Nombre (opcional)"; setSingleLine(true) }
        content.addView(author, LinearLayout.LayoutParams(-1, dp(48)))
        val text = EditText(this).apply { hint = "Cuéntale a la comunidad (opcional)"; minLines = 3; maxLines = 5; gravity = Gravity.TOP; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE; filters = arrayOf(android.text.InputFilter.LengthFilter(600)) }
        content.addView(text, LinearLayout.LayoutParams(-1, dp(112)))
        AlertDialog.Builder(this)
            .setTitle("Valorar ${app.name}")
            .setView(content)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Enviar", null)
            .create().also { dialog ->
                dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    submitRating(app, stars.value, author.text.toString().trim(), text.text.toString().trim(), dialog)
                } }
                dialog.show()
            }
    }

    private fun submitRating(app: AppEntry, stars: Int, author: String, text: String, dialog: AlertDialog) {
        executor.execute {
            val result = runCatching {
                val connection = URL(RATINGS_API).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 8_000
                    connection.readTimeout = 12_000
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val payload = JSONObject().put("appId", app.id).put("appName", app.name).put("stars", stars).put("autor", author).put("texto", text)
                    connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                    val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                    connection.responseCode to JSONObject(body)
                } finally { connection.disconnect() }
            }
            runOnUiThread {
                val (code, body) = result.getOrElse { 0 to JSONObject() }
                if (code in 200..299) {
                    val updated = app.copy(ratingAverage = body.optDouble("avg", app.ratingAverage), ratingCount = body.optInt("count", app.ratingCount))
                    val index = apps.indexOfFirst { it.id == app.id }
                    if (index >= 0) apps[index] = updated
                    render()
                    dialog.dismiss()
                    Toast.makeText(this, "Gracias por valorar ${app.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, body.optString("error", "No se pudo guardar la valoración"), Toast.LENGTH_LONG).show()
                }
            }
        }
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
        heroHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Activity result is relayed to MainActivity for the shared APK installer")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == MY_APPS_REQUEST && resultCode == RESULT_OK && data != null) {
            setResult(RESULT_OK, data)
            finish()
        }
    }

    private data class AppEntry(
        val id: String,
        val name: String,
        val description: String,
        val category: String,
        val version: String,
        val repo: String,
        val imageUrl: String,
        val changelog: String,
        val verified: Boolean,
        val tag: String,
        val platform: String,
        val downloadUrl: String,
        val packageName: String? = null,
        val updatedAt: String = "",
        val ratingAverage: Double = 0.0,
        val ratingCount: Int = 0,
    ) {
        fun toCacheJson() = JSONObject()
            .put("id", id).put("name", name).put("description", description)
            .put("category", category).put("version", version).put("repo", repo)
            .put("imageUrl", imageUrl).put("changelog", changelog).put("verified", verified)
            .put("tag", tag).put("platform", platform).put("downloadUrl", downloadUrl)
            .put("packageName", packageName ?: "").put("updatedAt", updatedAt)
            .put("ratingAverage", ratingAverage).put("ratingCount", ratingCount)

        companion object {
            fun fromCache(row: JSONObject): AppEntry? {
                val id = row.optString("id")
                val name = row.optString("name")
                if (id.isBlank() || name.isBlank()) return null
                return AppEntry(
                    id = id,
                    name = name,
                    description = row.optString("description"),
                    category = row.optString("category", "Utilidades"),
                    version = row.optString("version"),
                    repo = row.optString("repo"),
                    imageUrl = row.optString("imageUrl"),
                    changelog = row.optString("changelog"),
                    verified = row.optBoolean("verified"),
                    tag = row.optString("tag"),
                    platform = row.optString("platform", "Android"),
                    downloadUrl = row.optString("downloadUrl"),
                    packageName = row.optString("packageName").takeIf { it.isNotBlank() },
                    updatedAt = row.optString("updatedAt"),
                    ratingAverage = row.optDouble("ratingAverage"),
                    ratingCount = row.optInt("ratingCount"),
                )
            }

            fun from(row: JSONObject) = AppEntry(
                id = row.optString("appId"),
                name = row.optString("nombre", row.optString("appId")),
                description = row.optString("descripcion"),
                category = row.optString("categoria", "Utilidades"),
                version = row.optString("version"),
                repo = row.optString("source_repo"),
                imageUrl = row.optString("imagen"),
                changelog = row.optString("changelog"),
                verified = row.optBoolean("verified", true),
                tag = row.optString("tag"),
                platform = "Android",
                downloadUrl = row.optString("enlace"),
                packageName = row.optString("packageName").takeIf { it.isNotBlank() },
                updatedAt = row.optString("updatedAt"),
            )

            fun fromWindows(row: JSONObject): AppEntry? {
                val name = row.optString("name").trim()
                if (name.isBlank()) return null
                val repository = row.optString("repoUrl").ifBlank {
                    val repo = row.optString("githubRepo")
                    if (repo.contains("://")) repo else if (repo.isNotBlank()) "https://github.com/$repo" else row.optString("officialSite")
                }
                return AppEntry(
                    id = row.optString("id").ifBlank { name },
                    name = name,
                    description = row.optString("description"),
                    category = row.optString("category", "Utilidades"),
                    version = row.optString("latestVersion").ifBlank { row.optString("version", "Latest") },
                    repo = repository,
                    imageUrl = row.optString("icon"),
                    changelog = "",
                    verified = false,
                    tag = "",
                    platform = "Windows",
                    downloadUrl = row.optString("downloadUrl"),
                )
            }
        }
    }
}
