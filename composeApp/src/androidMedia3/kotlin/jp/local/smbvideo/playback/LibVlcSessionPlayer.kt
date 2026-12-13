package jp.local.smbvideo.playback

import android.content.Context
import android.view.View
import androidx.media3.common.Player
import jp.local.smbvideo.smb.SmbCredentials

@Suppress("UNUSED_PARAMETER")
internal fun createLibVlcPlayer(context: Context, credentials: (String) -> SmbCredentials): Player? = null

@Suppress("UNUSED_PARAMETER")
internal fun createLibVlcVideoView(player: Player, context: Context): View? = null
