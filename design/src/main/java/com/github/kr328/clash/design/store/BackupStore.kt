package com.github.kr328.clash.design.store

import android.content.Context
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider

/**
 * Persistent settings for backup & restore.
 *
 * Stored in SharedPreferences "backup". Only accessed from the app main
 * process, so MODE_PRIVATE is sufficient.
 */
class BackupStore(context: Context) {
    private val store = Store(
        context
            .getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)
            .asStoreProvider()
    )

    // ---------- WebDAV ----------

    var webdavUrl: String by store.string(
        key = "webdav_url",
        defaultValue = ""
    )

    var webdavUsername: String by store.string(
        key = "webdav_username",
        defaultValue = ""
    )

    var webdavPassword: String by store.string(
        key = "webdav_password",
        defaultValue = ""
    )

    companion object {
        private const val PREFERENCE_NAME = "backup"
    }
}
