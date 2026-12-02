package com.jcasadomolina.airpass

import java.security.MessageDigest
import java.io.File
import java.util.prefs.Preferences

/**
 * Recuerda la ruta de la última base de datos abierta, en las preferencias del usuario
 * (en Windows, su rama del registro). Solo guarda la ruta, nunca la contraseña ni la clave.
 */
object UltimaBase {
    private const val CLAVE = "ultimaBase"
    private const val CLAVE_RAPIDO = "caracteresRapido"
    private const val CLAVE_BLOQUEO = "minutosBloqueo"
    private const val CLAVE_WEBDAV = "ultimaWebDav"
    private val preferencias = Preferences.userRoot().node("com/jcasadomolina/airpass")
    private val copias = preferencias.node("copias")

    /** Devuelve la última base abierta, o null si no hay ninguna o el fichero ya no existe. */
    fun leer(): File? = preferencias.get(CLAVE, null)?.let(::File)?.takeIf { it.isFile }

    /** Guarda la ruta absoluta del fichero que se acaba de abrir. */
    fun recordar(fichero: File) {
        preferencias.put(CLAVE, fichero.absolutePath)
        preferencias.remove(CLAVE_WEBDAV)
        preferencias.flush()
    }

    /** La última base, si estaba en un servidor WebDAV: carpeta, usuario y fichero. La contraseña nunca se guarda. */
    fun leerWebDav(): DatosWebDav? =
        preferencias.get(CLAVE_WEBDAV, null)?.split('\n')?.takeIf { it.size == 3 }?.let { DatosWebDav(it[0], it[1], it[2]) }

    /** Recuerda que la última base está en un servidor WebDAV, en lugar de un fichero. */
    fun recordarWebDav(datos: DatosWebDav) {
        preferencias.put(CLAVE_WEBDAV, listOf(datos.carpeta, datos.usuario, datos.fichero).joinToString("\n"))
        preferencias.remove(CLAVE)
        preferencias.flush()
    }

    /** Las copias recordadas de la base cuyo sitio principal es `principal`, como las guarda `recordarCopias`. */
    fun copias(principal: String): List<String> = separarSitios(copias.get(claveCopias(principal), null))

    /** Recuerda las copias de cada base por separado, para que sigan ahí aunque entre medias se abra otra base. */
    fun recordarCopias(principal: String, sitios: List<String>) {
        if (sitios.isEmpty()) copias.remove(claveCopias(principal)) else copias.put(claveCopias(principal), unirSitios(sitios))
        copias.flush()
    }

    /** Las preferencias de Java no admiten claves de más de 80 caracteres: se usa la huella SHA-256 del sitio. */
    private fun claveCopias(principal: String): String =
        MessageDigest.getInstance("SHA-256").digest(principal.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Tras cuántos minutos sin uso se bloquea AirPass. */
    fun minutosBloqueo(): Int = preferencias.getInt(CLAVE_BLOQUEO, MINUTOS_BLOQUEO_POR_DEFECTO).takeIf { it in MINUTOS_BLOQUEO } ?: MINUTOS_BLOQUEO_POR_DEFECTO

    /** Guarda tras cuántos minutos sin uso se bloquea AirPass. */
    fun recordarMinutosBloqueo(minutos: Int) {
        preferencias.putInt(CLAVE_BLOQUEO, minutos)
        preferencias.flush()
    }

    /** Cuántos caracteres usa el desbloqueo rápido, o null si está desactivado. Es solo la preferencia: el código vive en memoria. */
    fun caracteresRapido(): Int? = preferencias.getInt(CLAVE_RAPIDO, 0).takeIf { it in 1..16 }

    /** Guarda la preferencia del desbloqueo rápido para las próximas aperturas; null la desactiva. */
    fun recordarRapido(caracteres: Int?) {
        if (caracteres == null) preferencias.remove(CLAVE_RAPIDO) else preferencias.putInt(CLAVE_RAPIDO, caracteres)
        preferencias.flush()
    }
}
