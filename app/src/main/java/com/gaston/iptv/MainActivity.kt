package com.gaston.iptv

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

data class Profile(
    val id: String,
    val name: String,
    val server: String,
    val username: String,
    val password: String
)

data class CategoryItem(
    val id: String,
    val name: String
)

data class MediaEntry(
    val id: String,
    val name: String,
    val icon: String,
    val category: String,
    val type: String,
    val containerExt: String = "mp4",
    val directUrl: String = "",
    val plot: String = "",
    val year: String = ""
)

data class EpisodeEntry(
    val id: String,
    val title: String,
    val season: String,
    val episodeNum: String,
    val containerExt: String,
    val duration: String,
    val image: String
)

data class ContinueItem(
    val key: String,
    val type: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val movieId: String = "",
    val seriesId: String = "",
    val episodeId: String = "",
    val episodeTitle: String = "",
    val season: String = "",
    val containerExt: String = "mp4"
)

class MainActivity : Activity() {

    private val bgDark = Color.parseColor("#0A0014")
    private val panelDark = Color.parseColor("#14002B")
    private val cardDark = Color.parseColor("#1A0A30")
    private val green = Color.parseColor("#39FF14")
    private val cyan = Color.parseColor("#00F0FF")
    private val purple = Color.parseColor("#7A00FF")
    private val pink = Color.parseColor("#FF2BD6")
    private val yellow = Color.parseColor("#F7FF00")
    private val gold = Color.parseColor("#D4B46A")
    private val textWhite = Color.parseColor("#F6F0FF")
    private val textGray = Color.parseColor("#B8AEC9")
    private val chipBg = Color.parseColor("#221438")

    private val CONTROL_URL = "https://raw.githubusercontent.com/Gastonboca10/GASTON-IPTV-LIGHT/main/control.json"

    private lateinit var rootFrame: FrameLayout
    private lateinit var currentScreen: FrameLayout
    private var currentRoute = "login"

    private val prefs by lazy { getSharedPreferences("gaston_iptv", Context.MODE_PRIVATE) }

    private val profiles = mutableListOf<Profile>()
    private var editingProfileId: String? = null
    private var activeProfile: Profile? = null

    private var urlInput: EditText? = null
    private var profileNameInput: EditText? = null
    private var serverInput: EditText? = null
    private var usernameInput: EditText? = null
    private var passwordInput: EditText? = null
    private var loginMessage: TextView? = null
    private var profilesContainer: LinearLayout? = null

    private var gridView: GridView? = null
    private var catalogAdapter: CatalogAdapter? = null
    private var catalogTitle: TextView? = null
    private var catalogCount: TextView? = null
    private var searchInput: EditText? = null
    private var categoryRow: LinearLayout? = null
    private var catalogMessage: TextView? = null

    private var currentSection: String = "live"
    private val categories = mutableListOf<CategoryItem>()
    private var currentCategoryId: String = "all"
    private val allEntries = mutableListOf<MediaEntry>()
    private val visibleEntries = mutableListOf<MediaEntry>()
    private var catalogRequestId = 0

    private val favoritesMap = linkedMapOf<String, MediaEntry>()

    private var movieDialogView: View? = null

    private var playerOverlay: FrameLayout? = null
    private var playerView: PlayerView? = null
    private var playerTopBarView: LinearLayout? = null
    private var playerTitleView: TextView? = null
    private var playerStatusView: TextView? = null
    private var playerSeekInfoView: TextView? = null
    private var exoPlayer: ExoPlayer? = null
    private var currentPlayUrl: String = ""
    private var fallbackPlayUrl: String? = null
    private var triedAlternativeStream = false
    private var topBarHideRunnable: Runnable? = null
    private var seekInfoHideRunnable: Runnable? = null

    private var liveZapList: List<MediaEntry> = emptyList()
    private var liveZapIndex: Int = -1

    private var currentContinueItem: ContinueItem? = null
    private var savePositionRunnable: Runnable? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val apiExecutor = Executors.newSingleThreadExecutor()
    private val imageExecutor = Executors.newFixedThreadPool(4)
    private val memoryCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceAtLeast(4096)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootFrame = FrameLayout(this)
        currentScreen = FrameLayout(this)

        window.statusBarColor = bgDark
        window.navigationBarColor = Color.BLACK

        loadProfiles()
        loadFavorites()

        rootFrame.setBackgroundColor(bgDark)
        setContentView(rootFrame)

        checkRemotePinAndStart()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // =====================================
    // PIN REMOTO
    // =====================================

    private fun checkRemotePinAndStart() {
        apiExecutor.execute {
            var activo = true
            var pinRemoto = prefs.getString("last_remote_pin", "") ?: ""
            var mensajeBloqueo = "Acceso bloqueado por el administrador"
            var onlineOk = false

            try {
                val body = httpGet(CONTROL_URL)
                val json = JSONObject(body)
                activo = json.optBoolean("activo", true)
                pinRemoto = json.optString("pin", pinRemoto).trim()
                mensajeBloqueo = json.optString("mensaje", mensajeBloqueo)
                onlineOk = true
                prefs.edit().putString("last_remote_pin", pinRemoto).apply()
            } catch (_: Exception) {
                activo = prefs.getBoolean("last_remote_active", true)
                pinRemoto = prefs.getString("last_remote_pin", "") ?: ""
            }

            if (onlineOk) {
                prefs.edit().putBoolean("last_remote_active", activo).apply()
            }

            runOnUiThread {
                if (!activo) {
                    showBlockedScreen(mensajeBloqueo)
                    return@runOnUiThread
                }

                if (pinRemoto.isBlank()) {
                    showLoginScreen()
                    return@runOnUiThread
                }

                val savedPin = prefs.getString("validated_pin", "") ?: ""
                if (savedPin == pinRemoto) {
                    showLoginScreen()
                } else {
                    showPinScreen(pinRemoto)
                }
            }
        }
    }

