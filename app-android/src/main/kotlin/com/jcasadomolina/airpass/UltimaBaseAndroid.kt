package com.jcasadomolina.airpass

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

private const val PREFERENCIAS = "airpass"
private const val CLAVE = "ultimaBase"
private const val CLAVE_RAPIDO = "caracteresRapido"
private const val CLAVE_BLOQUEO = "minutosBloqueo"
private const val CLAVE_WEBDAV = "ultimaWebDav"
private const val COPIAS = "airpass-copias"
private const val PERMISOS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

/**
 * Guarda la Uri de la base que se acaba de abrir y pide al sistema que conserve el permiso de
 * lectura y escritura sobre ella después de reiniciar. Libera el permiso de los documentos que ya no
 * usa ninguna base, para que AirPass solo tenga acceso a sus ficheros. Solo guarda la Uri, nunca la contraseña.
 */
fun recordarUltimaBase(contexto: Context, uri: Uri) {
    conservarPermiso(contexto, uri)
    liberarPermisosSinUso(contexto, uri)
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).edit().putString(CLAVE, uri.toString()).remove(CLAVE_WEBDAV).apply()
}

/** La última base, si estaba en un servidor WebDAV: carpeta, usuario y fichero. La contraseña nunca se guarda. */
fun leerWebDav(contexto: Context): DatosWebDav? =
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).getString(CLAVE_WEBDAV, null)
        ?.split('\n')?.takeIf { it.size == 3 }?.let { DatosWebDav(it[0], it[1], it[2]) }

/** Recuerda que la última base está en un servidor WebDAV y libera los permisos sobre documentos que ya no se usan. */
fun recordarWebDav(contexto: Context, datos: DatosWebDav) {
    liberarPermisosSinUso(contexto, null)
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).edit()
        .putString(CLAVE_WEBDAV, listOf(datos.carpeta, datos.usuario, datos.fichero).joinToString("\n")).remove(CLAVE).apply()
}

/** Pide al sistema que conserve el permiso de lectura y escritura sobre un documento después de reiniciar. */
fun conservarPermiso(contexto: Context, uri: Uri) {
    runCatching { contexto.contentResolver.takePersistableUriPermission(uri, PERMISOS) }
}

/** Si AirPass sigue teniendo permiso sobre un documento elegido en otra sesión. */
fun tienePermiso(contexto: Context, uri: Uri): Boolean =
    contexto.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

/** Libera los permisos de los documentos que no son la base principal ni una copia recordada de ninguna base. */
private fun liberarPermisosSinUso(contexto: Context, principal: Uri?) {
    val enUso = contexto.getSharedPreferences(COPIAS, Context.MODE_PRIVATE).all
        .flatMap { (clave, valor) -> separarSitios(valor as? String) + clave }
        .filter { it.startsWith("u:") }
        .map { Uri.parse(it.drop(2)) }
        .toSet() + listOfNotNull(principal)
    val resolver = contexto.contentResolver
    resolver.persistedUriPermissions
        .filter { it.uri !in enUso }
        .forEach { runCatching { resolver.releasePersistableUriPermission(it.uri, PERMISOS) } }
}

/** Las copias recordadas de la base cuyo sitio principal es `principal`, como las guarda `recordarCopias`. */
fun copias(contexto: Context, principal: String): List<String> =
    separarSitios(contexto.getSharedPreferences(COPIAS, Context.MODE_PRIVATE).getString(principal, null))

/** Recuerda las copias de cada base por separado, para que sigan ahí aunque entre medias se abra otra base. */
fun recordarCopias(contexto: Context, principal: String, sitios: List<String>) {
    val editor = contexto.getSharedPreferences(COPIAS, Context.MODE_PRIVATE).edit()
    if (sitios.isEmpty()) editor.remove(principal) else editor.putString(principal, unirSitios(sitios))
    editor.commit()
}

/** Devuelve la última base abierta, o null si no hay ninguna o el sistema ya no da acceso a ella. */
fun leerUltimaBase(contexto: Context): Uri? {
    val uri = contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).getString(CLAVE, null)?.let(Uri::parse)
    return uri?.takeIf { tienePermiso(contexto, it) }
}

/** Tras cuántos minutos sin uso se bloquea AirPass. */
fun minutosBloqueo(contexto: Context): Int =
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).getInt(CLAVE_BLOQUEO, MINUTOS_BLOQUEO_POR_DEFECTO)
        .takeIf { it in MINUTOS_BLOQUEO } ?: MINUTOS_BLOQUEO_POR_DEFECTO

/** Guarda tras cuántos minutos sin uso se bloquea AirPass. */
fun recordarMinutosBloqueo(contexto: Context, minutos: Int) {
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).edit().putInt(CLAVE_BLOQUEO, minutos).apply()
}

/** Cuántos caracteres usa el desbloqueo rápido, o null si está desactivado. Es solo la preferencia: el código vive en memoria. */
fun caracteresRapido(contexto: Context): Int? =
    contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).getInt(CLAVE_RAPIDO, 0).takeIf { it in 1..16 }

/** Guarda la preferencia del desbloqueo rápido para las próximas aperturas; null la desactiva. */
fun recordarRapido(contexto: Context, caracteres: Int?) {
    val editor = contexto.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).edit()
    if (caracteres == null) editor.remove(CLAVE_RAPIDO) else editor.putInt(CLAVE_RAPIDO, caracteres)
    editor.apply()
}

/**
 * Ruta legible de un documento elegido con el selector del sistema. Android no da rutas reales:
 * cuando el identificador del documento la contiene (por ejemplo «primary:Download/base.kdbx»),
 * devuelve la parte de la carpeta y el fichero; si no, null.
 */
fun rutaLegible(uri: Uri): String? =
    runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        ?.substringAfter(':', "")
        ?.takeIf { '/' in it }
