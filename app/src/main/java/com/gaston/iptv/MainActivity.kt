package com.gaston.iptv

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.MediaItem

class MainActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var urlInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(15, 15, 20)
        window.navigationBarColor = Color.BLACK

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 20, 16, 16)
            setBackgroundColor(Color.rgb(15, 15, 20))
        }

        val title = TextView(this).apply {
            text = "GASTON IPTV"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        urlInput = EditText(this).apply {
            hint = "Pegá la URL del canal"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)
        }

        val playButton = Button(this).apply {
            text = "▶ REPRODUCIR"
            setOnClickListener {
                playChannel()
            }
        }

        playerView = PlayerView(this).apply {
            useController = true
        }

        layout.addView(title)
        layout.addView(urlInput)
        layout.addView(playButton)

        layout.addView(
            playerView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                230
            )
        )

        setContentView(layout)
    }

    private fun playChannel() {
        val url = urlInput.text.toString().trim()

        if (url.isEmpty()) {
            Toast.makeText(
                this,
                "Ingresá una URL",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        try {
            if (player == null) {
                player = ExoPlayer.Builder(this).build()
                playerView.player = player
            }

            player?.setMediaItem(MediaItem.fromUri(url))
            player?.prepare()
            player?.play()

        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Error al reproducir",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }
}
