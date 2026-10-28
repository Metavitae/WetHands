package com.metavitae.wethands

import java.util.Locale

/**
 * Spanish (founder, Oct 28: "we need a Spanish version of it all"): a phone set to Spanish gets Spanish, any other phone
 * English. The pages do the same from the WebView's own language (assets/i18n.js). In Spanish a sign is a "gesto".
 */
object Lang {
    fun es(): Boolean = Locale.getDefault().language == "es"
    fun t(en: String, es: String): String = if (es()) es else en
}
