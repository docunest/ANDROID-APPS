package com.docunest.dock.home.core

object Apps {
    const val WAZE = "com.waze"
    fun installed(c: android.content.Context, pkg: String) = runCatching { c.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
}
