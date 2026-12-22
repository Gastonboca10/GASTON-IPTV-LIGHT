package com.gaston.iptv

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.content.Context
import android.text.TextWatcher
import android.text.Editable

import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

import java.net.URL
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture

data class Channel(
    val name: String,
    val url: String,
    val group: String
)

class MainActivity : Activity() {

    private var player: ExoPlayer? = null

    private lateinit var playerView: PlayerView
    private lateinit var urlInput: EditText
    private lateinit var channelList: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var loadButton: Button

    private val channels = mutableListOf<Channel>()
    private val favorites = mutableSetOf<String>()

    private val executor = Executors.newSingleThreadExecutor()

    private val watchdog: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor()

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

        favorites.addAll(
            prefs.getStringSet("favorites", emptySet())
                ?: emptySet()
        )

        createInterface()

        val saved = prefs.getString("playlist", "") ?: ""

        if (saved.isNotBlank()) {
            urlInput.setText(saved)
            loadPlaylist()
        }
    }

    private fun createInterface() {

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 10)
            setBackgroundColor(backgroundColor)
        }

        val title = TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "LIGHT PLAYER V2"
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
        }

        loadButton = Button(this).apply {
            text = "CARGAR LISTA IPTV"
            setOnClickListener {
                loadPlaylist()
            }
        }

        statusText = TextView(this).apply {
            text = "Listo para conectar"
            textSize = 12f
            setTextColor(green)
            gravity = Gravity.CENTER
        }

        progress = ProgressBar(this).apply {
            visibility = View.GONE
        }

        playerView = PlayerView(this).apply {
            useController = true
            setBackgroundColor(Color.BLACK)
        }

        searchInput = EditText(this).apply {
            hint = "🔎 Buscar canal..."
            setTextColor(white)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)

            addTextChangedListener(object : TextWatcher {

                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {
                    showChannels()
                }

                override fun afterTextChanged(s: Editable?) {}
            })
        }

        channelList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(channelList)
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(urlInput)
        root.addView(loadButton)
        root.addView(statusText)
        root.addView(progress)

        root.addView(
            playerView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                210
            )
        )

        root.addView(searchInput)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(root)
    }

    // =====================================
    // CARGAR LISTA IPTV
    // =====================================

    private fun loadPlaylist() {

        val playlist = urlInput.text.toString().trim()

        if (
            !playlist.startsWith("http://", true) &&
            !playlist.startsWith("https://", true)
        ) {
            toast("Ingresá una URL M3U válida")
            return
        }

        loadRequestId++

        val requestId = loadRequestId

        activeConnection?.disconnect()
        activeConnection = null

        prefs.edit()
            .putString("playlist", playlist)
            .apply()

        progress.visibility = View.VISIBLE
        loadButton.isEnabled = false

        statusText.text = "Conectando con servidor..."

        val connectionReference =
            java.util.concurrent.atomic.AtomicReference<HttpURLConnection>()

        var timeoutTask: ScheduledFuture<*>? = null

        executor.execute {

            var connection: HttpURLConnection? = null

            try {

                if (requestId != loadRequestId) {
                    return@execute
                }

                connection = URL(playlist)
                    .openConnection() as HttpURLConnection

                connectionReference.set(connection)
                activeConnection = connection

                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.useCaches = false
                connection.instanceFollowRedirects = true

                connection.setRequestProperty(
                    "User-Agent",
                    "VLC/3.0.20 LibVLC/3.0.20"
                )

                connection.setRequestProperty(
                    "Accept",
                    "*/*"
                )

                connection.setRequestProperty(
                    "Connection",
                    "close"
                )

                // TIEMPO MÁXIMO TOTAL: 45 SEGUNDOS

                timeoutTask = watchdog.schedule({

                    connectionReference.get()?.disconnect()

                }, 45, TimeUnit.SECONDS)

                connection.connect()

                val response = connection.responseCode

                if (response !in 200..299) {
                    throw Exception("Error HTTP: $response")
                }

                runOnUiThread {
                    if (requestId == loadRequestId) {
                        statusText.text = "Servidor conectado. Descargando..."
                    }
                }

                val result = mutableListOf<Channel>()

                var name = ""
                var group = "Otros"

                var totalBytes = 0L

                val maxBytes = 50L * 1024L * 1024L

                connection.inputStream.bufferedReader().use { reader ->

                    while (true) {

                        if (requestId != loadRequestId) {
                            throw InterruptedException()
                        }

                        val line = reader.readLine() ?: break

                        totalBytes += line.toByteArray().size + 1

                        if (totalBytes > maxBytes) {
                            throw Exception("Lista demasiado grande")
                        }

                        val text = line.trim()

                        if (text.startsWith("#EXTINF", true)) {

                            name = text.substringAfterLast(",")
                                .trim()
                                .ifEmpty { "Canal" }

                            group = Regex(
                                """group-title="([^"]*)""""
                            )
                                .find(text)
                                ?.groupValues
                                ?.get(1)
                                ?: "Otros"

                        } else if (
                            text.startsWith("http://", true) ||
                            text.startsWith("https://", true)
                        ) {

                            if (name.isNotEmpty()) {

                                result.add(
                                    Channel(name, text, group)
                                )

                                name = ""
                            }
                        }
                    }
                }

                if (requestId != loadRequestId) {
                    throw InterruptedException()
                }

                if (result.isEmpty()) {
                    throw Exception("El servidor no devolvió canales M3U")
                }

                runOnUiThread {

                    if (requestId != loadRequestId || isFinishing) {
                        return@runOnUiThread
                    }

                    channels.clear()
                    channels.addAll(result)

                    showChannels()

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true

                    statusText.text =
                        "${channels.size} canales encontrados"

                    toast("Lista cargada correctamente")
                }

            } catch (e: InterruptedException) {

                // Operación cancelada.

            } catch (e: Exception) {

                runOnUiThread {

                    if (requestId != loadRequestId || isFinishing) {
                        return@runOnUiThread
                    }

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true

                    statusText.text = "Error: ${e.message}"

                    toast(
                        e.message ?: "Error de conexión"
                    )
                }

            } finally {

                timeoutTask?.cancel(false)

                connection?.disconnect()

                if (activeConnection === connection) {
                    activeConnection = null
                }
            }
        }
    }

    // =====================================
    // MOSTRAR CANALES
    // =====================================

    private fun showChannels() {

        channelList.removeAllViews()

        val query = searchInput.text.toString().trim()

        val filtered = channels.filter {

            it.name.contains(query, true) ||
            it.group.contains(query, true)
        }

        filtered.forEach { channel ->

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 6, 8, 6)
            }

            val info = TextView(this).apply {

                text = "📺 ${channel.name}\n${channel.group}"

                textSize = 14f
                setTextColor(white)

                layoutParams =
                    LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )

                isFocusable = true

                setOnClickListener {
                    playChannel(channel.url)
                }
            }

            val favorite = Button(this).apply {

                text = if (
                    favorites.contains(channel.url)
                ) "♥" else "♡"

                setTextColor(green)

                setOnClickListener {

                    if (!favorites.add(channel.url)) {
                        favorites.remove(channel.url)
                    }

                    prefs.edit()
                        .putStringSet(
                            "favorites",
                            favorites.toSet()
                        )
                        .apply()

                    showChannels()
                }
            }

            row.addView(info)
            row.addView(favorite)

            channelList.addView(row)
        }

        if (filtered.isEmpty() && channels.isNotEmpty()) {

            val empty = TextView(this).apply {
                text = "No se encontraron canales"
                setTextColor(Color.LTGRAY)
                gravity = Gravity.CENTER
                setPadding(10, 25, 10, 25)
            }

            channelList.addView(empty)
        }
    }

    // =====================================
    // REPRODUCTOR EXOPLAYER
    // =====================================

    private fun playChannel(url: String) {

        try {

            if (player == null) {

                player = ExoPlayer.Builder(this).build()

                playerView.player = player

                player?.addListener(
                    object : Player.Listener {

                        override fun onPlaybackStateChanged(
                            playbackState: Int
                        ) {

                            when (playbackState) {

                                Player.STATE_BUFFERING -> {
                                    statusText.text = "Cargando canal..."
                                }

                                Player.STATE_READY -> {
                                    statusText.text = "Reproduciendo"
                                }

                                Player.STATE_ENDED -> {
                                    statusText.text = "Reproducción finalizada"
                                }
                            }
                        }

                        override fun onPlayerError(
                            error: PlaybackException
                        ) {
                            toast("Error al reproducir canal")
                        }
                    }
                )
            }

            player?.setMediaItem(
                MediaItem.fromUri(url)
            )

            player?.prepare()
            player?.play()

        } catch (e: Exception) {

            toast("Error al abrir canal")
        }
    }

    // =====================================
    // MENSAJES
    // =====================================

    private fun toast(message: String) {

        Toast.makeText(
            this,
            message,
            Toast.LENGTH_SHORT
        ).show()
    }

    // =====================================
    // CERRAR
    // =====================================

    override fun onDestroy() {

        loadRequestId++

        activeConnection?.disconnect()
        activeConnection = null

        watchdog.shutdownNow()
        executor.shutdownNow()

        playerView.player = null

        player?.release()
        player = null

        super.onDestroy()
    }
}
