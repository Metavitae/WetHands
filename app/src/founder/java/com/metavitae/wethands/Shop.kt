package com.metavitae.wethands

import android.app.Activity
import android.content.Context

/** No shop in this build: every sign is open (the real one is in src/play). */
object Shop {
    val price: String? = null
    val pending = false
    fun refresh(c: Context) {}
    fun buy(a: Activity) {}
}
