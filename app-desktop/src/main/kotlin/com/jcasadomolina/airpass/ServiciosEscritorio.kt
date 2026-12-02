package com.jcasadomolina.airpass

import java.awt.Desktop
import java.io.File
import java.net.URI

private val DESCARGAS = mapOf(
    Servicio.DRIVE to "https://www.google.com/drive/download/",
    Servicio.ONEDRIVE to "https://www.microsoft.com/microsoft-365/onedrive/download",
    Servicio.DROPBOX to "https://www.dropbox.com/install",
)

/** Carpeta de Dropbox según su propio fichero de configuración, info.json, que su app guarda en AppData. */
private fun carpetaDropbox(): File? =
    listOfNotNull(System.getenv("APPDATA"), System.getenv("LOCALAPPDATA"))
        .map { File(it, "Dropbox/info.json") }
        .firstOrNull { it.isFile }
        ?.let { runCatching { it.readText() }.getOrNull() }
        ?.let { Regex(""""path"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(it)?.groupValues?.get(1) }
        ?.replace("\\\\", "\\")
        ?.let(::File)
        ?.takeIf { it.isDirectory }

/**
 * Carpeta que sincroniza cada servicio en este ordenador, o null si su app no está instalada. Google Drive crea una
 * unidad con «Mi unidad» («My Drive» en inglés); OneDrive deja su ruta en una variable de entorno; Dropbox, en info.json.
 */
fun carpetaDe(servicio: Servicio): File? = when (servicio) {
    Servicio.DRIVE -> File.listRoots().flatMap { listOf(File(it, "Mi unidad"), File(it, "My Drive")) }.firstOrNull { it.isDirectory }
    Servicio.ONEDRIVE -> (System.getenv("OneDrive") ?: System.getenv("OneDriveConsumer"))?.let(::File)?.takeIf { it.isDirectory }
    Servicio.DROPBOX -> carpetaDropbox()
    Servicio.WEBDAV -> null
    Servicio.DISPOSITIVO -> File(System.getProperty("user.home"), "Documents").takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
}

/** El estado de cada servicio en este ordenador, para el asistente. */
fun opcionesServicios(): List<OpcionServicio> = Servicio.entries.map { servicio ->
    val carpeta = carpetaDe(servicio)
    when {
        servicio == Servicio.WEBDAV -> OpcionServicio(servicio, "Tu propio servidor, solo por https", true)
        carpeta != null -> OpcionServicio(servicio, carpeta.absolutePath, true)
        else -> OpcionServicio(servicio, "No encuentro su carpeta: instala ${servicio.nombre} para ordenador", false)
    }
}

/** Abre en el navegador la página oficial de descarga de la app de escritorio del servicio. */
fun descargarApp(servicio: Servicio) {
    val pagina = DESCARGAS[servicio] ?: return
    runCatching { Desktop.getDesktop().browse(URI(pagina)) }
}
