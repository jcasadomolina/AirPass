package com.jcasadomolina.airpass

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

private val PAQUETES = mapOf(
    Servicio.DRIVE to "com.google.android.apps.docs",
    Servicio.ONEDRIVE to "com.microsoft.skydrive",
    Servicio.DROPBOX to "com.dropbox.android",
)

/** true si la app está instalada. Android 11+ solo deja verla si el manifiesto la declara en <queries>. */
private fun instalada(contexto: Context, paquete: String): Boolean =
    try {
        contexto.packageManager.getPackageInfo(paquete, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

/**
 * El estado de cada servicio en este móvil, para el asistente. Si su app está instalada, el selector del sistema la
 * muestra en su menú lateral; AirPass no puede abrirlo directamente en ella, así que lo explica.
 */
fun opcionesServicios(contexto: Context): List<OpcionServicio> = Servicio.entries.map { servicio ->
    val paquete = PAQUETES[servicio]
    when {
        servicio == Servicio.WEBDAV -> OpcionServicio(servicio, "Tu propio servidor, solo por https", true)
        paquete == null -> OpcionServicio(servicio, "La memoria del teléfono u otra app de ficheros", true)
        instalada(contexto, paquete) -> OpcionServicio(servicio, "En el selector, elige «${servicio.nombre}» en el menú ☰", true)
        else -> OpcionServicio(servicio, "Su app no está instalada en este móvil", false)
    }
}

/** Abre la ficha de la app del servicio en Play Store, o en el navegador si no hay Play Store. */
fun instalarApp(contexto: Context, servicio: Servicio) {
    val paquete = PAQUETES[servicio] ?: return
    val tienda = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$paquete"))
    try {
        contexto.startActivity(tienda)
    } catch (e: ActivityNotFoundException) {
        contexto.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$paquete")))
    }
}
