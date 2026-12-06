package com.dskmusic.storia.llm

import androidx.compose.runtime.mutableStateListOf

/** Registro de pasos con su tiempo (m:ss desde el inicio) que la UI muestra como una pequeña consola. */
class Progress {
    val start = System.currentTimeMillis()
    val lines = mutableStateListOf<String>()
    fun add(text: String) {
        val s = (System.currentTimeMillis() - start) / 1000
        lines.add("%d:%02d  %s".format(s / 60, s % 60, text))
    }
}
