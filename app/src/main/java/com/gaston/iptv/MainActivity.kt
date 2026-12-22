package com.gaston.iptv

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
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
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

data class Channel(
    val name: String,
    val url: String,
    val group: String
)

class MainActivity : Activity() {

    private var player: ExoPlayer? = null
    private var currentChannel: Channel? = null
    private var triedFallback = false
    private var isFullscreen = false

    private lateinit var root: LinearLayout
    private lateinit var topPanel: LinearLayout
    private lateinit var bottomPanel: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var urlInput: EditText
    private lateinit var loadButton: Button
    private lateinit var fullscreenButton: Button
    private lateinit var searchInput: EditText
    private lateinit var listView: ListView
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var adapter: ChannelAdapter

    private var normalPlayerHeight = 0

    private val allChannels = mutableListOf<Channel>()
    private val visibleChannels = mutableListOf<Channel>()
    private val favorites = mutableSetOf<String>()

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    @Volatile
    private var loadRequestId = 0

    private val prefs by lazy {
        getSharedPreferences("gaston_iptv", Context.MODE_PRIVATE)
    }

    private val backgroundColor = Color.rgb(13, 16, 25)
    private val green = Color.rgb(40, 230, 130)
    private val white = Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = backgroundColor
        window.navigationBarColor = Color.BLACK

        favorites.addAll(prefs.getStringSet("favorites", emptySet()) ?: emptySet())

        createInterface()

        val saved = prefs.getString("playlist", "") ?: ""
        if (saved.isNotBlank()) {
            urlInput.setText(saved)
            loadPlaylist()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun createInterface() {
        val dm = resources.displayMetrics
        val screenHeightDp = dm.heightPixels / dm.density
        normalPlayerHeight = dp(if (screenHeightDp < 500f) 150 else 210)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            setBackgroundColor(backgroundColor)
        }

        // ---- PANEL SUPERIOR ----
        topPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val title = TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "LIGHT PLAYER V3"
            textSize = 11f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }

