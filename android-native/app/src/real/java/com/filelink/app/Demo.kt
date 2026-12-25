package com.filelink.app

import android.content.Context

/** The real app has no demo in it: that is a separate app, FileLink Demo. */
object Demo {
    val site: String? = null
    val active = false
    suspend fun start(ctx: Context): User = error("Only in FileLink Demo")
    fun stop() {}
}
