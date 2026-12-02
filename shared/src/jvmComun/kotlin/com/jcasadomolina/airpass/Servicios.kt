package com.jcasadomolina.airpass

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class Servicio(val nombre: String) {
    DRIVE("Google Drive"),
    ONEDRIVE("OneDrive"),
    DROPBOX("Dropbox"),
    WEBDAV("Nextcloud u otro WebDAV"),
    DISPOSITIVO("Este dispositivo"),
}

/** Cómo está un servicio en esta plataforma: si se puede usar ya y una línea que lo explica. */
class OpcionServicio(val servicio: Servicio, val detalle: String, val disponible: Boolean)

/**
 * Asistente «Dónde está tu base»: lista los servicios con su estado en este dispositivo. Al pulsar uno disponible
 * llama a `alElegir`; si no lo está, ofrece instalar su app con `alInstalar`. Cada plataforma decide qué significa
 * cada servicio: en el escritorio, una carpeta sincronizada; en Android, el selector del sistema.
 */
@Composable
fun DialogoServicios(
    titulo: String,
    opciones: List<OpcionServicio>,
    alElegir: (Servicio) -> Unit,
    alInstalar: (Servicio) -> Unit,
    alCancelar: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text(titulo) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "AirPass guarda la base como un fichero cifrado: el servicio solo ve datos cifrados.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                for (opcion in opciones) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .clickable { if (opcion.disponible) alElegir(opcion.servicio) else alInstalar(opcion.servicio) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(if (opcion.servicio == Servicio.DISPOSITIVO) Iconos.Carpeta else Iconos.Nube, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                opcion.servicio.nombre,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(opcion.detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (opcion.disponible) {
                            Icon(Iconos.Siguiente, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("Instalar", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = alCancelar) { Text("Cancelar") } },
    )
}
