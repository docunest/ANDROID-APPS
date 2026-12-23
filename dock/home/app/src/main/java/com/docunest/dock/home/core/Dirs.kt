package com.docunest.dock.home.core

import android.content.Context
import java.io.File

/** The background part's own corner of the app's storage: Car home's screen has files and settings with the same names. Its settings are "core_…". */
val Context.coreFiles: File get() = File(filesDir, "core").apply { mkdirs() }
val Context.coreCache: File get() = File(cacheDir, "core").apply { mkdirs() }
