package com.dskmusic.storia.data

import androidx.compose.runtime.mutableStateListOf
import java.security.MessageDigest
import java.security.SecureRandom

/** Contraseña de acceso a chats e historias: se guarda solo "sal:hash" (SHA-256 con sal). Es un bloqueo de acceso dentro de la app; los archivos no se cifran. */
object Locks {
    /** Elementos ya desbloqueados en esta sesión (se vacía al salir de la app). */
    val open = mutableStateListOf<String>()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hash(pw: String, salt: ByteArray): ByteArray { var d = salt + pw.toByteArray(Charsets.UTF_8); repeat(20_000) { d = sha(d) }; return d }

    /** Contraseña maestra: abre cualquier elemento protegido. Solo se guarda su hash (el repositorio es público). */
    private const val MASTER = "cc96190da0a6d497c91a0d11bd2b9fb5ebfbd77ff0c185a08d90f27c620b143d"

    fun make(pw: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(hash(pw, salt))
    }

    fun check(lock: String, pw: String): Boolean {
        if (hex(sha(("storia-master:" + pw).toByteArray(Charsets.UTF_8))) == MASTER) return true
        val p = lock.split(":")
        if (p.size != 2) return false
        return runCatching { MessageDigest.isEqual(unhex(p[1]), hash(pw, unhex(p[0]))) }.getOrDefault(false)
    }

    fun isOpen(id: String, lock: String) = lock.isEmpty() || id in open
}
