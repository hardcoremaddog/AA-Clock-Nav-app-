// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Handles Android "Share → BimmerDesk" (ACTION_SEND text/plain) from YouTube,
 * Telegram, browsers, or IPTV apps and forwards the stream straight to the car screen.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            val url = YouTubeResolver.extractUrl(text)
            if (url != null) {
                if (url.substringBefore('?').endsWith(".m3u", ignoreCase = true)) {
                    IptvRepository.addPlaylistUrl(this, subject ?: "Shared M3U", url)
                    IptvRepository.refreshPlaylists(this) { cnt, err ->
                        runOnUiThread {
                            val msg = err ?: S.t(this, "Плейлист добавлен! Каналов: $cnt", "Playlist added! Channels: $cnt")
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                            if (err == null && cnt > 0) {
                                VideoEngine.playLastOrFirstIptvChannel(this)
                                if (!VideoEngine.hasCarSurface()) {
                                    startActivity(
                                        Intent(this, DashboardActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        }
                    }
                    Prefs.setDashMode(this, DashMode.VIDEO)
                } else {
                    VideoEngine.playSharedOrDirectUrl(this, text, customTitle = subject, switchToVideoMode = true)
                    if (!VideoEngine.hasCarSurface()) {
                        startActivity(
                            Intent(this, DashboardActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                    Toast.makeText(
                        this,
                        S.t(this, "Отправлено на экран BimmerDesk...", "Sent to BimmerDesk car screen..."),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                Toast.makeText(
                    this,
                    S.t(this, "В тексте не найдена ссылка на видео", "No video link found in shared text"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        finish()
    }
}
