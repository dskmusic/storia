package com.dskmusic.storia.llm

/** Hora de inicio de cada trabajo (por clave): el cronómetro de la pantalla no se reinicia al salir y volver a entrar en composición (scroll, cambio de pantalla). */
object Timers {
    private val t = HashMap<String, Long>()
    @Synchronized fun start(key: String): Long = t.getOrPut(key) { System.currentTimeMillis() }
    @Synchronized fun stop(key: String) { t.remove(key) }
}