    private fun showBlockedScreen(msg: String) {
        currentRoute = "blocked"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bgDark)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "⛔ ACCESO BLOQUEADO"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pink)
            gravity = Gravity.CENTER
        })

        root.addView(TextView(this).apply {
            text = msg
            textSize = 15f
            setTextColor(textWhite)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(20))
        })

        currentScreen = FrameLayout(this)
        currentScreen.addView(root, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)
    }

    private fun showPinScreen(remotePin: String) {
        currentRoute = "pin"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bgDark)
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }

        root.addView(TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 0f, cyan)
        })

        root.addView(TextView(this).apply {
            text = "🔒 Ingresá el PIN de acceso"
            textSize = 16f
            setTextColor(textWhite)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
        })

        val pinInput = makeInputEditText("PIN").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            textSize = 20f
        }

        val msg = TextView(this).apply {
            visibility = View.GONE
            setTextColor(pink)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        }

        val btn = makeNeonButton("✅ ENTRAR", Color.parseColor("#7AC70C"), green, Color.parseColor("#06120A"), 16f).apply {
            setOnClickListener {
                val entered = pinInput.text.toString().trim()
                if (entered == remotePin) {
                    prefs.edit().putString("validated_pin", entered).apply()
                    showLoginScreen()
                } else {
                    msg.visibility = View.VISIBLE
                    msg.text = "❌ PIN incorrecto"
                }
            }
        }

        root.addView(pinInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        root.addView(msg)
        root.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        currentScreen = FrameLayout(this)
        currentScreen.addView(root, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)
        pinInput.requestFocus()
    }

    // =====================================
    // PANTALLA COMPLETA / BARRAS / ORIENTACIÓN
    // =====================================

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    @Suppress("DEPRECATION")
    private fun showSystemBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    private fun enterPlayerFullscreen() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
    }

    private fun togglePlayerOrientation() {
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            showSystemBars()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            hideSystemBars()
        }
        showPlayerTopBarTemporarily()
    }

    private fun exitPlayerFullscreen() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showSystemBars()
    }

    // =====================================
    // UI Y COLORES
    // =====================================

    private fun makeRoundedBg(
        fillColor: Int,
        strokeColor: Int,
        strokeDp: Int = 1,
        radiusDp: Int = 8
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            setStroke(dp(strokeDp), strokeColor)
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun makeFocusableBg(normalFill: Int, normalStroke: Int, focusStroke: Int): StateListDrawable {
        val normal = makeRoundedBg(normalFill, normalStroke, 1, 8)
        val focused = makeRoundedBg(Color.parseColor("#263A52"), focusStroke, 2, 8)
        val pressed = makeRoundedBg(Color.parseColor("#2F4A66"), green, 2, 8)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_selected), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun makeNeonButton(
        label: String,
        fillColor: Int,
        strokeColor: Int,
        textColor: Int = Color.WHITE,
        textSize: Float = 13f
    ): Button {
        return Button(this).apply {
            text = label
            this.textSize = textSize
            isAllCaps = false
            setTextColor(textColor)
            typeface = Typeface.DEFAULT_BOLD
            background = makeFocusableBg(fillColor, strokeColor, yellow)
            isFocusable = true
            isFocusableInTouchMode = false
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
    }

    private fun makeInputEditText(hintText: String, multiLine: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.parseColor("#8C80A3"))
            setTextColor(textWhite)
            textSize = 13f
            background = makeRoundedBg(Color.parseColor("#0E001F"), purple, 1, 7)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (multiLine) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 2
                maxLines = 3
            } else {
                setSingleLine(true)
            }
            isFocusable = true
            isFocusableInTouchMode = true
        }
    }

    private fun showMessage(view: TextView?, text: String, color: Int) {
        view ?: return
        view.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        view.text = text
        view.setTextColor(color)
        view.background = makeRoundedBg(Color.parseColor("#190B2E"), color, 1, 7)
        view.setPadding(dp(10), dp(8), dp(10), dp(8))
    }

    // =====================================
    // PANTALLA 1: LOGIN Y PERFILES
    // =====================================

    private fun showLoginScreen() {
        closePlayerIfOpen()
        closeMovieDialog()
        currentRoute = "login"
        currentScreen = FrameLayout(this)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bgDark)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        val header = TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 0f, cyan)
            setPadding(0, dp(6), 0, dp(12))
        }
        container.addView(header)

        val formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(panelDark, pink, 1, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        urlInput = makeInputEditText("URL completa (get.php?username=...&password=...)", true)
        profileNameInput = makeInputEditText("Nombre del perfil")
        serverInput = makeInputEditText("http://servidor.com:8080")
        usernameInput = makeInputEditText("Usuario")
        passwordInput = makeInputEditText("Password").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        var passwordVisible = false
        val passwordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val eyeBtn = makeNeonButton("👁️", Color.parseColor("#221438"), purple, Color.WHITE, 14f).apply {
            setOnClickListener {
                passwordVisible = !passwordVisible
                if (passwordVisible) {
                    passwordInput?.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    text = "🙈"
                } else {
                    passwordInput?.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    text = "👁️"
                }
                passwordInput?.setSingleLine(true)
                passwordInput?.setSelection(passwordInput?.text?.length ?: 0)
            }
        }
        passwordRow.addView(passwordInput, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        passwordRow.addView(eyeBtn, LinearLayout.LayoutParams(dp(52), dp(44)))

        val extractBtn = makeNeonButton("🔍 EXTRAER URL", Color.parseColor("#1B77FF"), cyan).apply {
            setOnClickListener { extractUrlFromInput() }
        }

        val connectBtn = makeNeonButton(
            "🔌 CONECTAR",
            Color.parseColor("#7AC70C"),
            green,
            Color.parseColor("#06120A")
        ).apply {
            setOnClickListener { connectFromForm() }
        }

        val clearBtn = makeNeonButton("🧹 LIMPIAR", Color.parseColor("#1B77FF"), cyan).apply {
            setOnClickListener { clearLoginForm() }
        }

        loginMessage = TextView(this).apply {
            visibility = View.GONE
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        }

        formCard.addView(TextView(this).apply { text = "Pegar URL"; setTextColor(textGray); textSize = 12f })
        formCard.addView(urlInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        formCard.addView(extractBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        formCard.addView(loginMessage)
        formCard.addView(TextView(this).apply { text = "Nombre del perfil"; setTextColor(textGray); textSize = 12f; setPadding(0, dp(6), 0, 0) })
        formCard.addView(profileNameInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        formCard.addView(serverInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        formCard.addView(usernameInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        formCard.addView(TextView(this).apply { text = "Password"; setTextColor(textGray); textSize = 12f; setPadding(0, dp(6), 0, 0) })
        formCard.addView(passwordRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        formCard.addView(connectBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        formCard.addView(clearBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        container.addView(formCard)

        val profilesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(panelDark, pink, 1, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }

        profilesCard.addView(TextView(this).apply {
            text = "👥 Perfiles guardados"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        })

        profilesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        profilesCard.addView(profilesContainer)

        container.addView(profilesCard)
        scroll.addView(container)
        currentScreen.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)

        renderProfilesList()
        urlInput?.requestFocus()
    }

    private fun extractUrlFromInput() {
        val raw = urlInput?.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            showMessage(loginMessage, "⚠️ Pegá una URL Xtream o M3U.", pink)
            return
        }
        try {
            val uri = Uri.parse(raw)
            val u = uri.getQueryParameter("username")
            val p = uri.getQueryParameter("password")
            if (u.isNullOrBlank() || p.isNullOrBlank()) {
                showMessage(loginMessage, "❌ La URL no contiene username/password.", pink)
                return
            }
            val parsedUrl = URL(raw)
            val origin = "${parsedUrl.protocol}://${parsedUrl.authority}"
            serverInput?.setText(origin)
            usernameInput?.setText(u)
            passwordInput?.setText(p)
            if (profileNameInput?.text.isNullOrBlank()) {
                profileNameInput?.setText("Mi IPTV")
            }
            showMessage(loginMessage, "✅ Datos extraídos correctamente.", green)
        } catch (e: Exception) {
            showMessage(loginMessage, "❌ URL no válida.", pink)
        }
    }

    private fun clearLoginForm() {
        urlInput?.setText("")
        profileNameInput?.setText("")
        serverInput?.setText("")
        usernameInput?.setText("")
        passwordInput?.setText("")
        editingProfileId = null
        showMessage(loginMessage, "", green)
    }

    private fun connectFromForm() {
        val name = profileNameInput?.text?.toString()?.trim().orEmpty().ifBlank { "Mi IPTV" }
        val server = serverInput?.text?.toString()?.trim()?.trimEnd('/').orEmpty()
        val user = usernameInput?.text?.toString()?.trim().orEmpty()
        val pass = passwordInput?.text?.toString().orEmpty()

        if (server.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            showMessage(loginMessage, "⚠️ Completá servidor, usuario y password.", pink)
            return
        }
        val profile = Profile(
            id = editingProfileId ?: System.currentTimeMillis().toString(),
            name = name,
            server = server,
            username = user,
            password = pass
        )
        connectProfile(profile)
    }

    private fun loadProfiles() {
        profiles.clear()
        val raw = prefs.getString("profiles_json", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                profiles.add(
                    Profile(
                        o.optString("id"),
                        o.optString("name"),
                        o.optString("server"),
                        o.optString("username"),
                        o.optString("password")
                    )
                )
            }
        } catch (_: Exception) {}
    }

    private fun saveProfiles() {
        val arr = JSONArray()
        profiles.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("name", it.name)
                put("server", it.server)
                put("username", it.username)
                put("password", it.password)
            })
        }
        prefs.edit().putString("profiles_json", arr.toString()).apply()
    }

    private fun renderProfilesList() {
        val cont = profilesContainer ?: return
        cont.removeAllViews()

        if (profiles.isEmpty()) {
            cont.addView(TextView(this).apply {
                text = "📭 Sin perfiles guardados"
                setTextColor(textGray)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
            })
            return
        }

        profiles.forEach { p ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedBg(cardDark, purple, 1, 9)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }

            card.addView(TextView(this).apply {
                text = "👤 ${p.name}"
                setTextColor(green)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, dp(8))
            })

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val btnConnect = makeNeonButton("🔌 CONECTAR", Color.parseColor("#7AC70C"), green, Color.parseColor("#06120A"), 10f)
            val btnEdit = makeNeonButton("✏️ EDITAR", Color.parseColor("#1B77FF"), cyan, Color.WHITE, 10f)
            val btnDel = makeNeonButton("🗑️ ELIMINAR", Color.parseColor("#C2185B"), pink, Color.WHITE, 10f)

            btnConnect.setOnClickListener { connectProfile(p) }
            btnEdit.setOnClickListener {
                editingProfileId = p.id
                profileNameInput?.setText(p.name)
                serverInput?.setText(p.server)
                usernameInput?.setText(p.username)
                passwordInput?.setText(p.password)
                showMessage(loginMessage, "✏️ Editando perfil. Pulsa CONECTAR para guardar.", cyan)
            }
            btnDel.setOnClickListener {
                profiles.removeAll { it.id == p.id }
                saveProfiles()
                renderProfilesList()
            }

            btnRow.addView(btnConnect, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
            btnRow.addView(btnEdit, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
            btnRow.addView(btnDel, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(btnRow)
            cont.addView(card)
        }
    }

    private fun connectProfile(profile: Profile) {
        showMessage(loginMessage, "⏳ Conectando con el servidor...", cyan)
        apiExecutor.execute {
            try {
                val url = buildApiUrl(profile, emptyMap())
                val body = httpGet(url)
                val json = JSONObject(body)
                val userInfo = json.optJSONObject("user_info")
                val auth = userInfo?.optString("auth", "0") ?: "0"
                val status = json.optString("status", "")
                val ok = auth == "1" || status.equals("Active", true) || (userInfo != null && status != "Disabled")

                runOnUiThread {
                    if (!ok) {
                        showMessage(loginMessage, "❌ Credenciales incorrectas.", pink)
                        return@runOnUiThread
                    }
                    val idx = profiles.indexOfFirst { it.id == profile.id }
                    if (idx >= 0) profiles[idx] = profile else profiles.add(profile)
                    saveProfiles()
                    editingProfileId = null
                    activeProfile = profile
                    showHomeScreen()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    showMessage(loginMessage, "❌ Error de conexión: ${e.message ?: "revisa red/servidor"}", pink)
                }
            }
        }
    }

    // =====================================
    // PANTALLA 2: MENÚ PRINCIPAL
    // =====================================

    private fun showHomeScreen() {
        closePlayerIfOpen()
        closeMovieDialog()
        currentRoute = "home"
        currentScreen = FrameLayout(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgDark)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }

        val changeProfileBtn = makeNeonButton("👤 CAMBIAR PERFIL", Color.parseColor("#2A1245"), pink, Color.WHITE, 10f).apply {
            setOnClickListener { showLoginScreen() }
        }

        headerRow.addView(title)
        headerRow.addView(changeProfileBtn)
        root.addView(headerRow)

        root.addView(TextView(this).apply {
            text = "Conectado: ${activeProfile?.name ?: ""} (${activeProfile?.server ?: ""})"
            setTextColor(textGray)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(16))
        })

        val btnLive = makeNeonButton("📡 TV EN VIVO", Color.parseColor("#123A5A"), cyan, Color.WHITE, 17f).apply {
            setOnClickListener { openSection("live") }
        }
        val btnMovies = makeNeonButton("🎬 PELÍCULAS", Color.parseColor("#2B124D"), pink, Color.WHITE, 17f).apply {
            setOnClickListener { openSection("movie") }
        }
        val btnSeries = makeNeonButton("📺 SERIES", Color.parseColor("#1A3D2A"), green, Color.WHITE, 17f).apply {
            setOnClickListener { openSection("series") }
        }
        val btnFavs = makeNeonButton("💖 FAVORITOS", Color.parseColor("#4A1E32"), gold, Color.WHITE, 17f).apply {
            setOnClickListener { openSection("favorites") }
        }
        val btnContinue = makeNeonButton("🕒 CONTINUAR VIENDO", Color.parseColor("#20354A"), cyan, Color.WHITE, 15f).apply {
            setOnClickListener { showContinueListDialog() }
        }

        listOf(btnLive, btnMovies, btnSeries, btnFavs).forEach {
            root.addView(it, LinearLayout.LayoutParams(-1, dp(60)).apply { bottomMargin = dp(10) })
        }
        root.addView(btnContinue, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(4) })

        currentScreen.addView(root, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)
        btnLive.requestFocus()
    }

    // =====================================
    // CONTINUAR VIENDO (CON BAJADA DIRECTA A BOTONES)
    // =====================================

    private fun loadContinueList(): MutableList<ContinueItem> {
        val list = mutableListOf<ContinueItem>()
        val raw = prefs.getString("continue_list", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    ContinueItem(
                        key = o.optString("key"),
                        type = o.optString("type"),
                        title = o.optString("title"),
                        positionMs = o.optLong("positionMs", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        movieId = o.optString("movieId"),
                        seriesId = o.optString("seriesId"),
                        episodeId = o.optString("episodeId"),
                        episodeTitle = o.optString("episodeTitle"),
                        season = o.optString("season"),
                        containerExt = o.optString("containerExt", "mp4")
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    private fun saveContinueList(list: List<ContinueItem>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("key", c.key)
                put("type", c.type)
                put("title", c.title)
                put("positionMs", c.positionMs)
                put("durationMs", c.durationMs)
                put("movieId", c.movieId)
                put("seriesId", c.seriesId)
                put("episodeId", c.episodeId)
                put("episodeTitle", c.episodeTitle)
                put("season", c.season)
                put("containerExt", c.containerExt)
            })
        }
        prefs.edit().putString("continue_list", arr.toString()).apply()
    }

    private fun upsertContinue(item: ContinueItem) {
        val list = loadContinueList()
        list.removeAll { it.key == item.key }
        if (item.positionMs > 5000) {
            list.add(0, item)
        }
        while (list.size > 20) list.removeAt(list.size - 1)
        saveContinueList(list)
    }

    private fun removeContinueByKey(key: String) {
        val list = loadContinueList()
        list.removeAll { it.key == key }
        saveContinueList(list)
    }

    private fun getContinueByKey(key: String): ContinueItem? {
        return loadContinueList().firstOrNull { it.key == key }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }

    private fun showContinueListDialog() {
        closeMovieDialog()

        val fullOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }

        val dialog = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(panelDark, pink, 1, 12)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = FrameLayout.LayoutParams(-1, -1).apply {
                leftMargin = dp(16)
                rightMargin = dp(16)
                topMargin = dp(24)
                bottomMargin = dp(24)
            }
        }

        dialog.addView(TextView(this).apply {
            text = "🕒 CONTINUAR VIENDO"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cyan)
            setPadding(0, 0, 0, dp(10))
        })

        val emptyView = TextView(this).apply {
            text = "Todavía no miraste ninguna película o serie."
            setTextColor(textGray)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(20))
        }

        val listView = ListView(this).apply {
            divider = ColorDrawable(Color.parseColor("#2A1A40"))
            dividerHeight = dp(6)
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            selector = ColorDrawable(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }

        dialog.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.addView(emptyView, LinearLayout.LayoutParams(-1, 0, 1f))

        val currentList = loadContinueList().toMutableList()

        fun refresh() {
            if (currentList.isEmpty()) {
                listView.visibility = View.GONE
                emptyView.visibility = View.VISIBLE
            } else {
                emptyView.visibility = View.GONE
                listView.visibility = View.VISIBLE
            }
            listView.adapter = object : BaseAdapter() {
                override fun getCount(): Int = currentList.size
                override fun getItem(position: Int): Any = currentList[position]
                override fun getItemId(position: Int): Long = position.toLong()

                override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                    val row = convertView as? LinearLayout ?: run {
                        val r = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = makeFocusableBg(Color.parseColor("#16102A"), Color.parseColor("#2A2040"), cyan)
                            setPadding(dp(12), dp(12), dp(8), dp(12))
                            isFocusable = false
                            layoutParams = AbsListView.LayoutParams(-1, -2)
                        }
                        val texts = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        }
                        val t = TextView(this@MainActivity).apply {
                            setTextColor(Color.WHITE)
                            textSize = 14f
                            typeface = Typeface.DEFAULT_BOLD
                        }
                        val s = TextView(this@MainActivity).apply {
                            setTextColor(green)
                            textSize = 12f
                            setPadding(0, dp(4), 0, 0)
                        }
                        texts.addView(t)
                        texts.addView(s)

                        val del = TextView(this@MainActivity).apply {
                            textSize = 20f
                            setTextColor(pink)
                            gravity = Gravity.CENTER
                            setPadding(dp(12), dp(8), dp(6), dp(8))
                        }
                        r.addView(texts)
                        r.addView(del)
                        r
                    }

                    val c = currentList[position]
                    val texts = row.getChildAt(0) as LinearLayout
                    val t = texts.getChildAt(0) as TextView
                    val s = texts.getChildAt(1) as TextView
                    val del = row.getChildAt(1) as TextView

                    t.text = c.title
                    val prog = formatTime(c.positionMs) + " / " + formatTime(c.durationMs)
                    s.text = "▶ Continuar desde $prog"

                    del.setOnClickListener {
                        currentList.removeAll { it.key == c.key }
                        saveContinueList(currentList)
                        refresh()
                    }
                    return row
                }
            }
        }

        refresh()

        listView.setOnItemClickListener { _, _, position, _ ->
            val c = currentList.getOrNull(position) ?: return@setOnItemClickListener
            closeMovieDialog()
            resumeContinueItem(c)
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }

        val clearAllBtn = makeNeonButton("🗑️ BORRAR TODO", Color.parseColor("#4A1E2A"), pink, Color.WHITE, 12f).apply {
            setOnClickListener {
                currentList.clear()
                saveContinueList(emptyList())
                refresh()
            }
        }

        val closeBtn = makeNeonButton("❌ CERRAR", Color.parseColor("#2A2A33"), gold, Color.WHITE, 12f).apply {
            setOnClickListener { closeMovieDialog() }
        }

        btnRow.addView(clearAllBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        btnRow.addView(closeBtn, LinearLayout.LayoutParams(0, -2, 1f))
        dialog.addView(btnRow)

        // ==== BAJAR DIRECTO DEL ÚLTIMO ÍTEM A LOS BOTONES ====
        listView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (listView.count > 0 && listView.selectedItemPosition >= listView.count - 1) {
                    val target = if (currentList.isNotEmpty()) clearAllBtn else closeBtn
                    target.requestFocus()
                    return@setOnKeyListener true
                }
            }
            false
        }

        // ==== SUBIR DESDE LOS BOTONES AL ÚLTIMO ÍTEM ====
        clearAllBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (listView.visibility == View.VISIBLE && listView.count > 0) {
                    listView.requestFocus()
                    listView.setSelection(listView.count - 1)
                    return@setOnKeyListener true
                }
            }
            false
        }
        closeBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (listView.visibility == View.VISIBLE && listView.count > 0) {
                    listView.requestFocus()
                    listView.setSelection(listView.count - 1)
                    return@setOnKeyListener true
                }
            }
            false
        }

        fullOverlay.addView(dialog)
        movieDialogView = fullOverlay
        rootFrame.addView(fullOverlay)

        listView.postDelayed({
            if (listView.visibility == View.VISIBLE && listView.count > 0) {
                listView.requestFocus()
                listView.setSelection(0)
            } else {
                clearAllBtn.requestFocus()
            }
        }, 100)
    }

    private fun resumeContinueItem(c: ContinueItem) {
        val profile = activeProfile ?: return
        when (c.type) {
            "movie" -> {
                val entry = MediaEntry(
                    id = c.movieId,
                    name = c.title,
                    icon = "",
                    category = "",
                    type = "movie",
                    containerExt = c.containerExt
                )
                val url = buildMovieUrl(profile, entry)
                playMedia(url, c.title, null, c, c.positionMs)
            }
            "series_ep" -> {
                val ep = EpisodeEntry(
                    id = c.episodeId,
                    title = c.episodeTitle,
                    season = c.season,
                    episodeNum = "",
                    containerExt = c.containerExt,
                    duration = "",
                    image = ""
                )
                val url = buildSeriesEpisodeUrl(profile, ep)
                playMedia(url, c.title, null, c, c.positionMs)
            }
        }
    }

    // =====================================
    // PANTALLA 3: CATÁLOGO
    // =====================================

    private fun openSection(section: String) {
        closePlayerIfOpen()
        closeMovieDialog()
        currentRoute = "catalog"
        currentSection = section
        currentCategoryId = "all"
        catalogRequestId++
        categories.clear()
        allEntries.clear()
        visibleEntries.clear()

        buildCatalogLayout()

        when (section) {
            "live" -> loadCategoriesAndContent("get_live_categories")
            "movie" -> loadCategoriesAndContent("get_vod_categories")
            "series" -> loadCategoriesAndContent("get_series_categories")
            "favorites" -> loadFavoritesSection()
        }
    }

    private fun buildCatalogLayout() {
        currentScreen = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101018"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val backBtn = makeNeonButton("← VOLVER", Color.parseColor("#25252E"), gold, Color.WHITE, 11f).apply {
            setOnClickListener { showHomeScreen() }
        }

        catalogTitle = TextView(this).apply {
            text = when (currentSection) {
                "live" -> "TV EN VIVO"
                "movie" -> "PELÍCULAS"
                "series" -> "SERIES"
                else -> "FAVORITOS"
            }
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) }
        }

        catalogCount = TextView(this).apply {
            text = "0"
            textSize = 12f
            setTextColor(gold)
        }

        topRow.addView(backBtn)
        topRow.addView(catalogTitle)
        topRow.addView(catalogCount)
        root.addView(topRow)

        searchInput = makeInputEditText(
            when (currentSection) {
                "live" -> "Buscar canal..."
                "movie" -> "Buscar película..."
                "series" -> "Buscar serie..."
                else -> "Buscar favorito..."
            }
        ).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyCatalogFilter()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        root.addView(searchInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
        }
        hScroll.addView(categoryRow)
        root.addView(hScroll, LinearLayout.LayoutParams(-1, -2))

        catalogMessage = TextView(this).apply {
            visibility = View.GONE
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        root.addView(catalogMessage, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        gridView = GridView(this).apply {
            numColumns = 3
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(6)
            verticalSpacing = dp(8)
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            selector = ColorDrawable(Color.TRANSPARENT)
        }

        catalogAdapter = CatalogAdapter()
        gridView?.adapter = catalogAdapter

        gridView?.setOnItemClickListener { _, _, position, _ ->
            val item = visibleEntries.getOrNull(position) ?: return@setOnItemClickListener
            handleItemClick(item, position)
        }

        gridView?.setOnItemLongClickListener { _, _, position, _ ->
            val item = visibleEntries.getOrNull(position) ?: return@setOnItemLongClickListener true
            toggleFavorite(item)
            catalogAdapter?.notifyDataSetChanged()
            true
        }

        root.addView(gridView, LinearLayout.LayoutParams(-1, 0, 1f))

        currentScreen.addView(root, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)
    }

    private fun renderCategoryChips() {
        val row = categoryRow ?: return
        row.removeAllViews()

        if (currentSection == "favorites") {
            row.visibility = View.GONE
            return
        }
        row.visibility = View.VISIBLE

        val allChip = makeCategoryChip("Todos", currentCategoryId == "all")
        allChip.setOnClickListener {
            currentCategoryId = "all"
            renderCategoryChips()
            fetchStreamsForCategory("all")
        }
        row.addView(allChip)

        categories.forEach { cat ->
            val chip = makeCategoryChip(cat.name, currentCategoryId == cat.id)
            chip.setOnClickListener {
                currentCategoryId = cat.id
                renderCategoryChips()
                fetchStreamsForCategory(cat.id)
            }
            row.addView(chip)
        }
    }

    private fun makeCategoryChip(label: String, active: Boolean): Button {
        val bg = if (active) {
            makeRoundedBg(gold, gold, 1, 20)
        } else {
            makeFocusableBg(chipBg, Color.parseColor("#3A2A50"), cyan)
        }
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(if (active) Color.parseColor("#111111") else Color.WHITE)
            background = bg
            isFocusable = true
            isFocusableInTouchMode = false
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }
        }
    }

    private fun loadCategoriesAndContent(catAction: String) {
        val profile = activeProfile ?: return
        val reqId = ++catalogRequestId
        showMessage(catalogMessage, "⏳ Cargando categorías...", cyan)

        apiExecutor.execute {
            try {
                val body = httpGet(buildApiUrl(profile, mapOf("action" to catAction)))
                val arr = JSONArray(body)
                val list = mutableListOf<CategoryItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("category_id")
                    val name = o.optString("category_name", "Sin nombre")
                    if (id.isNotBlank()) list.add(CategoryItem(id, name))
                }
                runOnUiThread {
                    if (reqId != catalogRequestId) return@runOnUiThread
                    categories.clear()
                    categories.addAll(list)
                    renderCategoryChips()
                    fetchStreamsForCategory("all")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (reqId != catalogRequestId) return@runOnUiThread
                    showMessage(catalogMessage, "❌ Error categorías: ${e.message}", pink)
                }
            }
        }
    }

    private fun fetchStreamsForCategory(categoryId: String) {
        val profile = activeProfile ?: return
        val reqId = ++catalogRequestId
        val action = when (currentSection) {
            "live" -> "get_live_streams"
            "movie" -> "get_vod_streams"
            "series" -> "get_series"
            else -> return
        }
        showMessage(catalogMessage, "⏳ Cargando contenido...", cyan)

        apiExecutor.execute {
            try {
                val params = mutableMapOf("action" to action)
                if (categoryId != "all") params["category_id"] = categoryId
                val body = httpGet(buildApiUrl(profile, params))
                val arr = JSONArray(body)
                val entries = mutableListOf<MediaEntry>()

                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    when (currentSection) {
                        "live" -> {
                            entries.add(
                                MediaEntry(
                                    id = o.optString("stream_id"),
                                    name = o.optString("name", "Canal"),
                                    icon = o.optString("stream_icon", ""),
                                    category = o.optString("category_name", ""),
                                    type = "live"
                                )
                            )
                        }
                        "movie" -> {
                            entries.add(
                                MediaEntry(
                                    id = o.optString("stream_id"),
                                    name = o.optString("name", "Película"),
                                    icon = o.optString("stream_icon", ""),
                                    category = "",
                                    type = "movie",
                                    containerExt = o.optString("container_extension", "mp4").ifBlank { "mp4" },
                                    directUrl = o.optString("direct_source", ""),
                                    plot = o.optString("plot", ""),
                                    year = o.optString("year", "")
                                )
                            )
                        }
                        "series" -> {
                            entries.add(
                                MediaEntry(
                                    id = o.optString("series_id"),
                                    name = o.optString("name", "Serie"),
                                    icon = o.optString("cover", ""),
                                    category = "",
                                    type = "series",
                                    containerExt = "mp4",
                                    directUrl = "",
                                    plot = o.optString("plot", ""),
                                    year = o.optString("year", "")
                                )
                            )
                        }
                    }
                }

                runOnUiThread {
                    if (reqId != catalogRequestId) return@runOnUiThread
                    allEntries.clear()
                    allEntries.addAll(entries)
                    applyCatalogFilter()
                    val msg = when (currentSection) {
                        "live" -> "${entries.size} canales"
                        "movie" -> "${entries.size} películas"
                        else -> "${entries.size} series"
                    }
                    catalogCount?.text = msg
                    showMessage(catalogMessage, "✅ Contenido cargado.", green)
                    gridView?.postDelayed({
                        gridView?.requestFocus()
                        gridView?.setSelection(0)
                    }, 150)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (reqId != catalogRequestId) return@runOnUiThread
                    showMessage(catalogMessage, "❌ Error al cargar: ${e.message}", pink)
                }
            }
        }
    }

    private fun applyCatalogFilter() {
        val query = searchInput?.text?.toString()?.trim()?.lowercase().orEmpty()
        visibleEntries.clear()
        val source = if (currentSection == "favorites") {
            favoritesMap.values.filter {
                if (query.isEmpty()) true else it.name.lowercase().contains(query)
            }
        } else {
            allEntries.filter {
                if (query.isEmpty()) true else it.name.lowercase().contains(query)
            }
        }
        visibleEntries.addAll(source)
        if (currentSection != "favorites") {
            catalogCount?.text = "${visibleEntries.size}"
        } else {
            catalogCount?.text = "${visibleEntries.size} favoritos"
        }
        catalogAdapter?.notifyDataSetChanged()
    }

    private fun loadFavoritesSection() {
        categoryRow?.visibility = View.GONE
        catalogTitle?.text = "💖 FAVORITOS"
        showMessage(catalogMessage, "💖 Tus favoritos guardados.", green)
        applyCatalogFilter()
        gridView?.postDelayed({
            gridView?.requestFocus()
            gridView?.setSelection(0)
        }, 150)
    }

    private fun handleItemClick(item: MediaEntry, position: Int) {
        val profile = activeProfile ?: return
        when (item.type) {
            "live" -> {
                liveZapList = visibleEntries.toList()
                liveZapIndex = position
                val primary = buildLiveUrl(profile, item.id, "m3u8")
                val fallback = buildLiveUrl(profile, item.id, "ts")
                playMedia(primary, item.name, fallback)
            }
            "movie" -> showMovieDetailDialog(item)
            "series" -> openSeriesDetail(item)
        }
    }

    private fun showMovieDetailDialog(item: MediaEntry) {
        closeMovieDialog()

        val fullOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }

        val dialog = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(panelDark, pink, 1, 12)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
                leftMargin = dp(16)
                rightMargin = dp(16)
            }
        }

        dialog.addView(TextView(this).apply {
            text = "🎬 ${item.name}"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        })

        dialog.addView(TextView(this).apply {
            text = item.plot.ifBlank { "Sin descripción disponible." }
            setTextColor(textGray)
            textSize = 13f
            setPadding(0, 0, 0, dp(12))
        })

        val existingContinue = getContinueByKey("movie:${item.id}")

        val playBtn = makeNeonButton("▶️ REPRODUCIR", Color.parseColor("#7AC70C"), green, Color.parseColor("#06120A"), 14f).apply {
            setOnClickListener {
                closeMovieDialog()
                val profile = activeProfile ?: return@setOnClickListener
                val url = buildMovieUrl(profile, item)
                val contItem = ContinueItem(
                    key = "movie:${item.id}",
                    type = "movie",
                    title = item.name,
                    positionMs = 0L,
                    durationMs = 0L,
                    movieId = item.id,
                    containerExt = item.containerExt
                )
                playMedia(url, item.name, null, contItem)
            }
        }

        val continueBtn = if (existingContinue != null) {
            makeNeonButton(
                "⏯️ CONTINUAR (${formatTime(existingContinue.positionMs)})",
                Color.parseColor("#1B77FF"),
                cyan,
                Color.WHITE,
                13f
            ).apply {
                setOnClickListener {
                    closeMovieDialog()
                    val profile = activeProfile ?: return@setOnClickListener
                    val url = buildMovieUrl(profile, item)
                    playMedia(url, item.name, null, existingContinue, existingContinue.positionMs)
                }
            }
        } else null

        val favBtn = makeNeonButton(
            if (isFavorite(item)) "💖 QUITAR FAVORITO" else "🤍 AGREGAR FAVORITO",
            Color.parseColor("#3A1A52"),
            pink,
            Color.WHITE,
            13f
        ).apply {
            setOnClickListener {
                toggleFavorite(item)
                text = if (isFavorite(item)) "💖 QUITAR FAVORITO" else "🤍 AGREGAR FAVORITO"
            }
        }

        val closeBtn = makeNeonButton("❌ CERRAR", Color.parseColor("#2A2A33"), gold, Color.WHITE, 12f).apply {
            setOnClickListener { closeMovieDialog() }
        }

        if (continueBtn != null) {
            dialog.addView(continueBtn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        dialog.addView(playBtn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        dialog.addView(favBtn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        dialog.addView(closeBtn, LinearLayout.LayoutParams(-1, -2))

        fullOverlay.addView(dialog)
        movieDialogView = fullOverlay
        rootFrame.addView(fullOverlay)
        if (continueBtn != null) continueBtn.requestFocus() else playBtn.requestFocus()
    }

    private fun closeMovieDialog() {
        movieDialogView?.let { rootFrame.removeView(it) }
        movieDialogView = null
    }

    // =====================================
    // SERIES: TEMPORADAS Y EPISODIOS
    // =====================================

    private fun openSeriesDetail(item: MediaEntry) {
        val profile = activeProfile ?: return
        showMessage(catalogMessage, "⏳ Cargando episodios de ${item.name}...", cyan)

        apiExecutor.execute {
            try {
                val body = httpGet(buildApiUrl(profile, mapOf(
                    "action" to "get_series_info",
                    "series_id" to item.id
                )))
                val json = JSONObject(body)
                val episodesObj = json.optJSONObject("episodes")
                val episodes = mutableListOf<EpisodeEntry>()

                if (episodesObj != null) {
                    val seasonKeys = episodesObj.keys()
                    while (seasonKeys.hasNext()) {
                        val season = seasonKeys.next()
                        val arr = episodesObj.optJSONArray(season) ?: continue
                        for (i in 0 until arr.length()) {
                            val ep = arr.getJSONObject(i)
                            val info = ep.optJSONObject("info")
                            episodes.add(
                                EpisodeEntry(
                                    id = ep.optString("id"),
                                    title = ep.optString("title", "Episodio ${i + 1}"),
                                    season = season,
                                    episodeNum = ep.optString("episode_num", "${i + 1}"),
                                    containerExt = ep.optString("container_extension", "mp4").ifBlank { "mp4" },
                                    duration = info?.optString("duration", "") ?: "",
                                    image = info?.optString("movie_image", "") ?: ""
                                )
                            )
                        }
                    }
                }

                runOnUiThread {
                    if (episodes.isEmpty()) {
                        showMessage(catalogMessage, "📭 Esta serie no tiene episodios.", gold)
                        return@runOnUiThread
                    }
                    showSeriesEpisodesScreen(item, episodes)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    showMessage(catalogMessage, "❌ Error al cargar serie: ${e.message}", pink)
                }
            }
        }
    }

    private fun showSeriesEpisodesScreen(series: MediaEntry, episodes: List<EpisodeEntry>) {
        currentRoute = "series_detail"
        currentScreen = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgDark)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val backBtn = makeNeonButton("← VOLVER A SERIES", Color.parseColor("#25252E"), gold, Color.WHITE, 11f).apply {
            setOnClickListener { openSection("series") }
        }
        root.addView(backBtn, LinearLayout.LayoutParams(-2, -2))

        root.addView(TextView(this).apply {
            text = "🎬 ${series.name}"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cyan)
            setPadding(0, dp(10), 0, dp(6))
        })

        if (series.plot.isNotBlank()) {
            root.addView(TextView(this).apply {
                text = series.plot
                setTextColor(textGray)
                textSize = 12f
                setPadding(0, 0, 0, dp(8))
            })
        }

        val seasonRowScroll = HorizontalScrollView(this)
        val seasonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        seasonRowScroll.addView(seasonRow)
        root.addView(seasonRowScroll, LinearLayout.LayoutParams(-1, -2))

        val epListView = ListView(this).apply {
            divider = ColorDrawable(Color.parseColor("#2A1A40"))
            dividerHeight = dp(1)
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            selector = ColorDrawable(Color.TRANSPARENT)
        }
        root.addView(epListView, LinearLayout.LayoutParams(-1, 0, 1f))

        val seasons = episodes.map { it.season }.distinct()
        var currentSeasonKey = seasons.firstOrNull() ?: ""
        var currentEps: List<EpisodeEntry> = emptyList()

        epListView.setOnItemClickListener { _, _, position, _ ->
            val ep = currentEps.getOrNull(position) ?: return@setOnItemClickListener
            val profile = activeProfile ?: return@setOnItemClickListener
            val url = buildSeriesEpisodeUrl(profile, ep)
            val title = "${series.name} - ${ep.title}"
            val existing = getContinueByKey("series_ep:${ep.id}")
            val contItem = existing ?: ContinueItem(
                key = "series_ep:${ep.id}",
                type = "series_ep",
                title = title,
                positionMs = 0L,
                durationMs = 0L,
                seriesId = series.id,
                episodeId = ep.id,
                episodeTitle = ep.title,
                season = ep.season,
                containerExt = ep.containerExt
            )
            playMedia(url, title, null, contItem, existing?.positionMs ?: 0L)
        }

        fun renderEpisodes() {
            currentEps = episodes.filter { it.season == currentSeasonKey }
            epListView.adapter = object : BaseAdapter() {
                override fun getCount(): Int = currentEps.size
                override fun getItem(position: Int): Any = currentEps[position]
                override fun getItemId(position: Int): Long = position.toLong()

                override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                    val row = convertView as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                        background = makeFocusableBg(Color.parseColor("#16102A"), Color.parseColor("#2A2040"), cyan)
                        isFocusable = false
                        layoutParams = AbsListView.LayoutParams(-1, -2)

                        val titleTv = TextView(this@MainActivity).apply {
                            setTextColor(Color.WHITE)
                            textSize = 14f
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        }
                        val playTv = TextView(this@MainActivity).apply {
                            text = "▶️"
                            textSize = 20f
                            setPadding(dp(10), 0, dp(4), 0)
                        }
                        addView(titleTv)
                        addView(playTv)
                    }

                    val ep = currentEps[position]
                    val titleTv = row.getChildAt(0) as TextView
                    val playTv = row.getChildAt(1) as TextView
                    val existing = getContinueByKey("series_ep:${ep.id}")
                    if (existing != null && existing.positionMs > 5000) {
                        titleTv.text = "Ep ${ep.episodeNum} · ${ep.title}\n▶ Continuar (${formatTime(existing.positionMs)})"
                        playTv.text = "⏯️"
                    } else {
                        titleTv.text = "Ep ${ep.episodeNum} · ${ep.title}"
                        playTv.text = "▶️"
                    }
                    return row
                }
            }
            epListView.postDelayed({
                epListView.requestFocus()
                epListView.setSelection(0)
            }, 150)
        }

        fun renderSeasons() {
            seasonRow.removeAllViews()
            seasons.forEach { s ->
                val active = s == currentSeasonKey
                val chip = Button(this).apply {
                    text = "Temporada $s"
                    isAllCaps = false
                    setTextColor(if (active) Color.BLACK else Color.WHITE)
                    background = if (active) makeRoundedBg(gold, gold, 1, 18)
                    else makeFocusableBg(chipBg, purple, cyan)
                    isFocusable = true
                    setOnClickListener {
                        currentSeasonKey = s
                        renderSeasons()
                    }
                }
                seasonRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            renderEpisodes()
        }

        renderSeasons()

        currentScreen.addView(root, FrameLayout.LayoutParams(-1, -1))
        rootFrame.removeAllViews()
        rootFrame.addView(currentScreen)
    }

    // =====================================
    // ADAPTADOR DE GRILLA
    // =====================================

    private inner class CatalogAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleEntries.size
        override fun getItem(position: Int): Any = visibleEntries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val card: LinearLayout
            val img: ImageView
            val title: TextView
            val fav: TextView

            if (convertView == null) {
                card = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = makeFocusableBg(Color.parseColor("#141422"), Color.parseColor("#26263A"), cyan)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    layoutParams = AbsListView.LayoutParams(-1, -2)
                }

                img = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(Color.parseColor("#0A0016"))
                    layoutParams = LinearLayout.LayoutParams(-1, dp(82))
                }

                title = TextView(this@MainActivity).apply {
                    setTextColor(Color.WHITE)
                    textSize = 11f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setPadding(0, dp(6), 0, 0)
                }

                fav = TextView(this@MainActivity).apply {
                    textSize = 12f
                    setTextColor(pink)
                }

                val titleRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                titleRow.addView(fav, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(2) })
                titleRow.addView(title, LinearLayout.LayoutParams(0, -2, 1f))

                card.addView(img)
                card.addView(titleRow, LinearLayout.LayoutParams(-1, -2))
                card.tag = Triple(img, title, fav)
            } else {
                card = convertView as LinearLayout
                val (i, t, f) = card.tag as Triple<ImageView, TextView, TextView>
                img = i; title = t; fav = f
            }

            val item = visibleEntries[position]
            title.text = item.name
            val isFav = isFavorite(item)
            fav.text = if (isFav) "♥" else "♡"
            fav.setTextColor(if (isFav) pink else Color.parseColor("#556677"))

            img.setImageDrawable(null)
            img.setTag(item.icon)
            if (item.icon.isNotBlank()) {
                loadImageAsync(item.icon, img)
            } else {
                img.setImageResource(android.R.drawable.ic_menu_slideshow)
            }

            fav.setOnClickListener {
                toggleFavorite(item)
                catalogAdapter?.notifyDataSetChanged()
            }

            return card
        }
    }

    private fun loadImageAsync(url: String, imageView: ImageView) {
        val cached = memoryCache.get(url)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        imageView.setImageResource(android.R.drawable.ic_menu_gallery)
        imageExecutor.execute {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
                }
                val bitmap = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                if (bitmap != null) {
                    memoryCache.put(url, bitmap)
                    runOnUiThread {
                        if (imageView.tag == url) imageView.setImageBitmap(bitmap)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    // =====================================
    // FAVORITOS
    // =====================================

    private fun favKey(item: MediaEntry): String = "${item.type}:${item.id}"

    private fun isFavorite(item: MediaEntry): Boolean = favoritesMap.containsKey(favKey(item))

    private fun toggleFavorite(item: MediaEntry) {
        val k = favKey(item)
        if (favoritesMap.containsKey(k)) {
            favoritesMap.remove(k)
        } else {
            favoritesMap[k] = item
        }
        saveFavorites()
    }

    private fun loadFavorites() {
        favoritesMap.clear()
        val raw = prefs.getString("favorites_json", "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val e = MediaEntry(
                    o.optString("id"),
                    o.optString("name"),
                    o.optString("icon"),
                    o.optString("category"),
                    o.optString("type"),
                    o.optString("containerExt", "mp4"),
                    o.optString("directUrl", ""),
                    o.optString("plot", ""),
                    o.optString("year", "")
                )
                favoritesMap[favKey(e)] = e
            }
        } catch (_: Exception) {}
    }

    private fun saveFavorites() {
        val arr = JSONArray()
        favoritesMap.values.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("name", e.name)
                put("icon", e.icon)
                put("category", e.category)
                put("type", e.type)
                put("containerExt", e.containerExt)
                put("directUrl", e.directUrl)
                put("plot", e.plot)
                put("year", e.year)
            })
        }
        prefs.edit().putString("favorites_json", arr.toString()).apply()
    }

    // =====================================
    // URLS XTREAM
    // =====================================

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun buildApiUrl(profile: Profile, extra: Map<String, String>): String {
        val base = "${profile.server.trimEnd('/')}/player_api.php?username=${enc(profile.username)}&password=${enc(profile.password)}"
        val sb = StringBuilder(base)
        extra.forEach { (k, v) ->
            sb.append("&").append(enc(k)).append("=").append(enc(v))
        }
        return sb.toString()
    }

    private fun buildLiveUrl(profile: Profile, streamId: String, ext: String = "m3u8"): String {
        return "${profile.server.trimEnd('/')}/live/${enc(profile.username)}/${enc(profile.password)}/${enc(streamId)}.$ext"
    }

    private fun buildMovieUrl(profile: Profile, item: MediaEntry): String {
        if (item.directUrl.isNotBlank()) return item.directUrl
        val ext = item.containerExt.ifBlank { "mp4" }
        return "${profile.server.trimEnd('/')}/movie/${enc(profile.username)}/${enc(profile.password)}/${enc(item.id)}.$ext"
    }

    private fun buildSeriesEpisodeUrl(profile: Profile, ep: EpisodeEntry): String {
        val ext = ep.containerExt.ifBlank { "mp4" }
        return "${profile.server.trimEnd('/')}/series/${enc(profile.username)}/${enc(profile.password)}/${enc(ep.id)}.$ext"
    }

    // =====================================
    // HTTP GET
    // =====================================

    private fun httpGet(initialUrl: String): String {
        var currentUrl = URL(initialUrl)
        var redirects = 0

        while (true) {
            val conn = currentUrl.openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 25000
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.connect()

            val code = conn.responseCode
            if (code in 300..399 && redirects < 5) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw Exception("Redirección inválida")
                currentUrl = URL(currentUrl, loc)
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw Exception("HTTP $code")
            }

            val input = if ("gzip".equals(conn.contentEncoding, true)) {
                GZIPInputStream(conn.inputStream)
            } else {
                conn.inputStream
            }

            val text = input.bufferedReader(Charsets.UTF_8).use(BufferedReader::readText)
            conn.disconnect()
            return text
        }
    }

    // =====================================
    // REPRODUCTOR EXOPLAYER
    // =====================================

    private fun ensurePlayer() {
        if (exoPlayer != null) return

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()

        exoPlayer?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> playerStatusView?.text = "⏳ Cargando..."
                    Player.STATE_READY -> {
                        playerStatusView?.text = "▶ Reproduciendo"
                        showPlayerTopBarTemporarily()
                    }
                    Player.STATE_ENDED -> {
                        playerStatusView?.text = "⏹ Finalizado"
                        currentContinueItem?.let { removeContinueByKey(it.key) }
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (playerOverlay != null) {
                    playerStatusView?.text = if (isPlaying) "▶ Reproduciendo" else "⏸ Pausado"
                    if (!isPlaying) saveCurrentPosition()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!triedAlternativeStream) {
                    triedAlternativeStream = true
                    val alt = fallbackPlayUrl?.takeIf { it.isNotBlank() } ?: run {
                        when {
                            currentPlayUrl.endsWith(".m3u8") -> currentPlayUrl.dropLast(5) + ".ts"
                            currentPlayUrl.endsWith(".ts") -> currentPlayUrl.dropLast(3) + ".m3u8"
                            else -> ""
                        }
                    }
                    if (alt.isNotEmpty() && alt != currentPlayUrl) {
                        currentPlayUrl = alt
                        playerStatusView?.text = "🔄 Reintentando..."
                        exoPlayer?.stop()
                        exoPlayer?.clearMediaItems()
                        exoPlayer?.setMediaItem(MediaItem.fromUri(alt))
                        exoPlayer?.prepare()
                        exoPlayer?.play()
                        return
                    }
                }
                playerStatusView?.text = "❌ No se pudo reproducir"
                showPlayerTopBarTemporarily()
            }
        })
    }

    private fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) {
            p.pause()
            saveCurrentPosition()
            showSeekInfo("⏸ Pausa")
        } else {
            p.play()
            showSeekInfo("▶ Reproduciendo")
        }
        showPlayerTopBarTemporarily()
    }

    private fun showPlayerTopBarTemporarily() {
        val bar = playerTopBarView ?: return
        bar.visibility = View.VISIBLE
        topBarHideRunnable?.let { bar.removeCallbacks(it) }
        val r = Runnable {
            if (playerOverlay != null) {
                playerTopBarView?.visibility = View.GONE
            }
        }
        topBarHideRunnable = r
        bar.postDelayed(r, 5000)
    }

    private fun hidePlayerTopBar() {
        topBarHideRunnable?.let { playerTopBarView?.removeCallbacks(it) }
        topBarHideRunnable = null
        playerTopBarView?.visibility = View.GONE
    }

    private fun showSeekInfo(text: String) {
        val view = playerSeekInfoView ?: return
        view.text = text
        view.visibility = View.VISIBLE
        seekInfoHideRunnable?.let { view.removeCallbacks(it) }
        val r = Runnable {
            playerSeekInfoView?.visibility = View.GONE
        }
        seekInfoHideRunnable = r
        view.postDelayed(r, 2000)
    }

    private fun hideSeekInfo() {
        seekInfoHideRunnable?.let { playerSeekInfoView?.removeCallbacks(it) }
        seekInfoHideRunnable = null
        playerSeekInfoView?.visibility = View.GONE
    }

    private fun doSeek(deltaMs: Long) {
        val player = exoPlayer ?: return
        val dur = if (player.duration > 0) player.duration else Long.MAX_VALUE
        val newPos = (player.currentPosition + deltaMs).coerceIn(0L, dur)
        player.seekTo(newPos)
        val sign = if (deltaMs >= 0) "+" else "-"
        val label = "$sign${kotlin.math.abs(deltaMs) / 1000}s  |  ${formatTime(newPos)} / ${formatTime(if (player.duration > 0) player.duration else 0L)}"
        showSeekInfo(label)
        showPlayerTopBarTemporarily()
        saveCurrentPosition()
    }

    // =====================================
    // ZAPPING TV EN VIVO
    // =====================================

    private fun zapLive(delta: Int) {
        if (liveZapList.isEmpty()) return
        val newIndex = liveZapIndex + delta
        if (newIndex !in liveZapList.indices) return
        liveZapIndex = newIndex
        val ch = liveZapList[newIndex]
        val profile = activeProfile ?: return
        val primary = buildLiveUrl(profile, ch.id, "m3u8")
        val fallback = buildLiveUrl(profile, ch.id, "ts")

        currentPlayUrl = primary
        fallbackPlayUrl = fallback
        triedAlternativeStream = false
        currentContinueItem = null

        playerTitleView?.text = "📺 ${ch.name}"
        playerStatusView?.text = "⏳ Cargando..."
        showSeekInfo("📺 ${ch.name}")
        showPlayerTopBarTemporarily()

        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        exoPlayer?.setMediaItem(MediaItem.fromUri(primary))
        exoPlayer?.prepare()
        exoPlayer?.play()
    }

    private fun startPeriodicPositionSave() {
        stopPeriodicPositionSave()
        val r = object : Runnable {
            override fun run() {
                saveCurrentPosition()
                mainHandler.postDelayed(this, 5000)
            }
        }
        savePositionRunnable = r
        mainHandler.postDelayed(r, 5000)
    }

    private fun stopPeriodicPositionSave() {
        savePositionRunnable?.let { mainHandler.removeCallbacks(it) }
        savePositionRunnable = null
    }

    private fun saveCurrentPosition() {
        val item = currentContinueItem ?: return
        val player = exoPlayer ?: return
        val pos = player.currentPosition
        val dur = player.duration.coerceAtLeast(0)
        if (pos > 5000 && (dur == 0L || pos < dur - 5000)) {
            upsertContinue(item.copy(positionMs = pos, durationMs = dur))
        }
    }

    private fun playMedia(
        url: String,
        title: String,
        fallbackUrl: String? = null,
        continueItem: ContinueItem? = null,
        startPositionMs: Long = 0L
    ) {
        closePlayerIfOpen()
        ensurePlayer()

        currentPlayUrl = url
        fallbackPlayUrl = fallbackUrl
        triedAlternativeStream = false
        currentContinueItem = continueItem

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }

        val pv = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 5000
            controllerHideOnTouch = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT)
            setBackgroundColor(Color.BLACK)
            player = exoPlayer
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP)
        }

        val backBtn = makeNeonButton("⬅️", Color.parseColor("#33000000"), cyan, Color.WHITE, 16f).apply {
            setOnClickListener { closePlayerIfOpen() }
        }

        val prevChBtn = makeNeonButton("⏮️", Color.parseColor("#33000000"), cyan, Color.WHITE, 14f).apply {
            setOnClickListener { zapLive(-1) }
        }

        val rewindBtn = makeNeonButton("⏪ 10s", Color.parseColor("#33000000"), cyan, Color.WHITE, 12f).apply {
            setOnClickListener { doSeek(-10000) }
        }

        val forwardBtn = makeNeonButton("10s ⏩", Color.parseColor("#33000000"), cyan, Color.WHITE, 12f).apply {
            setOnClickListener { doSeek(10000) }
        }

        val nextChBtn = makeNeonButton("⏭️", Color.parseColor("#33000000"), cyan, Color.WHITE, 14f).apply {
            setOnClickListener { zapLive(1) }
        }

        val playPauseBtn = makeNeonButton("⏯️", Color.parseColor("#33000000"), cyan, Color.WHITE, 14f).apply {
            setOnClickListener { togglePlayPause() }
        }

        playerTitleView = TextView(this).apply {
            text = "📺 $title"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }

        playerStatusView = TextView(this).apply {
            text = "⏳ Conectando..."
            setTextColor(green)
            textSize = 12f
            setPadding(0, 0, dp(8), 0)
        }

        val fullscreenBtn = makeNeonButton("⛶", Color.parseColor("#33000000"), cyan, Color.WHITE, 16f).apply {
            setOnClickListener { togglePlayerOrientation() }
        }

        val isLive = liveZapList.isNotEmpty() && liveZapIndex >= 0

        topBar.addView(backBtn)
        if (isLive) {
            topBar.addView(prevChBtn)
            topBar.addView(nextChBtn)
        } else {
            topBar.addView(rewindBtn)
            topBar.addView(forwardBtn)
        }
        topBar.addView(playPauseBtn)
        topBar.addView(playerTitleView)
        topBar.addView(playerStatusView)
        topBar.addView(fullscreenBtn)

        playerSeekInfoView = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#AA000000"))
            setPadding(dp(14), dp(6), dp(14), dp(6))
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(40)
            }
        }

        overlay.addView(pv)
        overlay.addView(topBar)
        overlay.addView(playerSeekInfoView)

        overlay.setOnTouchListener { _, _ ->
            showPlayerTopBarTemporarily()
            false
        }

        playerOverlay = overlay
        playerView = pv
        playerTopBarView = topBar
        rootFrame.addView(overlay)

        enterPlayerFullscreen()
        showPlayerTopBarTemporarily()

        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        exoPlayer?.setMediaItem(MediaItem.fromUri(url))
        if (startPositionMs > 0) {
            exoPlayer?.seekTo(startPositionMs)
        }
        exoPlayer?.prepare()
        exoPlayer?.play()

        startPeriodicPositionSave()

        pv.postDelayed({ pv.requestFocus() }, 100)
    }

    private fun closePlayerIfOpen() {
        if (playerOverlay == null) return
        saveCurrentPosition()
        stopPeriodicPositionSave()
        hidePlayerTopBar()
        hideSeekInfo()
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        playerView?.player = null
        rootFrame.removeView(playerOverlay)
        playerOverlay = null
        playerView = null
        playerTopBarView = null
        playerSeekInfoView = null
        currentContinueItem = null
        liveZapList = emptyList()
        liveZapIndex = -1
        exitPlayerFullscreen()
    }

    // =====================================
    // BOTÓN ATRÁS Y CONTROL REMOTO
    // =====================================

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (playerOverlay != null) {
                val isLiveMode = liveZapList.isNotEmpty() && liveZapIndex >= 0
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK -> {
                        togglePlayPause()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_STOP -> {
                        exoPlayer?.pause()
                        showPlayerTopBarTemporarily()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (isLiveMode) {
                            zapLive(-1)
                        } else {
                            doSeek(-10000)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (isLiveMode) {
                            zapLive(1)
                        } else {
                            doSeek(10000)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER -> {
                        togglePlayPause()
                        return true
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        showPlayerTopBarTemporarily()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (isLiveMode) {
                            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) zapLive(-1) else zapLive(1)
                        } else {
                            showPlayerTopBarTemporarily()
                        }
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (movieDialogView != null) {
            closeMovieDialog()
            return
        }
        if (playerOverlay != null) {
            closePlayerIfOpen()
            return
        }
        when (currentRoute) {
            "pin", "blocked" -> super.onBackPressed()
            "series_detail" -> openSection("series")
            "catalog" -> showHomeScreen()
            "home" -> showLoginScreen()
            else -> super.onBackPressed()
        }
    }

    override fun onPause() {
        saveCurrentPosition()
        super.onPause()
    }

    override fun onStop() {
        exoPlayer?.pause()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    override fun onDestroy() {
        closePlayerIfOpen()
        closeMovieDialog()
        exoPlayer?.release()
        exoPlayer = null
        apiExecutor.shutdownNow()
        imageExecutor.shutdownNow()
        super.onDestroy()
    }
}
