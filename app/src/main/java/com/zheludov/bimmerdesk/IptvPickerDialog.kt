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
 * Fast searchable IPTV channel picker dialog for phone UI (Settings & Dashboard).
 */
object IptvPickerDialog {
    fun show(activity: Activity, onPicked: (IptvChannel, Int) -> Unit) {
        val all = IptvRepository.getChannels(activity)
        if (all.isEmpty()) {
            Toast.makeText(
                activity,
                S.t(activity, "Нет каналов — добавьте M3U-плейлист или тестовые каналы", "No channels — add an M3U playlist or demo channels"),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        val allGroupsLabel = S.t(activity, "Все", "All")
        val groups = listOf(allGroupsLabel) + IptvRepository.getGroups(activity)
        var selectedGroup = allGroupsLabel
        var query = ""

        val indexedAll = all.mapIndexed { idx, ch -> idx to ch }
        var filtered: List<Pair<Int, IptvChannel>> = indexedAll

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val searchEt = EditText(activity).apply {
            hint = S.t(activity, "Поиск канала...", "Search channel...")
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#0C1018"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(searchEt)

        val groupBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#161D2B"))
                setStroke(dp(1), Color.parseColor("#273247"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        root.addView(groupBtn)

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
                dp(360)
            ).apply { topMargin = dp(8) }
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
                val t1 = v.findViewById<TextView>(android.R.id.text1)
                val t2 = v.findViewById<TextView>(android.R.id.text2)
                t1.setTextColor(Color.WHITE)
                t1.textSize = 14f
                t1.maxLines = 1
                t2.setTextColor(Color.parseColor("#94A3B8"))
                t2.textSize = 12f
                t2.maxLines = 1
                t1.text = item?.second?.name.orEmpty()
                t2.text = item?.second?.group.orEmpty()
                v.setBackgroundColor(Color.TRANSPARENT)
                return v
            }
        }
        listView.adapter = adapter

        fun applyFilter() {
            val q = query.trim().lowercase()
            val defaultGroup = S.t(activity, "Общие", "General")
            filtered = indexedAll.filter { (_, ch) ->
                val chGroup = ch.group.ifBlank { defaultGroup }
                val groupOk = selectedGroup == allGroupsLabel || chGroup == selectedGroup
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

        groupBtn.setOnClickListener {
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
            .setTitle(S.t(activity, "IPTV каналы (${all.size})", "IPTV Channels (${all.size})"))
            .setView(root)
            .setNegativeButton(S.t(activity, "Закрыть", "Close"), null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val pair = filtered.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            onPicked(pair.second, pair.first)
        }

        dialog.show()
    }
}
