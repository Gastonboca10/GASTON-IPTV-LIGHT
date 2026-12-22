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
            prefs.getStringSet("favorites", emptySet()) ?: emptySet()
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
        }

        loadButton = Button(this).apply {
            text = "CARGAR LISTA IPTV"
            setOnClickListener {
                loadPlaylist()
            }
        }

        statusText = TextView(this).apply {
            text = "Listo para conectar"
            textSize = 13f
            setTextColor(green)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 5)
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
                    s: CharSequence?, start: Int,
                    count: Int, after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?, start: Int,
                    before: Int, count: Int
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
    // DESCARGA PROGRESIVA
    // =====================================

    private fun loadPlaylist() {

        val playlist = urlInput.text.toString().trim()

        if (playlist.isEmpty()) {
            toast("Ingresá una URL M3U")
            return
        }

        if (
            !playlist.startsWith("http://", true) &&
            !playlist.startsWith("https://", true)
        ) {
            toast("URL incorrecta")
            return
        }

        loadRequestId++

        val requestId = loadRequestId

        activeConnection?.disconnect()
        activeConnection = null

        prefs.edit()
            .putString("playlist", playlist)
            .apply()

        channels.clear()
        channelList.removeAllViews()

        progress.visibility = View.VISIBLE
        loadButton.isEnabled = false

        statusText.text = "Conectando con servidor..."

        executor.execute {

            val result = mutableListOf<Channel>()

            var connection: HttpURLConnection? = null

            try {

                connection = URL(playlist)
                    .openConnection() as HttpURLConnection

                activeConnection = connection

                connection.connectTimeout = 15000
                connection.readTimeout = 25000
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
                    "Accept-Encoding",
                    "identity"
                )

                connection.connect()

                val response = connection.responseCode

                if (response !in 200..299) {
                    throw Exception("HTTP $response")
                }

                runOnUiThread {

                    if (requestId == loadRequestId) {
                        statusText.text =
                            "Servidor conectado. Descargando..."
                    }
                }

                var name = ""
                var group = "Otros"

                connection.inputStream
                    .bufferedReader()
                    .use { reader ->

                        while (true) {

                            if (requestId != loadRequestId) {
                                throw InterruptedException()
                            }

                            val line = reader.readLine() ?: break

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

                                    // Mostrar canales cada 25 entradas

                                    if (result.size % 25 == 0) {

                                        val batch = result
                                            .takeLast(25)
                                            .toList()

                                        runOnUiThread {

                                            if (requestId != loadRequestId) {
                                                return@runOnUiThread
                                            }

                                            channels.addAll(batch)

                                            appendChannels(batch)

                                            statusText.text =
                                                "Descargando... ${channels.size} canales"
                                        }
                                    }
                                }
                            }
                        }
                    }

                // Mostrar los canales restantes

                val remaining = result
                    .drop((result.size / 25) * 25)

                runOnUiThread {

                    if (requestId != loadRequestId) {
                        return@runOnUiThread
                    }

                    channels.addAll(remaining)

                    appendChannels(remaining)

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true

                    statusText.text =
                        "${channels.size} canales cargados"

                    if (channels.isEmpty()) {
                        statusText.text = "La lista no contiene canales"
                    } else {
                        toast("¡Lista cargada correctamente!")
                    }
                }

            } catch (e: InterruptedException) {

                // Descarga cancelada.

            } catch (e: Exception) {

                runOnUiThread {

                    if (requestId != loadRequestId) {
                        return@runOnUiThread
                    }

                    progress.visibility = View.GONE
                    loadButton.isEnabled = true

                    if (channels.isNotEmpty()) {

                        statusText.text =
                            "${channels.size} canales cargados. Conexión interrumpida."

                    } else {

                        statusText.text =
                            "Error: ${e.message ?: "Conexión fallida"}"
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

    // =====================================
    // AGREGAR CANALES PROGRESIVAMENTE
    // =====================================

    private fun appendChannels(batch: List<Channel>) {

        if (searchInput.text.isNotEmpty()) {
            showChannels()
            return
        }

        batch.forEach { channel ->
            addChannelRow(channel)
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
            addChannelRow(channel)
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

    private fun addChannelRow(channel: Channel) {

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 6, 8, 6)
        }

        val info = TextView(this).apply {

            text = "📺 ${channel.name}\n${channel.group}"
            textSize = 14f
            setTextColor(white)

            layoutParams = LinearLayout.LayoutParams(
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

            text = if (favorites.contains(channel.url)) "♥" else "♡"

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

    // =====================================
    // REPRODUCTOR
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
                            statusText.text = "Error de reproducción"
                            toast("No se pudo reproducir este canal")
                        }
                    }
                )
            }

            player?.setMediaItem(MediaItem.fromUri(url))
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
    // CERRAR APLICACIÓN
    // =====================================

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

        super.onDestroy()
    }
}
