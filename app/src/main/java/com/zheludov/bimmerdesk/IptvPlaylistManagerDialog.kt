// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/**
 * Full IPTV M3U playlist manager dialog for phone UI:
 * switch active playlist, refresh one, rename, delete, add M3U URL, or add demo HLS streams.
 */
object IptvPlaylistManagerDialog {
    fun show(activity: Activity, onChanged: () -> Unit) {
        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val infoTv = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(infoTv)

        val listView = ListView(activity).apply {
            divider = ColorDrawable(Color.parseColor("#1E293B"))
            dividerHeight = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(300)
            )
        }
        root.addView(listView)

        data class Entry(
            val title: String,
            val subtitle: String,
            val playlistName: String,
            val url: String?,
            val isAll: Boolean = false
        )

        var entries = listOf<Entry>()
        val adapter = object : ArrayAdapter<Entry>(
            activity,
            android.R.layout.simple_list_item_2,
            android.R.id.text1,
            mutableListOf()
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: activity.layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
                val item = getItem(position)
                val t1 = v.findViewById<TextView>(android.R.id.text1)
                val t2 = v.findViewById<TextView>(android.R.id.text2)
                t1.setTextColor(Color.WHITE)
                t1.textSize = 14f
                t1.maxLines = 1
                t2.setTextColor(Color.parseColor("#94A3B8"))
                t2.textSize = 12f
                t2.maxLines = 1
                t1.text = item?.title.orEmpty()
                t2.text = item?.subtitle.orEmpty()
                v.setBackgroundColor(Color.TRANSPARENT)
                return v
            }
        }
        listView.adapter = adapter

        fun reload() {
            val all = IptvRepository.getChannels(activity)
            val active = Prefs.getActiveIptvPlaylist(activity)
            val stats = IptvRepository.getPlaylistStats(activity)
            val demoCount = all.count { it.playlistName == IptvRepository.DEMO_PLAYLIST_NAME }
            val built = mutableListOf<Entry>()
            built.add(
                Entry(
                    title = (if (active.isBlank()) "✓ " else "") + S.t(activity, "Все плейлисты", "All Playlists"),
                    subtitle = S.t(activity, "Всего каналов: ${all.size}", "Total channels: ${all.size}"),
                    playlistName = "",
                    url = null,
                    isAll = true
                )
            )
            stats.forEach { (name, url, cnt) ->
                built.add(
                    Entry(
                        title = (if (active == name) "✓ " else "") + name,
                        subtitle = S.t(activity, "Каналов: $cnt • ${url.take(40)}", "Channels: $cnt • ${url.take(40)}"),
                        playlistName = name,
                        url = url
                    )
                )
            }
            if (demoCount > 0 && stats.none { it.first == IptvRepository.DEMO_PLAYLIST_NAME }) {
                built.add(
                    Entry(
                        title = (if (active == IptvRepository.DEMO_PLAYLIST_NAME) "✓ " else "") + IptvRepository.DEMO_PLAYLIST_NAME,
                        subtitle = S.t(activity, "Тестовых каналов: $demoCount", "Demo channels: $demoCount"),
                        playlistName = IptvRepository.DEMO_PLAYLIST_NAME,
                        url = null
                    )
                )
            }
            entries = built
            infoTv.text = S.t(
                activity,
                "Нажмите на плейлист, чтобы выбрать активным, обновить, переименовать или удалить",
                "Tap a playlist to activate, refresh, rename, or delete"
            )
            adapter.clear()
            adapter.addAll(entries)
            adapter.notifyDataSetChanged()
            onChanged()
        }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        fun actionBtn(label: String, onClick: () -> Unit): Button = Button(activity).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#161D2B"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            setOnClickListener { onClick() }
        }

        btnRow.addView(
            actionBtn(S.t(activity, "+ Добавить M3U URL", "+ Add M3U URL")) {
                showAddDialog(activity) { reload() }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) }
            }
        )
        btnRow.addView(
            actionBtn(S.t(activity, "+ Тестовые HLS", "+ Demo HLS")) {
                val total = IptvRepository.addDemoChannels(activity)
                Toast.makeText(activity, S.t(activity, "Добавлены тестовые HLS! Всего: $total", "Demo HLS added! Total: $total"), Toast.LENGTH_SHORT).show()
                reload()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) }
            }
        )
        root.addView(btnRow)

        reload()

        AlertDialog.Builder(activity)
            .setTitle(S.t(activity, "Менеджер плейлистов M3U", "M3U Playlist Manager"))
            .setView(root)
            .setNegativeButton(S.t(activity, "Закрыть", "Close"), null)
            .show()

        listView.setOnItemClickListener { _, _, position, _ ->
            val e = entries.getOrNull(position) ?: return@setOnItemClickListener
            if (e.isAll) {
                Prefs.setActiveIptvPlaylist(activity, "")
                Toast.makeText(activity, S.t(activity, "Активны все плейлисты", "All playlists active"), Toast.LENGTH_SHORT).show()
                reload()
                return@setOnItemClickListener
            }
            if (e.url == null) {
                Prefs.setActiveIptvPlaylist(activity, e.playlistName)
                Toast.makeText(activity, S.t(activity, "Активный плейлист: ${e.playlistName}", "Active playlist: ${e.playlistName}"), Toast.LENGTH_SHORT).show()
                reload()
                return@setOnItemClickListener
            }
            val options = arrayOf(
                S.t(activity, "Выбрать активным", "Set Active"),
                S.t(activity, "Обновить плейлист", "Refresh Playlist"),
                S.t(activity, "Переименовать", "Rename"),
                S.t(activity, "Удалить", "Delete")
            )
            AlertDialog.Builder(activity)
                .setTitle(e.playlistName)
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            Prefs.setActiveIptvPlaylist(activity, e.playlistName)
                            Toast.makeText(activity, S.t(activity, "Активен: ${e.playlistName}", "Active: ${e.playlistName}"), Toast.LENGTH_SHORT).show()
                            reload()
                        }
                        1 -> {
                            Toast.makeText(activity, S.t(activity, "Обновление ${e.playlistName}...", "Refreshing ${e.playlistName}..."), Toast.LENGTH_SHORT).show()
                            IptvRepository.refreshSinglePlaylist(activity, e.playlistName, e.url) { cnt, err ->
                                activity.runOnUiThread {
                                    val msg = err ?: S.t(activity, "Обновлено каналов: $cnt", "Channels updated: $cnt")
                                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                    reload()
                                }
                            }
                        }
                        2 -> {
                            val et = EditText(activity).apply {
                                setText(e.playlistName)
                                setSingleLine(true)
                            }
                            AlertDialog.Builder(activity)
                                .setTitle(S.t(activity, "Переименовать плейлист", "Rename Playlist"))
                                .setView(et)
                                .setPositiveButton(S.t(activity, "Сохранить", "Save")) { _, _ ->
                                    val n = et.text.toString().trim()
                                    if (n.isNotBlank()) {
                                        IptvRepository.renamePlaylist(activity, e.url, n)
                                        reload()
                                    }
                                }
                                .setNegativeButton(S.t(activity, "Отмена", "Cancel"), null)
                                .show()
                        }
                        3 -> {
                            AlertDialog.Builder(activity)
                                .setTitle(S.t(activity, "Удалить плейлист?", "Delete Playlist?"))
                                .setMessage(S.t(activity, "Удалить «${e.playlistName}» и его каналы?", "Delete \"${e.playlistName}\" and its channels?"))
                                .setPositiveButton(S.t(activity, "Удалить", "Delete")) { _, _ ->
                                    IptvRepository.deletePlaylist(activity, e.url)
                                    reload()
                                }
                                .setNegativeButton(S.t(activity, "Отмена", "Cancel"), null)
                                .show()
                        }
                    }
                }
                .show()
        }
    }

    private fun showAddDialog(activity: Activity, onAdded: () -> Unit) {
        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val nameEt = EditText(activity).apply {
            hint = S.t(activity, "Название плейлиста", "Playlist name")
            setText("IPTV")
            setSingleLine(true)
        }
        val urlEt = EditText(activity).apply {
            hint = "https://example.com/playlist.m3u"
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        box.addView(nameEt)
        box.addView(urlEt)
        AlertDialog.Builder(activity)
            .setTitle(S.t(activity, "Новый плейлист M3U", "New M3U Playlist"))
            .setView(box)
            .setPositiveButton(S.t(activity, "Добавить и загрузить", "Add & Load")) { _, _ ->
                val plUrl = urlEt.text.toString().trim()
                if (plUrl.isBlank()) {
                    Toast.makeText(activity, S.t(activity, "Укажите URL плейлиста", "Enter playlist URL"), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val plName = nameEt.text.toString().trim().ifBlank { "IPTV" }
                IptvRepository.addPlaylistUrl(activity, plName, plUrl)
                IptvRepository.refreshSinglePlaylist(activity, plName, plUrl) { cnt, err ->
                    activity.runOnUiThread {
                        val msg = err ?: S.t(activity, "Загружено каналов: $cnt", "Channels loaded: $cnt")
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                        onAdded()
                    }
                }
            }
            .setNegativeButton(S.t(activity, "Отмена", "Cancel"), null)
            .show()
    }
}
