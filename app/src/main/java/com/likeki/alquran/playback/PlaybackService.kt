package com.likeki.alquran.playback

import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.likeki.alquran.AlQuranApp
import com.likeki.alquran.data.Playlist
import com.likeki.alquran.util.FileResolver

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var playlist: Playlist? = null

    fun setPlaylist(p: Playlist) { playlist = p }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(5000, 20000, 500, 500)
                    .build()
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    advanceToNext(player)
                }
            }
        })

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val base = super.onConnect(session, controller)
                val cmds = base.availablePlayerCommands
                    .buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailablePlayerCommands(cmds)
                    .build()
            }
        }

        session = MediaSession.Builder(this, player)
            .setCallback(callback)
            .build()
    }

    private fun advanceToNext(player: ExoPlayer) {
        val pl = playlist ?: return
        val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: return
        val currentFile = currentUri.substringAfterLast('/')
        val idx = pl.tracks.indexOfFirst { it.filename == currentFile }
        if (idx < 0) return
        val nextIdx = idx + 1
        if (nextIdx >= pl.tracks.size) return
        val next = pl.tracks[nextIdx]
        val app = applicationContext as AlQuranApp
        val local = FileResolver.localFile(app.audioDir, next.number, next.filename)
        val uri: Uri = if (local.exists() && local.length() > 0)
            Uri.fromFile(local)
        else
            Uri.parse(FileResolver.remoteUrl(pl.baseUrl, next.filename))
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player ?: return
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run { player.release(); release(); session = null }
        super.onDestroy()
    }
}
