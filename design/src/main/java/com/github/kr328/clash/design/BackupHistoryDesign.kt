package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.github.kr328.clash.design.databinding.DesignBackupHistoryBinding
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.preference.backupItem
import com.github.kr328.clash.design.preference.preferenceScreen
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.google.android.material.tabs.TabLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Backup history screen shared by local and WebDAV backups. Two tabs switch
 * the data source; each backup is a compact card (name + source · time) with
 * restore/delete/export buttons. A refresh action reloads the active source.
 */
class BackupHistoryDesign(
    context: Context,
    initialSource: Source,
    initialItems: List<Item>,
) : Design<BackupHistoryDesign.Action>(context) {
    enum class Source { Local, WebDav }

    data class Item(
        val id: String,        // filename (local) or remote path (webdav)
        val displayName: String,
        val timeMillis: Long,
        val sizeBytes: Long,
    )

    enum class ActionType { Restore, Delete, Export, SwitchSource, Refresh }

    data class Action(
        val type: ActionType,
        val id: String = "",
        val source: Source = Source.Local,
    )

    private val shell = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)
    private val binding = DesignBackupHistoryBinding
        .inflate(context.layoutInflater, shell.content, true)

    var currentSource: Source = initialSource
        private set

    private var currentItems: List<Item> = initialItems

    override val root: View
        get() = shell.root

    init {
        shell.surface = surface
        shell.activityBarLayout.applyFrom(context)
        shell.scrollRoot.bindAppBarElevation(shell.activityBarLayout)

        val tabs = listOf(
            context.getString(R.string.backup_history_local) to Source.Local,
            context.getString(R.string.backup_history_webdav) to Source.WebDav,
        )
        tabs.forEachIndexed { index, (label, source) ->
            binding.tabLayout.addTab(
                binding.tabLayout.newTab().setText(label).setTag(source),
                index == 0,
            )
        }

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val source = tab.tag as? Source ?: return
                // Ignore the initial selection event (data already provided).
                if (source == currentSource) return
                currentSource = source
                requests.trySend(Action(ActionType.SwitchSource, source = source))
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        // If we start on WebDAV, select the matching tab without firing a reload.
        if (initialSource == Source.WebDav) binding.tabLayout.getTabAt(1)?.select()

        binding.refreshView.setOnClickListener {
            requests.trySend(Action(ActionType.Refresh, source = currentSource))
        }

        renderItems(initialItems)
    }

    /** Replace the data for a source; only redraw if it is the active tab. */
    fun updateItems(source: Source, items: List<Item>) {
        if (source != currentSource) return
        currentItems = items
        renderItems(items)
    }

    private fun renderItems(items: List<Item>) {
        val list = binding.backupList
        list.removeAllViews()

        binding.summaryView.text = buildSummary(items)

        if (items.isEmpty()) {
            val empty = TextView(context).apply {
                text = context.getString(R.string.backup_history_empty)
                textSize = 14f
                setPadding(0, 48, 0, 48)
            }
            list.addView(
                empty,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            return
        }

        val screen = preferenceScreen(context) {
            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            for (item in items) {
                val time = dateFormat.format(Date(item.timeMillis))
                backupItem {
                    title = formatDisplayName(item.displayName)
                    summary = "${sourceOf(item.displayName)} · $time"
                    showExport = currentSource == Source.Local
                    restored { requests.trySend(Action(ActionType.Restore, item.id, currentSource)) }
                    deleted { requests.trySend(Action(ActionType.Delete, item.id, currentSource)) }
                    exported { requests.trySend(Action(ActionType.Export, item.id, currentSource)) }
                }
            }
        }
        list.addView(
            screen.root,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun buildSummary(items: List<Item>): String {
        val latest = items.maxOfOrNull { it.timeMillis } ?: 0L
        val suffix = if (latest > 0L)
            context.getString(R.string.backup_history_latest_suffix, relativeTime(latest))
        else
            ""
        return context.getString(R.string.backup_history_summary, items.size, suffix)
    }

    private fun relativeTime(timeMillis: Long): String {
        val minutes = max(0L, (System.currentTimeMillis() - timeMillis) / 60_000L)
        return when {
            minutes < 1L -> context.getString(R.string.backup_relative_just_now)
            minutes < 60L -> context.getString(R.string.backup_relative_minutes, minutes)
            minutes < 24L * 60 -> context.getString(R.string.backup_relative_hours, minutes / 60)
            else -> context.getString(R.string.backup_relative_days, minutes / (24 * 60))
        }
    }

    /** Format a raw backup file name into a compact display name. */
    private fun formatDisplayName(name: String): String {
        val match = Regex("\\d{4}-\\d{2}-\\d{2}").find(name)
        return if (match != null) "backup-${match.value}.zip" else name
    }

    /** Human-friendly source label inferred from the backup file name. */
    private fun sourceOf(name: String): String = when {
        name.startsWith("windows-backup-", ignoreCase = true) -> "Windows"
        name.startsWith("cmfa-", ignoreCase = true) -> "CMFA"
        else -> name.substringBefore('-', name.substringBefore('.'))
    }
}
