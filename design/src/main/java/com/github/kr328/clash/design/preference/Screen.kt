package com.github.kr328.clash.design.preference

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import kotlinx.coroutines.CoroutineScope

interface PreferenceScreen : CoroutineScope {
    val context: Context
    val root: ViewGroup
    val state: PreferenceScreenState
}

/** Per-screen state used to collect the preference views belonging to a category. */
class PreferenceScreenState {
    var currentGroup: CategoryGroup? = null
}

/**
 * A group of preference views following a collapsible category title. Newly
 * added children immediately honour the current collapsed state so that the
 * initial (possibly persisted) state applies before children are attached.
 */
class CategoryGroup(var collapsed: Boolean) {
    val children = mutableListOf<View>()

    fun add(view: View) {
        children.add(view)
        view.visibility = if (collapsed) View.GONE else View.VISIBLE
    }

    fun applyCollapsed(value: Boolean) {
        collapsed = value
        children.forEach { it.visibility = if (collapsed) View.GONE else View.VISIBLE }
    }
}

fun CoroutineScope.preferenceScreen(
    context: Context,
    configure: PreferenceScreen.() -> Unit
): PreferenceScreen {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    val impl = object : PreferenceScreen, CoroutineScope by this {
        override val context: Context
            get() = context
        override val root: ViewGroup
            get() = root
        override val state = PreferenceScreenState()
    }

    impl.configure()

    return impl
}

fun PreferenceScreen.addElement(
    preference: Preference,
    configureParams: LayoutParams.() -> Unit = {}
) {
    root.addView(preference.view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply(configureParams))
    state.currentGroup?.add(preference.view)
}
