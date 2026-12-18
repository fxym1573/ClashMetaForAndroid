package com.github.kr328.clash

import com.github.kr328.clash.design.BackupWebdavDesign
import com.github.kr328.clash.design.store.BackupStore
import kotlinx.coroutines.isActive

class BackupWebdavActivity : BaseActivity<BackupWebdavDesign>() {
    override suspend fun main() {
        val store = BackupStore(this)
        val design = BackupWebdavDesign(this, store)

        setContentDesign(design)

        while (isActive) {
            events.receive()
        }
    }
}
