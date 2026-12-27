package com.amine.sante

import android.content.Context
import java.util.Locale

/** Langue de l'interface : français (défaut) ou arabe classique (RTL). */
object I18n {
    fun isArabic(c: Context): Boolean = Prefs.language(c) == "ar"

    fun t(c: Context, fr: String, ar: String): String = if (isArabic(c)) ar else fr

    fun locale(c: Context): Locale =
        if (isArabic(c)) Locale("ar") else Locale.FRANCE
}
