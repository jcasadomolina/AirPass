package com.jcasadomolina.airpass

import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import com.jcasadomolina.airpass.core.ClaveIncorrectaException
import com.jcasadomolina.airpass.core.FicheroManipuladoException
import com.jcasadomolina.airpass.core.ResultadoCsv
import com.jcasadomolina.airpass.core.ResultadoFusion
import com.jcasadomolina.airpass.core.abrirKdbx
import com.jcasadomolina.airpass.core.fusionar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jcasadomolina.airpass.core.BaseDeDatos
import com.jcasadomolina.airpass.core.DesbloqueoRapido

/** Texto secundario dentro de una tarjeta de opción, con el sangrado de las filas. */
@Composable
fun NotaOpcion(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
    )
}

/**
 * Pantalla de opciones de la base abierta. El desbloqueo rápido se activa con un interruptor que pide la contraseña
 * maestra y cuántos caracteres usar: AirPass la comprueba y prepara el código, porque la contraseña no se guarda.
 * `alCambiarRapido` recibe el desbloqueo nuevo o null para que la plataforma lo use y recuerde la preferencia.
 * `minutosBloqueo` es el tiempo sin uso tras el que AirPass se bloquea; `alCambiarMinutos` lo cambia.
 * `extras` añade opciones propias de la plataforma, como la huella en Android. `alExportar`, `alImportar`,
 * `alExportarCsv` y `alImportarCsv` piden a la plataforma el fichero de destino o de origen. Antes de exportar a CSV
 * se avisa de que el fichero irá sin cifrar.
 */
@Composable
fun PantallaOpciones(
    base: BaseDeDatos,
    rapido: DesbloqueoRapido?,
    alCambiarRapido: (DesbloqueoRapido?) -> Unit,
    minutosBloqueo: Int,
    alCambiarMinutos: (Int) -> Unit,
    alVolver: () -> Unit,
    alExportar: () -> Unit,
    alImportar: () -> Unit,
    alExportarCsv: () -> Unit,
    alImportarCsv: () -> Unit,
    extras: @Composable ColumnScope.() -> Unit = {},
) {
    var activando by remember { mutableStateOf(false) }
    var avisoCsv by remember { mutableStateOf(false) }
    var eligiendoMinutos by remember { mutableStateOf(false) }

    AtrasDelSistema(activo = true, alVolver = alVolver)

    Column(Modifier.fillMaxSize()) {
        BarraSuperior("Opciones", alVolver)
        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.widthIn(max = ANCHO_MAXIMO).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TarjetaDesplegable(
                    titulo = "Desbloqueo rápido",
                    desplegada = rapido != null,
                    alCambiar = { encender ->
                        if (encender) {
                            activando = true
                        } else {
                            rapido?.olvidar()
                            alCambiarRapido(null)
                        }
                    },
                    resumen = rapido?.let { "Últimos ${it.caracteres}" },
                    conInterruptor = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NotaOpcion(
                        "Al bloquear, basta con los últimos caracteres de la contraseña. Un solo intento; caduca a los " +
                            "${DesbloqueoRapido.CADUCIDAD_MINUTOS} minutos. Para cambiar cuántos caracteres, desactívalo y vuelve a activarlo.",
                    )
                }
                TarjetaDesplegable(
                    titulo = "Bloqueo automático",
                    desplegada = eligiendoMinutos,
                    alCambiar = { eligiendoMinutos = it },
                    resumen = "$minutosBloqueo min",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (n in MINUTOS_BLOQUEO) FilterChip(selected = n == minutosBloqueo, onClick = { alCambiarMinutos(n) }, label = { Text("$n") })
                    }
                    NotaOpcion(
                        "Si no usas AirPass durante esos minutos, se bloquea. Si hay cambios sin guardar y no tienes el " +
                            "desbloqueo rápido, primero los guarda.",
                    )
                }
                extras()
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(6.dp)) {
                        FilaAccion("Exportar una copia", "Guarda esta base, cifrada con la misma contraseña, en otro fichero.", alExportar)
                        FilaAccion("Importar otra base", "Añade a esta base las entradas y grupos de otro fichero .kdbx.", alImportar)
                        FilaAccion("Importar un CSV", "De KeePassXC, KeePass, Bitwarden, Chrome, Edge o Firefox.", alImportarCsv)
                        FilaAccion("Exportar a CSV", "Para llevar las contraseñas a otro programa. Va sin cifrar.") { avisoCsv = true }
                    }
                }
            }
        }
    }

    if (avisoCsv) {
        AlertDialog(
            onDismissRequest = { avisoCsv = false },
            title = { Text("Exportar sin cifrar") },
            text = {
                Text(
                    "El CSV no está cifrado: cualquiera que lo lea verá todas tus contraseñas. Guárdalo solo el tiempo " +
                        "necesario, no lo subas a la nube ni lo abras con una hoja de cálculo, y bórralo cuando termines.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    avisoCsv = false
                    alExportarCsv()
                }) { Text("Exportar") }
            },
            dismissButton = { TextButton(onClick = { avisoCsv = false }) { Text("Cancelar") } },
        )
    }

    if (activando) {
        DialogoActivarRapido(
            base = base,
            alActivar = {
                activando = false
                alCambiarRapido(it)
            },
            alCancelar = { activando = false },
        )
    }
}

/** Frase con lo que trajo un CSV, y el recordatorio de borrarlo porque va en claro. */
fun resumenCsv(resultado: ResultadoCsv, nombre: String): String {
    val importadas = if (resultado.importadas == 1) "1 entrada" else "${resultado.importadas} entradas"
    val repetidas = if (resultado.repetidas > 0) " (${resultado.repetidas} ya estaban)" else ""
    return "Importadas $importadas de $nombre$repetidas. Borra el CSV: tiene las contraseñas en claro."
}

