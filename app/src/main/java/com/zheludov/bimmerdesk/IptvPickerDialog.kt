// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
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
 * Upgraded searchable IPTV channel picker dialog for phone UI:
 * All / Favorites / Recent tabs, active playlist switcher, group filter,
 * favorite star badge, and long-press to toggle Favorite.
 */
object IptvPickerDialog {
    private enum class Tab { ALL, FAVORITES, RECENT }

    fun show(activity: Activity, onPicked: (IptvChannel, Int) -> Unit) {
        val totalAll = IptvRepository.getChannels(activity)
        if (totalAll.isEmpty()) {
            Toast.makeText(
                activity,
                S.t(activity, "Нет каналов — добавьте M3U-плейлист или тестовые каналы", "No channels — add an M3U playlist or demo channels"),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        val allGroupsLabel = S.t(activity, "Все", "All")
        var currentTab = Tab.ALL
        var selectedGroup = allGroupsLabel
        var query = ""
        var filtered: List<Pair<Int, IptvChannel>> = emptyList()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        // Tabs row: All / Favorites / Recent
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun makeTabBtn(label: String): Button = Button(activity).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            maxLines = 1
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        val tabAll = makeTabBtn(S.t(activity, "Все", "All"))
        val tabFav = makeTabBtn(S.t(activity, "★ Избранное", "★ Favorites"))
        val tabRec = makeTabBtn(S.t(activity, "Недавние", "Recent"))
        tabRow.addView(tabAll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        tabRow.addView(tabFav, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        tabRow.addView(tabRec, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabRow)

        // Playlist chip button
        val playlistBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#111827"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        root.addView(playlistBtn)

        val searchEt = EditText(activity).apply {
            hint = S.t(activity, "Поиск канала...", "Search channel...")
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#0C1018"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        root.addView(searchEt)

        val groupBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#161D2B"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        root.addView(groupBtn)

        val hintTv = TextView(activity).apply {
            text = S.t(activity, "Долгий тап по каналу — добавить/убрать ★", "Long-press a channel to toggle ★ favorite")
            setTextColor(Color.parseColor("#64748B"))
            textSize = 11f
            setPadding(0, dp(6), 0, dp(2))
        }
        root.addView(hintTv)

        val emptyTv = TextView(activity).apply {
            text = S.t(activity, "Ничего не найдено", "Nothing found")
            setTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            setPadding(0, dp(16), 0, dp(16))
            visibility = View.GONE
        }
        root.addView(emptyTv)

        val listView = ListView(activity).apply {
            divider = ColorDrawable(Color.parseColor("#1E293B"))
            dividerHeight = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
            ).apply { topMargin = dp(4) }
        }
        root.addView(listView)

        val adapter = object : ArrayAdapter<Pair<Int, IptvChannel>>(
            activity,
            android.R.layout.simple_list_item_2,
            android.R.id.text1,
            mutableListOf()
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: activity.layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
                val item = getItem(position)
                val ch = item?.second
                val t1 = v.findViewById<TextView>(android.R.id.text1)
                val t2 = v.findViewById<TextView>(android.R.id.text2)
                val isFav = ch != null && Prefs.isFavoriteIptv(activity, ch.url)
                t1.setTextColor(if (isFav) Color.parseColor("#FDE68A") else Color.WHITE)
                t1.textSize = 14f
                t1.maxLines = 1
                t2.setTextColor(Color.parseColor("#94A3B8"))
                t2.textSize = 12f
                t2.maxLines = 1
                t1.text = (if (isFav) "★ " else "") + ch?.name.orEmpty()
                t2.text = ch?.group.orEmpty()
                v.setBackgroundColor(Color.TRANSPARENT)
                return v
            }
        }
        listView.adapter = adapter

        fun styleTabs() {
            listOf(Tab.ALL to tabAll, Tab.FAVORITES to tabFav, Tab.RECENT to tabRec).forEach { (tab, btn) ->
                val active = tab == currentTab
                btn.setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                btn.background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor(if (active) "#1D4ED8" else "#161D2B"))
                    setStroke(dp(if (active) 2 else 1), Color.parseColor(if (active) "#00A8E8" else "#273247"))
                }
            }
        }

        fun applyFilter() {
            styleTabs()
            val activePl = Prefs.getActiveIptvPlaylist(activity)
            playlistBtn.text = S.t(
                activity,
                "Плейлист: ${activePl.ifBlank { "Все" }} ▾",
                "Playlist: ${activePl.ifBlank { "All" }} ▾"
            )
            playlistBtn.visibility = if (currentTab == Tab.ALL) View.VISIBLE else View.GONE
            groupBtn.visibility = if (currentTab == Tab.ALL) View.VISIBLE else View.GONE

            val activePool = IptvRepository.getActiveChannels(activity)
            val source = when (currentTab) {
                Tab.ALL -> activePool.mapIndexed { idx, ch -> idx to ch }
                Tab.FAVORITES -> IptvRepository.getFavoriteChannels(activity).map { ch ->
                    activePool.indexOfFirst { it.url == ch.url } to ch
                }
                Tab.RECENT -> IptvRepository.getRecentChannels(activity).map { ch ->
                    activePool.indexOfFirst { it.url == ch.url } to ch
                }
            }

            val q = query.trim().lowercase()
            val defaultGroup = S.t(activity, "Общие", "General")
            filtered = source.filter { (_, ch) ->
                val chGroup = ch.group.ifBlank { defaultGroup }
                val groupOk = currentTab != Tab.ALL || selectedGroup == allGroupsLabel || chGroup == selectedGroup
                val queryOk = q.isEmpty() || ch.name.lowercase().contains(q) || chGroup.lowercase().contains(q)
                groupOk && queryOk
            }
            groupBtn.text = S.t(
                activity,
                "Группа: $selectedGroup (${filtered.size}) ▾",
                "Group: $selectedGroup (${filtered.size}) ▾"
            )
            adapter.clear()
            adapter.addAll(filtered)
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        }

        tabAll.setOnClickListener { currentTab = Tab.ALL; applyFilter() }
        tabFav.setOnClickListener { currentTab = Tab.FAVORITES; applyFilter() }
        tabRec.setOnClickListener { currentTab = Tab.RECENT; applyFilter() }

        playlistBtn.setOnClickListener {
            val names = listOf(S.t(activity, "Все", "All")) + IptvRepository.getPlaylistNames(activity)
            AlertDialog.Builder(activity)
                .setTitle(S.t(activity, "Выбор плейлиста", "Select Playlist"))
                .setItems(names.toTypedArray()) { _, which ->
                    val chosen = if (which == 0) "" else names[which]
                    Prefs.setActiveIptvPlaylist(activity, chosen)
                    selectedGroup = allGroupsLabel
                    applyFilter()
                }
                .show()
        }

        groupBtn.setOnClickListener {
            val groups = listOf(allGroupsLabel) + IptvRepository.getGroups(activity)
            AlertDialog.Builder(activity)
                .setTitle(S.t(activity, "Группа каналов", "Channel Group"))
                .setItems(groups.toTypedArray()) { _, which ->
                    selectedGroup = groups[which]
                    applyFilter()
                }
                .show()
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                applyFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        applyFilter()

        val dialog = AlertDialog.Builder(activity)
            .setTitle(S.t(activity, "IPTV каналы (${totalAll.size})", "IPTV Channels (${totalAll.size})"))
            .setView(root)
            .setNegativeButton(S.t(activity, "Закрыть", "Close"), null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val pair = filtered.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            onPicked(pair.second, pair.first)
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            val pair = filtered.getOrNull(position) ?: return@setOnItemLongClickListener false
            val added = Prefs.toggleFavoriteIptv(activity, pair.second.url)
            Toast.makeText(
                activity,
                if (added) S.t(activity, "★ Добавлено в избранное: ${pair.second.name}", "★ Added to favorites: ${pair.second.name}")
                else S.t(activity, "Убрано из избранного: ${pair.second.name}", "Removed from favorites: ${pair.second.name}"),
                Toast.LENGTH_SHORT
            ).show()
            applyFilter()
            true
        }

        dialog.show()
    }
}