        urlInput = EditText(this).apply {
            hint = "Pegá tu URL M3U"
            setTextColor(white)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)
            setText(prefs.getString("playlist", ""))
            isFocusable = true
        }

        loadButton = Button(this).apply {
            text = "CARGAR LISTA IPTV"
            isFocusable = true
            setOnClickListener { loadPlaylist() }
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }

        statusText = TextView(this).apply {
            text = "Listo para conectar"
            textSize = 13f
            setTextColor(green)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        fullscreenButton = Button(this).apply {
            text = "⛶ Pantalla completa"
            textSize = 10f
            isAllCaps = false
            isFocusable = true
            setOnClickListener { toggleFullscreen() }
        }

        statusRow.addView(statusText)
        statusRow.addView(fullscreenButton)

        progress = ProgressBar(this).apply {
            visibility = View.GONE
        }

        topPanel.addView(title)
        topPanel.addView(subtitle)
        topPanel.addView(urlInput)
        topPanel.addView(loadButton)
        topPanel.addView(statusRow)
        topPanel.addView(progress)

        // ---- REPRODUCTOR ----
        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setKeepContentOnPlayerReset(true)
            setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT)
            setBackgroundColor(Color.BLACK)
            // En TV el foco queda en la lista para cambiar canales con el D-pad
            isFocusable = false
        }

        // ---- PANEL INFERIOR ----
        bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        searchInput = EditText(this).apply {
            hint = "🔎 Buscar canal..."
            setTextColor(white)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)
            isFocusable = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyFilter()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        adapter = ChannelAdapter()

        listView = ListView(this).apply {
            adapter = this@MainActivity.adapter
            divider = ColorDrawable(Color.parseColor("#223322"))
            dividerHeight = dp(1)
            selector = createRowSelector()
            isFocusable = true
            isFocusableInTouchMode = true
            setOnItemClickListener { _, _, position, _ ->
                val ch = adapter.getItem(position) as Channel
                playChannel(ch)
            }
            setOnItemLongClickListener { _, _, position, _ ->
                toggleFavorite(adapter.getItem(position) as Channel)
                true
            }
        }

        bottomPanel.addView(searchInput)
        bottomPanel.addView(
            listView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        root.addView(topPanel)
        root.addView(
            playerView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, normalPlayerHeight)
        )
        root.addView(bottomPanel)

        setContentView(root)
    }

    private fun createRowSelector(): StateListDrawable {
        val focused = GradientDrawable().apply {
            setColor(Color.parseColor("#173324"))
            setStroke(dp(2), green)
            cornerRadius = dp(8).toFloat()
        }
        val pressed = GradientDrawable().apply {
            setColor(Color.parseColor("#1F3D2E"))
            setStroke(dp(2), green)
            cornerRadius = dp(8).toFloat()
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_selected), focused)
        }
    }

    // =====================================
    // DESCARGA PROGRESIVA SIN DUPLICAR MEMORIA
    // =====================================

    private fun loadPlaylist() {
        val playlist = urlInput.text.toString().trim()

        if (playlist.isEmpty()) {
            toast("Ingresá una URL M3U")
            return
        }

        if (!playlist.startsWith("http://", true) &&
            !playlist.startsWith("https://", true)
        ) {
            toast("URL incorrecta")
            return
        }

        loadRequestId++
        val requestId = loadRequestId

        activeConnection?.disconnect()
        activeConnection = null

        prefs.edit().putString("playlist", playlist).apply()

        allChannels.clear()
        visibleChannels.clear()
        adapter.notifyDataSetChanged()

        progress.visibility = View.VISIBLE
        loadButton.isEnabled = false
        statusText.text = "Conectando con servidor..."

        executor.execute {
            val batch = ArrayList<Channel>(50)
            var connection: HttpURLConnection? = null

            fun flushBatch() {
                if (batch.isEmpty()) return
                val copy = ArrayList(batch)
                batch.clear()
                runOnUiThread {
                    if (requestId != loadRequestId) return@runOnUiThread
                    allChannels.addAll(copy)
                    appendToVisible(copy)
                    adapter.notifyDataSetChanged()
                    statusText.text = "Descargando... ${allChannels.size} canales"
                }
            }

            try {
                connection = openConnectionFollowingRedirects(playlist, requestId)
                val response = connection.responseCode

                if (response !in 200..299) {
                    throw Exception("HTTP $response")
                }

                runOnUiThread {
                    if (requestId == loadRequestId) {
                        statusText.text = "Servidor conectado. Descargando..."
                    }
                }

                val encoding = connection.contentEncoding
                val input = if ("gzip".equals(encoding, ignoreCase = true)) {
                    GZIPInputStream(connection.inputStream)
                } else {
                    connection.inputStream
                }

                var name = ""
                var currentGroup = "Otros"
                val groupRegex = Regex("group-title=\"([^\"]*)\"")

                input.bufferedReader(Charsets.UTF_8).use { reader ->
                    var firstLine = true

                    while (true) {
                        if (requestId != loadRequestId) throw InterruptedException()

                        val raw = reader.readLine() ?: break
                        var text = raw.trim()
                        if (firstLine) {
                            firstLine = false
                            if (text.startsWith("\uFEFF")) text = text.substring(1).trim()
                        }
                        if (text.isEmpty()) continue

                        if (text.startsWith("#EXTGRP:", true)) {
                            currentGroup = text.substringAfter(":").trim().ifEmpty { "Otros" }
                        } else if (text.startsWith("#EXTINF", true)) {
                            name = text.substringAfterLast(",").trim().ifEmpty { "Canal" }
                            val g = groupRegex.find(text)?.groupValues?.get(1)?.trim()
                            if (!g.isNullOrEmpty()) currentGroup = g
                        } else if (text.startsWith("http://", true) ||
                            text.startsWith("https://", true)
                        ) {
                            if (name.isNotEmpty()) {
                                batch.add(Channel(name, text, currentGroup))
                                name = ""
                                if (batch.size >= 50) flushBatch()
                            }
                        }
                    }
                }

                flushBatch()

                runOnUiThread {
                    if (requestId != loadRequestId) return@runOnUiThread

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true
                    statusText.text = "${allChannels.size} canales cargados"

                    if (allChannels.isEmpty()) {
                        statusText.text = "La lista no contiene canales"
                    } else {
                        toast("¡Lista cargada correctamente!")
                        if (!isFullscreen) listView.requestFocus()
                    }
                }

            } catch (e: InterruptedException) {
                // Descarga cancelada
            } catch (e: Exception) {
                runOnUiThread {
                    if (requestId != loadRequestId) return@runOnUiThread

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true

                    if (allChannels.isNotEmpty()) {
                        statusText.text =
                            "${allChannels.size} canales cargados. Conexión interrumpida."
                    } else {
                        statusText.text = "Error: ${e.message ?: "Conexión fallida"}"
                    }
                }
            } finally {
                connection?.disconnect()
                if (activeConnection === connection) {
                    activeConnection = null
                }
            }
        }
    }

    private fun openConnectionFollowingRedirects(
        initialUrl: String,
        requestId: Int
    ): HttpURLConnection {
        var currentUrl = URL(initialUrl)
        var redirects = 0

        while (true) {
            if (requestId != loadRequestId) throw InterruptedException()

            val conn = currentUrl.openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 25000
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "identity")

            activeConnection = conn
            conn.connect()

            val code = conn.responseCode

            if (code in 300..399 && redirects < 5) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (activeConnection === conn) activeConnection = null

                if (location.isNullOrBlank()) {
                    throw Exception("Redirección sin Location")
                }
                currentUrl = URL(currentUrl, location)
                redirects++
                continue
            }

            return conn
        }
    }

    private fun appendToVisible(batch: List<Channel>) {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            visibleChannels.addAll(batch)
        } else {
            batch.forEach {
                if (it.name.contains(query, true) || it.group.contains(query, true)) {
                    visibleChannels.add(it)
                }
            }
        }
    }

    private fun applyFilter() {
        val query = searchInput.text.toString().trim()
        visibleChannels.clear()

        if (query.isEmpty()) {
            visibleChannels.addAll(allChannels)
        } else {
            visibleChannels.addAll(
                allChannels.filter {
                    it.name.contains(query, true) || it.group.contains(query, true)
                }
            )
        }

        adapter.notifyDataSetChanged()
    }

    // =====================================
    // ADAPTADOR RECICLADO (SOPORTA 5000+ CANALES)
    // =====================================

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleChannels.size
        override fun getItem(position: Int): Any = visibleChannels[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view: View
            val holder: ViewHolder

            if (convertView == null) {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }

                val info = TextView(this@MainActivity).apply {
                    setTextColor(white)
                    textSize = 14f
                    setLineSpacing(0f, 1.15f)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                    isFocusable = false
                }

                val fav = TextView(this@MainActivity).apply {
                    textSize = 22f
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
                    isFocusable = false
                }

                row.addView(info)
                row.addView(fav)

                view = row
                holder = ViewHolder(info, fav)
                view.tag = holder
            } else {
                view = convertView
                holder = view.tag as ViewHolder
            }

            val channel = visibleChannels[position]
            holder.info.text = "📺 ${channel.name}\n${channel.group}"

            val isFav = favorites.contains(channel.url)
            holder.fav.text = if (isFav) "♥" else "♡"
            holder.fav.setTextColor(
                if (isFav) Color.rgb(255, 43, 214) else green
            )

            holder.fav.setOnClickListener {
                toggleFavorite(channel)
            }

            return view
        }

        private inner class ViewHolder(
            val info: TextView,
            val fav: TextView
        )
    }

    private fun toggleFavorite(channel: Channel) {
        val added = if (favorites.contains(channel.url)) {
            favorites.remove(channel.url)
            false
        } else {
            favorites.add(channel.url)
            true
        }

        prefs.edit().putStringSet("favorites", favorites.toSet()).apply()
        adapter.notifyDataSetChanged()
        toast(if (added) "♥ Agregado a favoritos" else "♡ Quitado de favoritos")
    }

    // =====================================
    // REPRODUCTOR EXOPLAYER CORREGIDO
    // =====================================

    private fun ensurePlayer() {
        if (player != null) return

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)

        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        playerView.player = player

        player?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (!isFullscreen) statusText.text = "Cargando canal..."
                    }
                    Player.STATE_READY -> {
                        if (!isFullscreen) {
                            statusText.text = "Reproduciendo: ${currentChannel?.name ?: ""}"
                        }
                    }
                    Player.STATE_ENDED -> {
                        if (!isFullscreen) statusText.text = "Reproducción finalizada"
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val ch = currentChannel

                if (!triedFallback && ch != null) {
                    val fallback = fallbackUrl(ch.url)
                    if (fallback != null && fallback != ch.url) {
                        triedFallback = true
                        if (!isFullscreen) statusText.text = "Reintentando formato alternativo..."
                        try {
                            player?.stop()
                            player?.clearMediaItems()
                            player?.setMediaItem(MediaItem.fromUri(fallback))
                            player?.prepare()
                            player?.play()
                            return
                        } catch (_: Exception) {
                        }
                    }
                }

                if (!isFullscreen) statusText.text = "Error de reproducción"
                toast("No se pudo reproducir este canal")
            }
        })
    }

    private fun fallbackUrl(url: String): String? {
        return when {
            url.endsWith(".ts", ignoreCase = true) -> url.dropLast(3) + ".m3u8"
            url.endsWith(".m3u8", ignoreCase = true) -> url.dropLast(5) + ".ts"
            !url.contains("?") && !url.substringAfterLast('/').contains('.') -> url + ".m3u8"
            else -> null
        }
    }

    private fun playChannel(channel: Channel) {
        try {
            ensurePlayer()
            currentChannel = channel
            triedFallback = false

            if (!isFullscreen) statusText.text = "Cargando: ${channel.name}"

            player?.stop()
            player?.clearMediaItems()
            player?.setMediaItem(MediaItem.fromUri(channel.url))
            player?.prepare()
            player?.play()

            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (e: Exception) {
            statusText.text = "Error al abrir canal"
            toast("Error al abrir canal")
        }
    }

    // =====================================
    // PANTALLA COMPLETA / TV / CONTROL REMOTO
    // =====================================

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen

        if (isFullscreen) {
            topPanel.visibility = View.GONE
            bottomPanel.visibility = View.GONE
            root.setPadding(0, 0, 0, 0)

            playerView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            hideSystemBars()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            toast("Pulsa Atrás para salir de pantalla completa")
        } else {
            topPanel.visibility = View.VISIBLE
            bottomPanel.visibility = View.VISIBLE
            root.setPadding(dp(16), dp(14), dp(16), dp(10))

            playerView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                normalPlayerHeight
            )

            showSystemBars()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (allChannels.isNotEmpty()) listView.requestFocus()
        }

        playerView.requestLayout()
    }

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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_HEADSETHOOK -> {
                    player?.let { if (it.isPlaying) it.pause() else it.play() }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_STOP -> {
                    player?.pause()
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    toggleFullscreen()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_SPACE -> {
                    if (isFullscreen) {
                        player?.let { if (it.isPlaying) it.pause() else it.play() }
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isFullscreen) {
            toggleFullscreen()
        } else {
            super.onBackPressed()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onStop() {
        player?.pause()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    override fun onDestroy() {
        loadRequestId++
        activeConnection?.disconnect()
        activeConnection = null

        if (::playerView.isInitialized) {
            playerView.player = null
        }

        player?.release()
        player = null

        executor.shutdownNow()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        super.onDestroy()
    }
}
