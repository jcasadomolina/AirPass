package com.jcasadomolina.airpass

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jcasadomolina.airpass.core.AlmacenWebDav

private const val SEPARADOR = '\u001F'

/** El texto con el que se recuerda un sitio WebDAV entre los sitios de una base. La contraseña nunca va en él. */
fun DatosWebDav.comoSitio(): String = "w:" + listOf(carpeta, usuario, fichero).joinToString("\n")

/** Los datos de un sitio WebDAV recordado, o null si el sitio es de otro tipo. */
fun webDavDe(sitio: String): DatosWebDav? =
    sitio.takeIf { it.startsWith("w:") }?.drop(2)?.split('\n')?.takeIf { it.size == 3 }?.let { DatosWebDav(it[0], it[1], it[2]) }

/** Une los sitios recordados en un solo texto para guardarlos en las preferencias. */
fun unirSitios(sitios: List<String>): String = sitios.joinToString(SEPARADOR.toString())

/** Separa lo que guardó `unirSitios`. */
fun separarSitios(texto: String?): List<String> = texto?.split(SEPARADOR)?.filter { it.isNotEmpty() }.orEmpty()

/**
 * Tarjeta «Dónde se guarda» de Opciones. El primer sitio es el principal, el que AirPass abre al arrancar; los demás
 * son copias que se ponen al día cada vez que se guarda o sincroniza. Cambiar de servicio es añadir el nuevo,
 * hacerlo principal y quitar el anterior.
 */
@Composable
fun TarjetaSitios(sitios: List<String>, habilitado: Boolean, alAnadir: () -> Unit, alHacerPrincipal: (Int) -> Unit, alQuitar: (Int) -> Unit) {
    TarjetaAcciones {
        Text(
            "Dónde se guarda",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
        )
        NotaOpcion("La principal es la que se abre al arrancar. Al guardar o sincronizar, todas quedan iguales.")
        sitios.forEachIndexed { i, sitio ->
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (i == 0) "Principal" else "Copia",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(sitio, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (i > 0) {
                    TextButton(onClick = { alHacerPrincipal(i) }, enabled = habilitado) { Text("Principal") }
                    TextButton(onClick = { alQuitar(i) }, enabled = habilitado) { Text("Quitar") }
                }
            }
        }
        FilaAccion("Añadir otro sitio", "Guarda también una copia en otro servicio.") { if (habilitado) alAnadir() }
    }
}

/**
 * Elige dónde guardar otra copia de la base: primero el servicio y, si es WebDAV, la carpeta y el fichero. Para los
 * demás servicios, `alFichero` deja a la plataforma abrir su selector de ficheros.
 */
@Composable
fun DialogoAnadirSitio(
    opciones: List<OpcionServicio>,
    nombre: String,
    alFichero: (Servicio) -> Unit,
    alWebDav: (AlmacenWebDav) -> Unit,
    alInstalar: (Servicio) -> Unit,
    alCancelar: () -> Unit,
) {
    var webdav by remember { mutableStateOf(false) }
    if (webdav) {
        DialogoWebDav(crear = true, inicial = DatosWebDav("https://", "", nombre), alElegir = alWebDav, alCancelar = alCancelar, copia = true)
    } else {
        DialogoServicios(
            titulo = "¿Dónde quieres guardar otra copia?",
            opciones = opciones,
            alElegir = { if (it == Servicio.WEBDAV) webdav = true else alFichero(it) },
            alInstalar = alInstalar,
            alCancelar = alCancelar,
        )
    }
}

/**
 * Pide, una a una, la contraseña del servidor de las copias en WebDAV de la base recién abierta. Si se salta una, esa
 * copia no se pone al día en esta sesión.
 */
@Composable
fun DialogoCopiasWebDav(pendientes: List<DatosWebDav>, alConectar: (AlmacenWebDav) -> Unit, alSaltar: (DatosWebDav) -> Unit) {
    val datos = pendientes.firstOrNull() ?: return
    key(datos) {
        DialogoWebDav(crear = false, inicial = datos, alElegir = alConectar, alCancelar = { alSaltar(datos) }, copia = true)
    }
}
