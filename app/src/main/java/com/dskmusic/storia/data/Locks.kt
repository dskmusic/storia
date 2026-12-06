package com.dskmusic.storia.data

import androidx.compose.runtime.mutableStateListOf
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Contraseña de acceso a chats e historias: se guarda solo "sal:hash" (PBKDF2). Es un bloqueo de acceso dentro de la app; los archivos no se cifran. */
object Locks {
    /** Elementos ya desbloqueados en esta sesión (se vacía al salir de la app). */
    val open = mutableStateListOf<String>()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun hash(pw: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw.toCharArray(), salt, 30_000, 256)).encoded

    fun make(pw: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(hash(pw, salt))
    }

    fun check(lock: String, pw: String): Boolean = runCatching {
        val (s, h) = lock.split(":")
        MessageDigest.isEqual(unhex(h), hash(pw, unhex(s)))
    }.getOrDefault(false)

    fun isOpen(id: String, lock: String) = lock.isEmpty() || id in open
}
