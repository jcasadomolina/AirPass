package com.jcasadomolina.airpass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jcasadomolina.airpass.core.AlmacenWebDav
import com.jcasadomolina.airpass.core.ServidorWebDav
import com.jcasadomolina.airpass.core.carpetaWebDav
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lo que se recuerda de una base en WebDAV para la próxima vez: carpeta, usuario y fichero, nunca la contraseña. */
class DatosWebDav(val carpeta: String, val usuario: String, val fichero: String)

/** Los datos para recordar el fichero de un sitio WebDAV ya conectado. */
fun AlmacenWebDav.datos() = DatosWebDav(servidor.carpeta, servidor.usuario, nombre)

/**
 * Conecta con una carpeta WebDAV (Nextcloud u otro servidor) y elige un .kdbx de su lista o, si `crear`, el nombre de
 * uno nuevo. La contraseña del servidor solo vive en memoria; si se cancela, se borra. Con `inicial` rellena la
 * carpeta y el usuario recordados y, al conectar, elige solo el fichero de la última vez. Con `copia`, el fichero es una
 * copia de la base abierta: se conecta aunque aún no exista y, al crear, se admite un nombre que ya existe, porque al
 * guardar se juntan las dos.
 */
@Composable
fun DialogoWebDav(crear: Boolean, inicial: DatosWebDav?, alElegir: (AlmacenWebDav) -> Unit, alCancelar: () -> Unit, copia: Boolean = false) {
    var carpeta by remember { mutableStateOf(inicial?.carpeta ?: "https://") }
    var usuario by remember { mutableStateOf(inicial?.usuario.orEmpty()) }
    // shortcut: como en la apertura, el campo de Compose guarda la contraseña en un String.
    var contrasena by remember { mutableStateOf("") }
    var nombreNuevo by remember { mutableStateOf(inicial?.fichero?.takeIf { crear } ?: "AirPass.kdbx") }
    var servidor by remember { mutableStateOf<ServidorWebDav?>(null) }
    var ficheros by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var conectando by remember { mutableStateOf(false) }
    val ambito = rememberCoroutineScope()

    fun conectar() {
        val url = try {
            carpetaWebDav(carpeta)
        } catch (e: IllegalArgumentException) {
            error = e.message
            return
        }
        val nuevo = ServidorWebDav(url, usuario.trim(), contrasena.toCharArray())
        contrasena = ""
        error = null
        conectando = true
        ambito.launch {
            try {
                ficheros = withContext(Dispatchers.IO) { nuevo.listar() }
                servidor = nuevo
                val ultimo = inicial?.fichero
                if (!crear && ultimo != null && (copia || ultimo in ficheros)) alElegir(nuevo.almacen(ultimo))
            } catch (e: IOException) {
                nuevo.olvidar()
                error = e.message ?: "No se puede conectar con el servidor."
            } catch (e: IllegalArgumentException) {
                nuevo.olvidar()
                error = "El servidor ha respondido algo que no es WebDAV."
            } finally {
                conectando = false
            }
        }
    }

    fun cancelar() {
        servidor?.olvidar()
        alCancelar()
    }

    val nombreFinal = nombreNuevo.trim().let { if (it.endsWith(".kdbx", ignoreCase = true)) it else "$it.kdbx" }
    val conectado = servidor

    AlertDialog(
        onDismissRequest = { if (!conectando) cancelar() },
        title = {
            Text(
                when {
                    copia && crear -> "Guardar una copia en WebDAV"
                    copia -> "Conectar la copia en WebDAV"
                    crear -> "Crear en un servidor WebDAV"
                    else -> "Abrir de un servidor WebDAV"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    conectado == null -> {
                        Text(
                            "En Nextcloud, la dirección está en Archivos → Ajustes → WebDAV. Usa una contraseña de aplicación, " +
                                "que puedes revocar cuando quieras. No se guarda: se pide cada vez.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            carpeta,
                            { carpeta = it },
                            label = { Text("Dirección WebDAV de la carpeta") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(usuario, { usuario = it }, label = { Text("Usuario") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            contrasena,
                            { contrasena = it },
                            label = { Text("Contraseña del servidor") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (conectando) Text("Conectando…", style = MaterialTheme.typography.bodySmall)
                    }
                    crear -> {
                        Text("Conectado a ${conectado.host}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        OutlinedTextField(nombreNuevo, { nombreNuevo = it }, label = { Text("Nombre del fichero") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        when {
                            nombreFinal !in ficheros -> {}
                            copia -> Text(
                                "Ya hay un fichero con ese nombre: al guardar se juntará con esta base si tiene la misma contraseña.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> Text("Ya hay un fichero con ese nombre en la carpeta.", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    ficheros.isEmpty() -> Text("No hay ningún fichero .kdbx en esa carpeta.", color = MaterialTheme.colorScheme.onSurface)
                    else -> for (fichero in ficheros) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                .clickable { alElegir(conectado.almacen(fichero)) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(fichero, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                            Icon(Iconos.Siguiente, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            when {
                conectado == null -> TextButton(
                    onClick = { conectar() },
                    enabled = !conectando && usuario.isNotBlank() && contrasena.isNotEmpty(),
                ) { Text("Conectar") }
                crear -> TextButton(
                    onClick = { alElegir(conectado.almacen(nombreFinal)) },
                    enabled = nombreNuevo.isNotBlank() && (copia || nombreFinal !in ficheros),
                ) { Text(if (copia) "Guardar aquí" else "Crear aquí") }
            }
        },
        dismissButton = { TextButton(onClick = { cancelar() }, enabled = !conectando) { Text(if (copia && !crear) "Ahora no" else "Cancelar") } },
    )
}
