package com.youku.tv.playback

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.youku.tv.R
import com.youku.tv.data.db.AppDatabase
import com.youku.tv.data.db.HistoryEntity
import com.youku.tv.data.remote.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** 原生播放页：ExoPlayer 播 HLS，带 Referer/UA 防盗链头；解析或播放失败自动降级 WebView */
class PlaybackActivity : FragmentActivity() {

    companion object {
        const val EXTRA_VID = "vid"
        const val EXTRA_TITLE = "title"

        fun start(ctx: Context, vid: String, title: String) {
            ctx.startActivity(
                Intent(ctx, PlaybackActivity::class.java)
                    .putExtra(EXTRA_VID, vid).putExtra(EXTRA_TITLE, title)
            )
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private var vid: String = ""
    private var title: String = ""
    private val handler = Handler(Looper.getMainLooper())
    private var degraded = false

    private val saveProgress = object : Runnable {
        override fun run() {
            player?.let { p ->
                if (p.duration > 0) {
                    val position = p.currentPosition.coerceAtLeast(0)
                    val duration = p.duration
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        AppDatabase.get(this@PlaybackActivity).historyDao().upsert(
                            HistoryEntity(
                                vid = vid, title = title, poster = null, showId = null,
                                positionMs = position,
                                durationMs = duration, updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playback)
        vid = intent.getStringExtra(EXTRA_VID) ?: return
        title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        playerView = findViewById(R.id.playerView)
        playNative()
    }

    private fun playNative() {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(Http.UA)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.youku.com/"))

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
        this.player = player
        playerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                degradeToWebView()
            }
        })

        // 通道1：原生解析 playurl（解析+读历史进度都在 IO 线程，回主线程喂给播放器）
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
            val (stream, startPos) = withContext(Dispatchers.IO) {
                val s = PlayUrlResolver.resolve(vid)
                val pos = runCatching {
                    AppDatabase.get(this@PlaybackActivity).historyDao().get(vid)?.positionMs ?: 0L
                }.getOrDefault(0L)
                s to pos
            }
            if (degraded || isFinishing) return@launch
            if (stream == null) {
                degradeToWebView()
                return@launch
            }
            val source = HlsMediaSource.Factory(httpFactory)
                .createMediaSource(
                    MediaItem.Builder()
                        .setUri(stream.url)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                        .build()
                )
            player.setMediaSource(source, startPos)
            player.prepare()
            player.playWhenReady = true
            handler.postDelayed(saveProgress, 10_000)
        }
    }

    private fun degradeToWebView() {
        if (degraded) return
        degraded = true
        releasePlayer()
        WebPlayerActivity.start(this, vid, title)
        finish()
    }

    private fun releasePlayer() {
        handler.removeCallbacks(saveProgress)
        player?.release()
        player = null
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }
}
