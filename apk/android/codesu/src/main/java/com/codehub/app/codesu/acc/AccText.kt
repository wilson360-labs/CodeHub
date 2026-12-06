package com.codehub.app.codesu.acc

import java.util.Locale

/** CodeHub is Spanish-first; English only when the device itself is in English. */
fun tr(es: String, en: String): String =
    if (Locale.getDefault().language.equals("en", true)) en else es
