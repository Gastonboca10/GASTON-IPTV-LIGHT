package com.gaston.iptv

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.MediaItem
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

    private val channels = mutableListOf<Channel>()
    private val favorites = mutableSetOf<String>()

    private val executor = Executors.newSingleThreadExecutor()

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

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 18, 16, 12)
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
            text = "LIGHT PLAYER"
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

        val loadButton = Button(this).apply {
            text = "CARGAR LISTA IPTV"
            setOnClickListener {
                loadPlaylist()
            }
        }

        playerView = PlayerView(this).apply {
            useController = true
            player = null
        }

        playerView.setBackgroundColor(Color.BLACK)

        searchInput = EditText(this).apply {
            hint = "Buscar canal..."
            setTextColor(white)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)

            addTextChangedListener(object :
                android.text.TextWatcher {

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

                override fun afterTextChanged(
                    s: android.text.Editable?
                ) {}
            })
        }

        channelList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scroll = ScrollView(this).apply {
            addView(channelList)
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(urlInput)
        root.addView(loadButton)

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

        val saved = prefs.getString("playlist", "") ?: ""

        if (saved.isNotBlank()) {
            urlInput.setText(saved)
            loadPlaylist()
        }
    }

    private fun loadPlaylist() {

        val playlist = urlInput.text.toString().trim()

        if (playlist.isEmpty()) {
            toast("Ingresá una URL M3U")
            return
        }

        prefs.edit()
            .putString("playlist", playlist)
            .apply()

        toast("Cargando lista...")

        executor.execute {

            try {

                val connection =
                    URL(playlist).openConnection()
                        as HttpURLConnection

                connection.connectTimeout = 15000
                connection.readTimeout = 30000

                connection.setRequestProperty(
                    "User-Agent",
                    "GASTON IPTV"
                )

                connection.connect()

                val content = connection.inputStream
                    .bufferedReader()
                    .use { it.readText() }

                connection.disconnect()

                val result = parsePlaylist(content)

                runOnUiThread {

                    channels.clear()
                    channels.addAll(result)

                    showChannels()

                    toast("${channels.size} canales encontrados")
                }

            } catch (e: Exception) {

                runOnUiThread {
                    toast("No se pudo cargar la lista")
                }
            }
        }
    }

    private fun parsePlaylist(content: String): List<Channel> {

        val result = mutableListOf<Channel>()

        var name = ""
        var group = "Otros"

        content.lineSequence().forEach { line ->

            val text = line.trim()

            if (text.startsWith("#EXTINF")) {

                name = text.substringAfterLast(",")
                    .trim()
                    .ifEmpty { "Canal" }

                group = Regex("""group-title="([^"]*)"""")
                    .find(text)
                    ?.groupValues
                    ?.get(1)
                    ?: "Otros"

            } else if (
                text.startsWith("http://") ||
                text.startsWith("https://")
            ) {

                if (name.isNotEmpty()) {

                    result.add(
                        Channel(name, text, group)
                    )

                    name = ""
                }
            }
        }

        return result
    }

    private fun showChannels() {

        channelList.removeAllViews()

        val query = searchInput.text.toString()

        channels.filter {
            it.name.contains(query, true)
        }.forEach { channel ->

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 8, 8, 8)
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

                    showChannels()
                }
            }

            row.addView(info)
            row.addView(favorite)

            channelList.addView(row)
        }
    }

    private fun playChannel(url: String) {

        try {

            if (player == null) {

                player = ExoPlayer.Builder(this).build()
                playerView.player = player
            }

            player?.setMediaItem(
                MediaItem.fromUri(url)
            )

            player?.prepare()
            player?.play()

        } catch (e: Exception) {

            toast("Error al reproducir canal")
        }
    }

    private fun toast(message: String) {

        Toast.makeText(
            this,
            message,
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onDestroy() {

        playerView.player = null

        player?.release()
        player = null

        executor.shutdownNow()

        super.onDestroy()
    }
}