/** Tarjeta blanca de Opciones que agrupa filas de acciones. */
@Composable
fun TarjetaAcciones(contenido: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(6.dp), content = contenido)
    }
}

/** Fila pulsable de una tarjeta de opciones: título, explicación corta debajo y flecha. */
@Composable
fun FilaAccion(titulo: String, explicacion: String, alPulsar: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = alPulsar)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(explicacion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Iconos.Siguiente, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Importa otra base dentro de `base`: pide su contraseña, la abre fuera del hilo de la interfaz porque derivar la
 * clave tarda, y fusiona sus entradas y grupos sin su papelera. Muestra qué se ha traído; `alTerminar` recibe el
 * resumen, o null si se canceló.
 */
@Composable
fun DialogoImportar(base: BaseDeDatos, nombre: String, datos: ByteArray, alTerminar: (ResultadoFusion?) -> Unit) {
    // shortcut: igual que la contraseña maestra, el campo de Compose guarda el texto en un String.
    var contrasena by remember { mutableStateOf("") }
    var estado by remember { mutableStateOf(EstadoAccion.Reposo) }
    var error by remember { mutableStateOf<String?>(null) }
    var resultado by remember { mutableStateOf<ResultadoFusion?>(null) }
    val ambito = rememberCoroutineScope()

    fun importar() {
        if (contrasena.isEmpty() || estado != EstadoAccion.Reposo) return
        val caracteres = contrasena.toCharArray()
        contrasena = ""
        error = null
        estado = EstadoAccion.Trabajando
        ambito.launch {
            try {
                val otra = withContext(Dispatchers.IO) { abrirKdbx(datos, caracteres) }
                try {
                    resultado = base.fusionar(otra, importando = true)
                } finally {
                    otra.borrarSecretos()
                }
                estado = EstadoAccion.Hecho
            } catch (e: ClaveIncorrectaException) {
                error = "La contraseña no es correcta o el fichero ha sido manipulado."
                estado = EstadoAccion.Reposo
            } catch (e: FicheroManipuladoException) {
                error = "El contenido del fichero ha sido modificado o está dañado."
                estado = EstadoAccion.Reposo
            } catch (e: IllegalArgumentException) {
                error = "No se puede importar el fichero. ${e.message.orEmpty()}"
                estado = EstadoAccion.Reposo
            } finally {
                caracteres.fill('\u0000')
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (estado != EstadoAccion.Trabajando) alTerminar(resultado) },
        title = { Text("Importar $nombre") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val hecho = resultado
                if (hecho != null) {
                    Text(
                        if (hecho.sinCambios) {
                            "No había nada nuevo que importar."
                        } else {
                            "Importado: ${partesDelResumen(hecho).joinToString(", ")}. Los cambios no llegan al fichero hasta que guardes."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        "Escribe la contraseña de esa base. Sus entradas y grupos se añadirán a esta; su papelera, no.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = contrasena,
                        onValueChange = {
                            contrasena = it
                            error = null
                        },
                        label = { Text("Contraseña de $nombre") },
                        singleLine = true,
                        enabled = estado == EstadoAccion.Reposo,
                        isError = error != null,
                        supportingText = { error?.let { Text(it) } },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { importar() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (estado == EstadoAccion.Trabajando) {
                        Text("Derivando la clave…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            if (resultado != null) {
                TextButton(onClick = { alTerminar(resultado) }) { Text("Cerrar") }
            } else {
                TextButton(onClick = { importar() }, enabled = contrasena.isNotEmpty() && estado == EstadoAccion.Reposo) { Text("Importar") }
            }
        },
        dismissButton = {
            if (resultado == null) {
                TextButton(onClick = { alTerminar(null) }, enabled = estado != EstadoAccion.Trabajando) { Text("Cancelar") }
            }
        },
    )
}

/**
 * Pide la contraseña maestra y cuántos caracteres usar para activar el desbloqueo rápido. Solo lo activa si la
 * contraseña es la de la base y es más larga que el código; la contraseña se borra al terminar.
 */
@Composable
private fun DialogoActivarRapido(base: BaseDeDatos, alActivar: (DesbloqueoRapido) -> Unit, alCancelar: () -> Unit) {
    // shortcut: igual que la contraseña maestra, el campo de Compose guarda el texto en un String.
    var contrasena by remember { mutableStateOf("") }
    var caracteres by remember { mutableStateOf(3) }
    var error by remember { mutableStateOf<String?>(null) }

    fun activar() {
        val texto = contrasena.toCharArray()
        contrasena = ""
        try {
            val correcta = base.comprobarContrasena(texto)
            val rapido = if (correcta) DesbloqueoRapido.desde(texto, caracteres) else null
            when {
                rapido != null -> alActivar(rapido)
                correcta -> error = "La contraseña debe tener más de $caracteres caracteres."
                else -> error = "La contraseña no es correcta."
            }
        } finally {
            texto.fill('\u0000')
        }
    }

    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text("Activar el desbloqueo rápido") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AirPass no guarda la contraseña maestra: escríbela para preparar el código.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Últimos", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    for (n in 3..6) FilterChip(selected = n == caracteres, onClick = { caracteres = n }, label = { Text("$n") })
                }
                OutlinedTextField(
                    value = contrasena,
                    onValueChange = {
                        contrasena = it
                        error = null
                    },
                    label = { Text("Contraseña maestra") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { activar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { activar() }, enabled = contrasena.isNotEmpty()) { Text("Activar") } },
        dismissButton = { TextButton(onClick = alCancelar) { Text("Cancelar") } },
    )
}
