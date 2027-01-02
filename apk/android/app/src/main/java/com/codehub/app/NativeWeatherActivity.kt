package com.codehub.app

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.graphics.ColorUtils
import com.codehub.app.weather.*
import kotlin.math.max
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Native CodeHub weather screen. Its location is shared with widgets and background notifications. */
class NativeWeatherActivity : Activity() {
    companion object {
        private const val LOCATION_REQUEST = 4812
        private const val NOTIFICATION_REQUEST = 4813
    }

    private val prefs by lazy { getSharedPreferences("codehub", MODE_PRIVATE) }
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    }
    private val dark by lazy { (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES }
    private lateinit var content: LinearLayout
    private lateinit var bgView: WeatherBackgroundView
    private lateinit var scroll: ScrollView
    private lateinit var topBar: LinearLayout
    private lateinit var topTitle: TextView
    private var locationPill: TextView? = null
    private var settingsSection: View? = null
    private lateinit var searchDock: LinearLayout
    private var palette: WeatherDesign.Palette = WeatherDesign.palette(WeatherCondition.CLEAR_DAY)
    private var request: Call? = null
    private var temperatureAnimator: ValueAnimator? = null
    private var lat = 0.0
    private var lon = 0.0
    private var city = ""
    private var pendingNotificationSwitch: Switch? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var locationAttemptId = 0
    private var locationToken: CancellationTokenSource? = null
    private var returningFromLocationSettings = false
    private var weatherRequestId = 0
    private var geoSearchCall: Call? = null
    private var locationSearchInput: EditText? = null
    private var locationSearchResults: LinearLayout? = null
    private var locationSearchButton: Button? = null
    private var currentCondition: WeatherCondition = WeatherCondition.CLEAR_DAY
    private var currentIsDaytime: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBars.fit(this)
        palette = WeatherDesign.palette(currentCondition)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        paintWindow()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        lat = java.lang.Double.longBitsToDouble(prefs.getLong("lat_bits", 0))
        lon = java.lang.Double.longBitsToDouble(prefs.getLong("lon_bits", 0))
        city = prefs.getString("widget_city", "").orEmpty()
        buildScreen()
        SystemBars.applyInsets(this)
        if (validLocation()) loadWeather() else renderNoLocation()
    }

    override fun onDestroy() {
        request?.cancel()
        geoSearchCall?.cancel()
        locationAttemptId++
        locationToken?.cancel()
        locationToken = null
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onPause() {
        if (::bgView.isInitialized) bgView.stop()
        temperatureAnimator?.end()
        temperatureAnimator = null
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::bgView.isInitialized) {
            bgView.animationsEnabled = animationsEnabled()
            bgView.start()
        }
        if (returningFromLocationSettings) {
            returningFromLocationSettings = false
            if (locationServicesEnabled()) requestLocation() else renderNoLocation("La ubicación sigue desactivada. Actívala para detectar tu zona, o busca una ciudad manualmente.")
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun buildScreen() {
        val root = FrameLayout(this)
        bgView = WeatherBackgroundView(this).apply {
            setWeather(currentCondition, currentIsDaytime)
            animationsEnabled = animationsEnabled()
        }
        root.addView(bgView, FrameLayout.LayoutParams(-1, -1))

        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        topBar.addView(iconButton(R.drawable.ic_ai_back, "Volver") { finish() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topTitle = WeatherComponents.text(this, palette, "Clima", 20f, palette.text, true)
        titleCol.addView(topTitle)
        titleCol.addView(WeatherComponents.text(this, palette, "Pronóstico de CodeHub", 11f, palette.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
        topBar.addView(iconButton(R.drawable.ic_store_refresh, "Actualizar") { loadWeather() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
        topBar.addView(iconButton(R.drawable.ic_weather_search, "Buscar ubicación") { toggleBottomDock() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        topBar.addView(iconButton(R.drawable.ic_weather_settings, "Ajustes del clima") { scrollToSettings() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(8) })
        main.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        scroll = ScrollView(this).apply {
            clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(120)) }
        scroll.addView(content)
        scroll.viewTreeObserver.addOnScrollChangedListener { applyParallax() }
        main.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(main, FrameLayout.LayoutParams(-1, -1))

        // Bottom reachability dock: search + quick actions
        searchDock = buildBottomDock()
        root.addView(searchDock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
        useLightSystemIcons()
    }

    private fun iconButton(res: Int, desc: String, onClick: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        styleTopBarIcon(this)
        setPadding(dp(9), dp(9), dp(9), dp(9))
        contentDescription = desc
        setOnClickListener { onClick() }
    }

    private fun styleTopBarIcon(icon: ImageView) {
        val nightSurface = ColorUtils.calculateLuminance(palette.bgBottom) < .35
        WeatherDesign.applyGlass(icon, palette, 14, false)
        icon.imageTintList = null
        icon.setColorFilter(
            if (nightSurface) palette.text2 else palette.text,
            android.graphics.PorterDuff.Mode.SRC_IN
        )
        if (!nightSurface) {
            icon.background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), 0xFFB8C4BF.toInt())
            }
        }
    }

    private fun toggleBottomDock() {
        val show = searchDock.visibility != View.VISIBLE
        searchDock.visibility = if (show) View.VISIBLE else View.GONE
        if (show) searchDock.bringToFront()
        else (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(searchDock.windowToken, 0)
    }

    private fun scrollToSettings() {
        val section = settingsSection ?: return
        scroll.post { scroll.smoothScrollTo(0, section.top.coerceAtLeast(0)) }
    }

    private fun buildBottomDock(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(16), dp(8), dp(16), dp(12))
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(0xFF17212B.toInt())
                setStroke(dp(1), 0xFF34434F.toInt())
            }
            elevation = dp(12).toFloat()
        }
        panel.addView(WeatherComponents.text(context, palette, "Ubicación y widget", 14f, palette.text, true))
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(context).apply {
            hint = "Ciudad, municipio o lugar"; setSingleLine(true); textSize = 14f
            setTextColor(palette.text); setHintTextColor(palette.muted)
            background = null; setPadding(0, dp(8), dp(8), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setOnEditorActionListener { _, actionId, _ -> if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) { searchCity(text.toString().trim()); true } else false }
        }
        locationSearchInput = input
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        locationSearchButton = Button(context).apply {
            text = "Buscar"; isAllCaps = false; textSize = 12f
            setTextColor(0xFF10202E.toInt())
            background = GradientDrawable().apply { cornerRadius = WeatherDesign.dpF(context, 14); setColor(palette.accent) }
            setOnClickListener { searchCity(input.text.toString().trim()) }
        }
        row.addView(locationSearchButton, LinearLayout.LayoutParams(dp(88), dp(42)).apply { marginStart = dp(8) })
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        locationSearchResults = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        panel.addView(locationSearchResults, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(smallAction("Mi ubicación") { requestLocation() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        actions.addView(smallAction("Widget") { requestWeatherWidgetPin() }, LinearLayout.LayoutParams(0, dp(40), 1f))
        panel.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        addView(panel, LinearLayout.LayoutParams(-1, -2))
    }

    private fun smallAction(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 12f; setTextColor(palette.text)
        WeatherDesign.applyGlass(this, palette, 14, false)
        setOnClickListener { onClick() }
    }

    private fun applyParallax() {
        if (!::scroll.isInitialized || !::content.isInitialized || content.childCount == 0) return
        val y = scroll.scrollY.toFloat()
        bgView.scrollShift = y
        val hero = content.getChildAt(0)
        hero.translationY = y * 0.18f
        hero.alpha = (1f - (y / dp(220).toFloat()).coerceIn(0f, .35f))
    }

    private fun paintWindow() {
        // Mismo degradado detrás de las barras del sistema para que el cielo no se corte.
        window.decorView.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(palette.bgTop, palette.bgBottom))
    }

    private fun useLightSystemIcons() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(0, mask)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    private fun applyPalette(condition: WeatherCondition, isDaytime: Boolean? = null, windKmh: Float = 8f, cloudCover: Int = -1) {
        currentCondition = condition
        currentIsDaytime = isDaytime
        palette = WeatherDesign.palette(condition, isDaytime?.not())
        if (::bgView.isInitialized) bgView.setWeather(condition, isDaytime, windKmh, cloudCover)
        paintWindow()
        if (::topBar.isInitialized) {
            topBar.invalidate()
            topBar.childrenRecursively { v ->
                if (v is ImageView) {
                    styleTopBarIcon(v)
                }
                if (v is TextView && (locationPill == null || v !== locationPill)) {
                    v.setTextColor(if (v.typeface?.isBold == true) palette.text else palette.muted)
                }
            }
        }
        if (::searchDock.isInitialized) {
            val nightSurface = ColorUtils.calculateLuminance(palette.bgBottom) < .35
            val panel = searchDock.getChildAt(0)
            panel?.background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(if (nightSurface) 0xFF17212B.toInt() else 0xFFFFFAF4.toInt())
                setStroke(dp(1), if (nightSurface) 0xFF34434F.toInt() else 0xFFE1D6C9.toInt())
            }
            searchDock.childrenRecursively { view ->
                if (view is TextView) view.setTextColor(palette.text)
                if (view is EditText) view.setHintTextColor(palette.muted)
            }
            locationSearchButton?.apply {
                setTextColor(if (ColorUtils.calculateLuminance(palette.accent) < .42) Color.WHITE else Color.BLACK)
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(palette.accent) }
            }
        }
    }

    private fun View.childrenRecursively(block: (View) -> Unit) {
        block(this)
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).childrenRecursively(block)
    }

    private fun renderNoLocation(message: String = "Elige una ciudad o comparte tu ubicación para ver el pronóstico.") {
        applyPalette(if (dark) WeatherCondition.CLEAR_NIGHT else WeatherCondition.CLEAR_DAY)
        content.removeAllViews()
        content.addView(WeatherComponents.glassCard(this, palette, 28, true) {
            setPadding(dp(18), dp(20), dp(18), dp(20))
            addView(WeatherComponents.text(context, palette, "Tu clima", 28f, palette.text, true))
            addView(WeatherComponents.text(context, palette, message, 13f, palette.text2), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(primaryButton("Usar mi ubicación") { requestLocation() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(18) })
            addView(ghostButton("Buscar ciudad o lugar") { toggleBottomDock(); locationSearchInput?.requestFocus() }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
        })
        addBackgroundControls()
    }

    private fun renderLoading() {
        content.removeAllViews()
        content.addView(WeatherComponents.glassCard(this, palette, 28, true) {
            setPadding(dp(18), dp(20), dp(18), dp(20))
            addView(WeatherComponents.text(context, palette, city.ifBlank { "Consultando ubicación" }, 20f, palette.text, true))
            addView(WeatherComponents.text(context, palette, "Cargando pronóstico…", 13f, palette.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(ProgressBar(context).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(16) })
        })
        addBackgroundControls()
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFF10202E.toInt())
        background = GradientDrawable().apply { cornerRadius = WeatherDesign.dpF(context, 16); setColor(palette.accent) }
        setOnClickListener { onClick() }
    }

    private fun ghostButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; setTextColor(palette.text)
        WeatherDesign.applyGlass(this, palette, 16, false)
        setOnClickListener { onClick() }
    }

    private fun loadWeather() {
        if (!validLocation()) { renderNoLocation(); return }
        val attempt = ++weatherRequestId
        val locationKey = "$lat,$lon"
        val cached = cachedForecast(locationKey)
        request?.cancel()
        if (cached == null) renderLoading() else {
            renderForecast(cached)
            showForecastNotice("Pronóstico guardado · actualizando…")
        }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,precipitation,pressure_msl,cloud_cover,visibility,is_day" +
            "&hourly=temperature_2m,precipitation,precipitation_probability,weather_code,uv_index,visibility,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max,precipitation_sum,wind_speed_10m_max,uv_index_max&forecast_days=7&timezone=auto"
        request = http.newCall(Request.Builder().url(url).header("User-Agent", "CodeHub-Android").build())
        request?.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: java.io.IOException) = runOnUiThread {
                if (attempt == weatherRequestId && !call.isCanceled() && !isFinishing && !isDestroyed) {
                    showForecastFailure(cached, "No se pudo conectar para actualizar el pronóstico. Comprueba internet e inténtalo de nuevo.")
                }
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val parsed = response.use { if (it.isSuccessful) runCatching { JSONObject(it.body?.string().orEmpty()) }.getOrNull() else null }
                runOnUiThread {
                    if (attempt != weatherRequestId || isFinishing || isDestroyed) return@runOnUiThread
                    if (parsed == null || parsed.optJSONObject("current") == null) {
                        showForecastFailure(cached, "El servicio de clima no devolvió datos. Inténtalo de nuevo más tarde.")
                    } else {
                        prefs.edit().putString("weather_cache_location", locationKey)
                            .putLong("weather_cache_time", System.currentTimeMillis())
                            .putString("weather_cache_json", parsed.toString()).apply()
                        renderForecast(parsed)
                    }
                }
            }
        })
    }

    private fun cachedForecast(locationKey: String): JSONObject? {
        if (prefs.getString("weather_cache_location", null) != locationKey) return null
        val age = System.currentTimeMillis() - prefs.getLong("weather_cache_time", 0L)
        if (age !in 0L..(6 * 60 * 60 * 1000L)) return null
        return runCatching { JSONObject(prefs.getString("weather_cache_json", null) ?: return null) }
            .getOrNull()?.takeIf { it.optJSONObject("current") != null }
    }

    private fun showForecastFailure(cached: JSONObject?, message: String) {
        if (cached == null) renderNoLocation(message) else {
            renderForecast(cached)
            showForecastNotice("No se pudo actualizar · mostrando datos guardados")
        }
    }

    private fun showForecastNotice(message: String) {
        content.addView(WeatherComponents.text(this, palette, message, 13f, palette.text2).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            WeatherDesign.applyChip(this, palette, 16)
        }, 0, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun renderForecast(data: JSONObject) {
        content.removeAllViews()
        val current = data.optJSONObject("current") ?: return
        val daily = data.optJSONObject("daily") ?: JSONObject()
        val hours = data.optJSONObject("hourly") ?: JSONObject()
        val forecastTimes = hours.optJSONArray("time")
        val currentHourIndex = forecastTimes?.let { arr -> (0 until arr.length()).firstOrNull { arr.optString(it) >= current.optString("time") } } ?: 0
        val code = current.optInt("weather_code")
        val minToday = daily.optJSONArray("temperature_2m_min")?.optDouble(0)?.toInt()
        val maxToday = daily.optJSONArray("temperature_2m_max")?.optDouble(0)?.toInt()
        val isDay = isDayAtLocationTime(current, daily)
        val condition = WeatherUiMapper.condition(code, isDay)
        applyPalette(condition, isDay, current.optDouble("wind_speed_10m", 8.0).toFloat(), current.optInt("cloud_cover", -1))

        // Cabecera: el texto va directo sobre el cielo animado.
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(28))
        }
        val locPill = WeatherComponents.text(this, palette, city.ifBlank { "Mi ubicación" }, 13f, palette.text, true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            WeatherDesign.applyChip(this, palette, 999)
            setOnClickListener { toggleBottomDock(); locationSearchInput?.requestFocus() }
        }
        locationPill = locPill
        hero.addView(locPill, LinearLayout.LayoutParams(-2, -2))
        val temperature = WeatherComponents.text(this, palette, "", 104f, palette.text).apply {
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            includeFontPadding = false
        }
        countUp(temperature, current.optInt("temperature_2m"))
        hero.addView(temperature, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(48) })
        hero.addView(WeatherComponents.text(this, palette, weatherName(code), 24f, palette.text, true))
        hero.addView(WeatherComponents.text(this, palette, "Sensación ${current.optInt("apparent_temperature")}°   Máx ${maxToday ?: "—"}°   Mín ${minToday ?: "—"}°", 14f, palette.text2), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(hero, LinearLayout.LayoutParams(-1, -2))

        // Alert banner
        val rainProb = hours.optJSONArray("precipitation_probability")?.optInt(currentHourIndex) ?: 0
        if (rainProb >= 35 || code >= 51) {
            val alert = WeatherAlert(
                title = if (rainProb >= 60) "Probabilidad alta de lluvia" else "Probabilidad de lluvia",
                body = "Cerca de ${current.optString("time").substringAfter('T', "--:--")}. Prob. $rainProb%.",
                tone = if (rainProb >= 60) WeatherMetric.Tone.WARN else WeatherMetric.Tone.ACCENT
            )
            content.addView(WeatherComponents.alertPill(this, palette, alert), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        // Hourly forecast card with chart
        val hourlyPoints = buildHourlyPoints(hours, currentHourIndex)
        content.addView(WeatherComponents.sectionTitle(this, palette, "Pronóstico por horas"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(10) })
        content.addView(WeatherComponents.glassCard(this, palette, 28, false) {
            setPadding(dp(4), dp(12), dp(4), dp(8))
            val cellWidth = dp(56)
            val stripWidth = cellWidth * max(1, hourlyPoints.size)
            val strip = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val chart = HourlyChartView(context, hourlyPoints, palette)
            strip.addView(chart, LinearLayout.LayoutParams(stripWidth, dp(170)))
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            hourlyPoints.forEach { p ->
                val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
                cell.addView(NativeWeatherGlyph(context, p.code, 34, animated = false, night = !p.isDay))
                cell.addView(WeatherComponents.text(context, palette, "${p.precip}%", 10f, if (p.precip >= 50) palette.accent else palette.muted))
                row.addView(cell, LinearLayout.LayoutParams(cellWidth, -2))
            }
            strip.addView(row, LinearLayout.LayoutParams(stripWidth, -2))
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }, LinearLayout.LayoutParams(-1, -2))
            if (animationsEnabled()) {
                chart.reveal = 0f
                ValueAnimator.ofFloat(0f, 1f).apply {
                    // Se revela el tramo visible; el resto queda listo al deslizar.
                    duration = 2200L; startDelay = 250L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { chart.reveal = it.animatedValue as Float }
                    start()
                }
            }
        })

        // Extended forecast
        content.addView(WeatherComponents.sectionTitle(this, palette, "Próximos días"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(10) })
        val days = buildDayForecasts(daily)
        val gMin = days.minOfOrNull { it.min } ?: 0
        val gMax = max(days.maxOfOrNull { it.max } ?: 1, gMin + 1)
        content.addView(WeatherComponents.glassCard(this, palette, 28, false) {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            days.forEachIndexed { i, d ->
                val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
                r.addView(WeatherComponents.text(context, palette, if (i == 0) "Hoy" else d.label, 12f, palette.text, true), LinearLayout.LayoutParams(dp(44), -2))
                r.addView(NativeWeatherGlyph(context, d.code, 30, animated = i == 0 && animationsEnabled(), night = false), LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })
                r.addView(WeatherComponents.text(context, palette, "${d.min}°", 11f, palette.muted), LinearLayout.LayoutParams(dp(30), -2))
                r.addView(DayRangeBarView(context, d.min, d.max, gMin, gMax, palette), LinearLayout.LayoutParams(0, dp(8), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
                r.addView(WeatherComponents.text(context, palette, "${d.max}°", 11f, palette.text, true), LinearLayout.LayoutParams(dp(30), -2))
                addView(r)
                if (i < days.lastIndex) addView(View(context).apply { setBackgroundColor(ColorUtils.setAlphaComponent(palette.glassBorder, 60)) }, LinearLayout.LayoutParams(-1, dp(1)))
            }
        })

        val sunrise = daily.optJSONArray("sunrise")?.optString(0).orEmpty().substringAfter('T', "").take(5)
        val sunset = daily.optJSONArray("sunset")?.optString(0).orEmpty().substringAfter('T', "").take(5)
        if (sunrise.length == 5 && sunset.length == 5) {
            content.addView(WeatherComponents.sectionTitle(this, palette, "Sol de hoy"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(10) })
            content.addView(WeatherComponents.glassCard(this, palette, 28, false) {
                setPadding(dp(16), dp(8), dp(16), dp(12))
                addView(SunArcView(context, sunrise, sunset, current.optString("time").substringAfter('T', "").take(5), palette, animationsEnabled()), LinearLayout.LayoutParams(-1, dp(140)))
            })
        }

        // Metrics grid, two cards per row.
        content.addView(WeatherComponents.sectionTitle(this, palette, "Métricas detalladas"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(10) })
        val uvNow = hours.optJSONArray("uv_index")?.optDouble(currentHourIndex, 0.0) ?: 0.0
        val pressure = current.optDouble("pressure_msl", Double.NaN)
        val visibilityKm = current.optDouble("visibility", Double.NaN) / 1000.0
        val metrics = listOf(
            WeatherMetric("Humedad", "${current.optInt("relative_humidity_2m")}%", "Rocío aprox. ${max(0, current.optInt("temperature_2m") - ((100 - current.optInt("relative_humidity_2m")) / 5))}°", WeatherUiMapper.humidityTone(current.optInt("relative_humidity_2m"))),
            WeatherMetric("Viento", "${current.optInt("wind_speed_10m")} km/h", "Ráfagas ${current.optInt("wind_gusts_10m", current.optInt("wind_speed_10m"))} km/h", WeatherUiMapper.windTone(current.optDouble("wind_speed_10m", 0.0))),
            WeatherMetric("Índice UV", String.format(java.util.Locale.getDefault(), "%.1f", uvNow), uvHint(uvNow), WeatherUiMapper.uvTone(uvNow)),
            WeatherMetric("Presión", if (pressure.isFinite()) String.format(java.util.Locale.getDefault(), "%.0f hPa", pressure) else "—", "Presión atmosférica al nivel del mar", WeatherMetric.Tone.ACCENT),
            WeatherMetric("Visibilidad", if (visibilityKm.isFinite()) String.format(java.util.Locale.getDefault(), "%.1f km", visibilityKm) else "—", "Alcance horizontal estimado", if (visibilityKm < 2.0) WeatherMetric.Tone.WARN else WeatherMetric.Tone.OK),
            WeatherMetric("Precipitación", String.format(java.util.Locale.getDefault(), "%.1f mm", current.optDouble("precipitation", 0.0)), "Probabilidad por hora: $rainProb%", if (rainProb >= 50) WeatherMetric.Tone.WARN else WeatherMetric.Tone.ACCENT)
        )
        metrics.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { idx, m ->
                val card = WeatherComponents.metricCard(this, palette, m)
                row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx == 0) marginEnd = dp(6) else marginStart = dp(6)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        val updatedAt = current.optString("time").substringAfter('T', "").take(5)
        content.addView(WeatherComponents.text(this, palette, "Fuente: Open-Meteo · hora local${if (updatedAt.isBlank()) "" else " · actualizado $updatedAt"}", 11f, palette.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        addBackgroundControls()
        animateEntrance(content)
    }

    private fun buildHourlyPoints(hours: JSONObject, start: Int): List<HourPoint> {
        val times = hours.optJSONArray("time") ?: return emptyList()
        val temps = hours.optJSONArray("temperature_2m") ?: return emptyList()
        val rains = hours.optJSONArray("precipitation_probability")
        val codes = hours.optJSONArray("weather_code")
        val dayFlags = hours.optJSONArray("is_day")
        val out = mutableListOf<HourPoint>()
        for (i in 0 until 24) {
            val idx = start + i
            if (idx >= times.length() || idx >= temps.length()) break
            out += HourPoint(if (i == 0) "Ahora" else times.optString(idx).substringAfter('T', "--:--"), temps.optDouble(idx).toInt(), rains?.optInt(idx) ?: 0, codes?.optInt(idx) ?: 0, (dayFlags?.optInt(idx, 1) ?: 1) != 0)
        }
        return out
    }

    private fun buildDayForecasts(daily: JSONObject): List<DayForecast> {
        val dates = daily.optJSONArray("time") ?: return emptyList()
        val codes = daily.optJSONArray("weather_code")
        val maxes = daily.optJSONArray("temperature_2m_max")
        val mins = daily.optJSONArray("temperature_2m_min")
        val rain = daily.optJSONArray("precipitation_probability_max")
        val out = mutableListOf<DayForecast>()
        for (i in 0 until dates.length()) {
            out += DayForecast(formatDay(dates.optString(i)), mins?.optDouble(i)?.toInt() ?: 0, maxes?.optDouble(i)?.toInt() ?: 0, codes?.optInt(i) ?: 0, rain?.optInt(i) ?: 0)
        }
        return out
    }

    private fun uvHint(uv: Double) = when {
        uv >= 8 -> "Muy alto, evita sol directo"
        uv >= 6 -> "Alto, usa protección 11:00-15:00"
        uv >= 3 -> "Moderado, protección recomendada"
        else -> "Bajo, sin riesgo alto"
    }

    @Deprecated("Use the close action for the location panel")
    override fun onBackPressed() {
        if (::searchDock.isInitialized && searchDock.visibility == View.VISIBLE) {
            searchDock.visibility = View.GONE
            return
        }
        super.onBackPressed()
    }



    private fun searchCity(query: String) {
        if (query.length < 2) { Toast.makeText(this, "Escribe al menos dos letras.", Toast.LENGTH_SHORT).show(); return }
        val resultsView = locationSearchResults
        resultsView?.removeAllViews()
        resultsView?.visibility = View.VISIBLE
        resultsView?.addView(WeatherComponents.text(this, palette, "Buscando lugares…", 12f, palette.muted).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) })
        locationSearchButton?.isEnabled = false
        locationSearchInput?.let { (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(it.windowToken, 0) }
        geoSearchCall?.cancel()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder().url("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=8&language=es&format=json").build()
        geoSearchCall = http.newCall(req).also { call -> call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: java.io.IOException) = runOnUiThread {
                if (call.isCanceled() || isFinishing || isDestroyed) return@runOnUiThread
                showSearchMessage("No se pudo buscar. Revisa tu conexión y vuelve a intentarlo.")
                locationSearchButton?.isEnabled = true
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val results = response.use { res -> if (res.isSuccessful) runCatching { JSONObject(res.body?.string().orEmpty()).optJSONArray("results") }.getOrNull() else null }
                runOnUiThread {
                    if (call.isCanceled() || isFinishing || isDestroyed) return@runOnUiThread
                    locationSearchButton?.isEnabled = true
                    val list = resultsView ?: return@runOnUiThread
                    list.removeAllViews()
                    if (results == null || results.length() == 0) {
                        showSearchMessage("No encontramos ese lugar. Prueba con una ciudad cercana.")
                        return@runOnUiThread
                    }
                    repeat(results.length()) { index ->
                        val item = results.optJSONObject(index) ?: return@repeat
                        val name = item.optString("name", query)
                        val detail = listOf(item.optString("admin1"), item.optString("country"))
                            .filter { it.isNotBlank() }.distinct().joinToString(", ")
                        list.addView(LinearLayout(this@NativeWeatherActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(12), dp(12), dp(12))
                            WeatherDesign.applyGlass(this, palette, 14, false)
                            isClickable = true
                            isFocusable = true
                            contentDescription = "Usar ubicación $name${if (detail.isBlank()) "" else ", $detail"}"
                            addView(WeatherComponents.text(context, palette, name, 14f, palette.text, true))
                            if (detail.isNotBlank()) addView(WeatherComponents.text(context, palette, detail, 11f, palette.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                            setOnClickListener {
                                list.visibility = View.GONE
                                searchDock.visibility = View.GONE
                                saveLocation(item.optDouble("latitude"), item.optDouble("longitude"), listOf(name, detail).filter { it.isNotBlank() }.joinToString(", "))
                            }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
                    }
                }
            }
        }) }
    }

    private fun showSearchMessage(message: String) {
        locationSearchResults?.apply {
            removeAllViews()
            visibility = View.VISIBLE
            addView(WeatherComponents.text(context, palette, message, 12f, palette.muted).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) })
        }
    }

    private fun requestLocation() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION_REQUEST)
            return
        }
        if (!locationServicesEnabled()) {
            renderNoLocation("La ubicación del teléfono está apagada. Actívala para detectar tu zona o busca una ciudad.")
            AlertDialog.Builder(this).setTitle("Activa la ubicación")
                .setMessage("CodeHub necesita que Android tenga activada la ubicación para detectar tu ciudad.")
                .setNegativeButton("Ahora no", null)
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    returningFromLocationSettings = true
                    runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                        .onFailure { returningFromLocationSettings = false }
                }.show()
            return
        }

        val attemptId = ++locationAttemptId
        locationToken?.cancel()
        locationToken = null
        renderNoLocation("Buscando una ubicación reciente…")
        val fused = LocationServices.getFusedLocationProviderClient(this)
        runCatching { fused.lastLocation }
            .onSuccess { task ->
                task.addOnSuccessListener { cached ->
                    if (attemptId != locationAttemptId || isFinishing || isDestroyed) return@addOnSuccessListener
                    if (isRecentUsableLocation(cached)) {
                        saveLocation(cached!!.latitude, cached.longitude, "")
                    } else requestFreshLocation(attemptId, Priority.PRIORITY_BALANCED_POWER_ACCURACY) {
                        requestFreshLocation(attemptId, Priority.PRIORITY_HIGH_ACCURACY) {
                            finishLocationFallback(attemptId)
                        }
                    }
                }.addOnFailureListener {
                    if (attemptId == locationAttemptId) requestFreshLocation(attemptId, Priority.PRIORITY_BALANCED_POWER_ACCURACY) {
                        requestFreshLocation(attemptId, Priority.PRIORITY_HIGH_ACCURACY) { finishLocationFallback(attemptId) }
                    }
                }
            }
            .onFailure {
                requestFreshLocation(attemptId, Priority.PRIORITY_BALANCED_POWER_ACCURACY) {
                    requestFreshLocation(attemptId, Priority.PRIORITY_HIGH_ACCURACY) { finishLocationFallback(attemptId) }
                }
            }
    }

    private fun requestFreshLocation(attemptId: Int, priority: Int, onUnavailable: () -> Unit) {
        if (attemptId != locationAttemptId || isFinishing || isDestroyed) return
        val token = CancellationTokenSource()
        locationToken = token
        val settled = AtomicBoolean(false)
        lateinit var timeout: Runnable
        fun failOnce() {
            if (attemptId != locationAttemptId || !settled.compareAndSet(false, true)) return
            mainHandler.removeCallbacks(timeout)
            token.cancel()
            if (locationToken === token) locationToken = null
            onUnavailable()
        }
        timeout = Runnable { failOnce() }
        mainHandler.postDelayed(timeout, 15_000L)
        try {
            val currentRequest = CurrentLocationRequest.Builder()
                .setPriority(priority)
                .setMaxUpdateAgeMillis(120_000L)
                .build()
            LocationServices.getFusedLocationProviderClient(this)
                .getCurrentLocation(currentRequest, token.token)
                .addOnSuccessListener { location ->
                    if (attemptId != locationAttemptId || isFinishing || isDestroyed) return@addOnSuccessListener
                    if (location != null && settled.compareAndSet(false, true)) {
                        mainHandler.removeCallbacks(timeout)
                        token.cancel()
                        if (locationToken === token) locationToken = null
                        saveLocation(location.latitude, location.longitude, "")
                    } else if (location == null) failOnce()
                }
                .addOnFailureListener { failOnce() }
        } catch (_: SecurityException) {
            failOnce()
        } catch (_: RuntimeException) {
            failOnce()
        }
    }

    private fun finishLocationFallback(attemptId: Int) {
        if (attemptId != locationAttemptId || isFinishing || isDestroyed) return
        val lastSystemLocation = runCatching {
            val manager = getSystemService(LOCATION_SERVICE) as LocationManager
            manager.getProviders(true).mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }.filter { isRecentUsableLocation(it, 30 * 60_000L) }
                .maxByOrNull { it.time }
        }.getOrNull()
        if (lastSystemLocation != null) {
            saveLocation(lastSystemLocation.latitude, lastSystemLocation.longitude, "")
        } else {
            renderNoLocation("Android no entregó una ubicación reciente. Revisa el permiso, activa Ubicación y vuelve a intentar; también puedes buscar tu ciudad.")
        }
    }

    private fun isRecentUsableLocation(location: Location?, maxAgeMs: Long = 15 * 60_000L): Boolean {
        if (location == null) return false
        val age = (System.currentTimeMillis() - location.time).coerceAtLeast(0L)
        if (age > maxAgeMs) return false
        return location.latitude.isFinite() && location.longitude.isFinite()
            && location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0
    }

    private fun locationServicesEnabled(): Boolean = runCatching {
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.isLocationEnabled
        else manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }.getOrDefault(false)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_REQUEST) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestLocation()
            else {
                renderNoLocation("No se concedió el permiso de ubicación. Puedes buscar tu ciudad o habilitar el permiso en los ajustes de CodeHub.")
                AlertDialog.Builder(this).setTitle("Permiso de ubicación")
                    .setMessage("Permite ubicación aproximada o precisa para encontrar el clima de tu zona.")
                    .setNegativeButton("Ahora no", null)
                    .setPositiveButton("Abrir ajustes") { _, _ ->
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
                        runCatching { startActivity(intent) }
                    }.show()
            }
        }
        if (requestCode == NOTIFICATION_REQUEST) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) pendingNotificationSwitch?.isChecked = true
            else Toast.makeText(this, "Sin permiso, Android no puede mostrar estas alertas.", Toast.LENGTH_LONG).show()
            pendingNotificationSwitch = null
        }
    }

    private fun saveLocation(newLat: Double, newLon: Double, newCity: String) {
        if (!newLat.isFinite() || !newLon.isFinite() || newLat !in -90.0..90.0 || newLon !in -180.0..180.0) return
        locationAttemptId++
        locationToken?.cancel()
        locationToken = null
        lat = newLat; lon = newLon; city = newCity
        prefs.edit().putLong("lat_bits", java.lang.Double.doubleToRawLongBits(lat))
            .putLong("lon_bits", java.lang.Double.doubleToRawLongBits(lon))
            .putString("widget_city", city)
            .putString("weather_location_source", if (city.isBlank()) "gps" else "manual")
            .apply()
        WeatherWidgetProvider.requestRefresh(this)
        WeatherNotificationProvider.refresh(this)
        CodeHubSyncScheduler.syncNow(this)
        loadWeather()
    }

    private fun addBackgroundControls() {
        val title = WeatherComponents.sectionTitle(this, palette, "Ajustes del clima")
        settingsSection = title
        content.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(6) })
        content.addView(
            WeatherComponents.text(this, palette, "Personaliza el movimiento del cielo y las alertas que recibes", 12f, palette.muted),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        )
        val bgAnim = Switch(this).apply {
            text = "Animar el cielo"; textSize = 13f; setTextColor(palette.text)
            isChecked = prefs.getBoolean("weather_bg_anim_enabled", true) && animationsEnabled()
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("weather_bg_anim_enabled", checked).apply()
                bgView.animationsEnabled = checked && animationsEnabled()
            }
        }
        val widget = Switch(this).apply {
            text = "Alertas meteorológicas"; textSize = 13f; setTextColor(palette.text)
            isChecked = prefs.getBoolean("weather_notification_enabled", true)
            setOnCheckedChangeListener { _, checked ->
                if (checked && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingNotificationSwitch = this; isChecked = false
                    ActivityCompat.requestPermissions(this@NativeWeatherActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
                    return@setOnCheckedChangeListener
                }
                prefs.edit().putBoolean("weather_notification_enabled", checked).apply()
                WeatherNotificationProvider.refresh(this@NativeWeatherActivity)
            }
        }
        val quakes = Switch(this).apply {
            text = "Alertas sísmicas"; textSize = 13f; setTextColor(palette.text)
            isChecked = prefs.getBoolean("quake_alert_enabled", true)
            setOnCheckedChangeListener { _, checked ->
                if (checked && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingNotificationSwitch = this; isChecked = false
                    ActivityCompat.requestPermissions(this@NativeWeatherActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
                    return@setOnCheckedChangeListener
                }
                WeatherNotificationProvider.setQuakeAlertsEnabled(this@NativeWeatherActivity, checked)
            }
        }
        val detector = Switch(this).apply {
            text = "Detector local por sensor"; textSize = 13f; setTextColor(palette.text)
            isChecked = prefs.getBoolean("quake_detector_enabled", true)
            setOnCheckedChangeListener { control, checked -> if (!setLocalQuakeDetector(checked)) control.isChecked = false }
        }
        content.addView(WeatherComponents.glassCard(this, palette, 24, false) {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(bgAnim)
            addView(widget, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(quakes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(detector, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(WeatherComponents.text(context, palette, "El detector usa acelerómetro local y notificación persistente. Android puede limitar trabajo en segundo plano según batería/permisos.", 11f, palette.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                addView(primaryButton("Permitir notificaciones") {
                    pendingNotificationSwitch = widget
                    ActivityCompat.requestPermissions(this@NativeWeatherActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun setLocalQuakeDetector(enabled: Boolean): Boolean {
        val service = Intent(this, QuakeDetectorService::class.java)
        try {
            if (enabled) {
                val sensorManager = getSystemService(SENSOR_SERVICE) as? android.hardware.SensorManager
                if (sensorManager?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) == null) {
                    Toast.makeText(this, "Este teléfono no ofrece un acelerómetro disponible para CodeHub.", Toast.LENGTH_LONG).show()
                    return false
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service) else startService(service)
                prefs.edit().putBoolean("quake_detector_enabled", true).apply()
                Toast.makeText(this, "Detector sísmico local activado.", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putBoolean("quake_detector_enabled", false).apply()
                stopService(service)
                Toast.makeText(this, "Detector sísmico local pausado.", Toast.LENGTH_SHORT).show()
            }
            return true
        } catch (error: RuntimeException) {
            prefs.edit().putBoolean("quake_detector_enabled", false).apply()
            Toast.makeText(this, "Android no permitió iniciar el detector: ${error.localizedMessage ?: "error de servicio"}", Toast.LENGTH_LONG).show()
            return false
        }
    }

    private fun requestWeatherWidgetPin() {
        val manager = getSystemService(APPWIDGET_SERVICE) as? AppWidgetManager
        val provider = ComponentName(this, WeatherWidgetProvider::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager?.isRequestPinAppWidgetSupported == true) {
            val requested = runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
            if (requested) {
                Toast.makeText(this, "Confirma en tu pantalla de inicio para añadir el widget.", Toast.LENGTH_LONG).show()
                return
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Añadir widget de clima")
            .setMessage("Mantén presionada la pantalla de inicio, abre Widgets y elige CodeHub · Clima.")
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun validLocation() = lat.isFinite() && lon.isFinite() && (lat != 0.0 || lon != 0.0)

    private fun animationsEnabled(): Boolean {
        if (!prefs.getBoolean("weather_bg_anim_enabled", true)) return false
        val am = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        if (am?.isPowerSaveMode == true) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !android.animation.ValueAnimator.areAnimatorsEnabled()) return false
        val scale = runCatching {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale > 0f
    }

    /** Las tarjetas entran en cascada una sola vez al cargar el pronóstico. */
    private fun animateEntrance(parent: LinearLayout) {
        if (!animationsEnabled()) return
        for (index in 1 until parent.childCount) {
            parent.getChildAt(index).apply {
                alpha = 0f
                translationY = dp(36).toFloat()
                animate().alpha(1f).translationY(0f)
                    .setStartDelay(minOf(index, 8) * 70L).setDuration(420L)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    private fun countUp(view: TextView, target: Int) {
        temperatureAnimator?.cancel()
        temperatureAnimator = null
        view.text = "$target°"
        if (!animationsEnabled()) return
        temperatureAnimator = ValueAnimator.ofInt(target - 12, target).apply {
            duration = 900L
            interpolator = DecelerateInterpolator()
            addUpdateListener { view.text = "${it.animatedValue}°" }
            start()
        }
    }

    private fun formatDay(value: String): String = runCatching {
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(value)
        java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(date ?: return@runCatching value)
            .replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }
    }.getOrDefault(value)

    private fun weatherName(code: Int) = WeatherUiMapper.description(code)
    /** Open-Meteo returns current/sunrise/sunset in the selected location's timezone. */
    private fun isDayAtLocationTime(current: JSONObject, daily: JSONObject): Boolean {
        val currentTime = current.optString("time", "").substringAfter('T', "").take(5)
        val sunrise = daily.optJSONArray("sunrise")?.optString(0, "")?.substringAfter('T', "")?.take(5).orEmpty()
        val sunset = daily.optJSONArray("sunset")?.optString(0, "")?.substringAfter('T', "")?.take(5).orEmpty()
        if (currentTime.length == 5 && sunrise.length == 5 && sunset.length == 5) {
            return currentTime >= sunrise && currentTime < sunset
        }
        return current.optInt("is_day", 1) == 1
    }

    // Legacy helpers removed; new glass UI uses WeatherComponents/WeatherDesign.
}
