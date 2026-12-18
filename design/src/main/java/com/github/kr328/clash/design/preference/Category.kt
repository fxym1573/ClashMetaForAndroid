package com.github.kr328.clash.design.preference

import android.content.Context
import android.view.View
import androidx.annotation.StringRes
import com.github.kr328.clash.design.databinding.PreferenceCategoryBinding
import com.github.kr328.clash.design.util.layoutInflater

private const val CATEGORY_PREFS = "preference_category_collapsed"

fun PreferenceScreen.category(
    @StringRes text: Int,
    collapsible: Boolean = false,
) {
    val binding = PreferenceCategoryBinding
        .inflate(context.layoutInflater, root, false)

    binding.textView.text = context.getString(text)

    val key = context.resources.getResourceEntryName(text)
    val prefs = context.getSharedPreferences(CATEGORY_PREFS, Context.MODE_PRIVATE)
    // Default false = expanded.
    val collapsed = prefs.getBoolean(key, false)

    if (collapsible) {
        binding.chevronView.visibility = View.VISIBLE
        binding.chevronView.rotation = if (collapsed) -90f else 0f
    }

    // Add the header while no group is active so it is never hidden by its own
    // collapse state.
    state.currentGroup = null
    addElement(object : Preference {
        override val view: View
            get() = binding.root
        override var enabled: Boolean
            get() = binding.root.isEnabled
            set(value) {
                binding.root.isEnabled = value
            }
    })

    if (collapsible) {
        // Subsequent elements belong to this category and collapse with it.
        val group = CategoryGroup(collapsed)
        state.currentGroup = group

        binding.categoryRoot.setOnClickListener {
            group.applyCollapsed(!group.collapsed)
            prefs.edit().putBoolean(key, group.collapsed).apply()
            binding.chevronView.animate().rotation(if (group.collapsed) -90f else 0f).start()
        }
    }
}
