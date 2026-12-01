package com.jcasadomolina.airpass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jcasadomolina.airpass.core.BaseDeDatos
import com.jcasadomolina.airpass.core.ResultadoFusion
import com.jcasadomolina.airpass.core.ServidorSync
import com.jcasadomolina.airpass.core.SincronizacionException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dibuja un código QR con ZXing: negro sobre blanco y con margen blanco, que es lo que necesitan las cámaras para
 * leerlo, también con el tema oscuro.
 */
@Composable
private fun CodigoQr(texto: String, tamano: Dp) {
    val matriz = remember(texto) {
        QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    }
    Box(Modifier.clip(MaterialTheme.shapes.medium).background(Color.White).padding(16.dp)) {
        Canvas(Modifier.size(tamano)) {
            val modulo = size.width / matriz.width
            for (y in 0 until matriz.height) {
                for (x in 0 until matriz.width) {
                    if (matriz.get(x, y)) drawRect(Color.Black, Offset(x * modulo, y * modulo), Size(modulo + 0.5f, modulo + 0.5f))
                }
            }
        }
    }
}

/**
 * Sincronización por QR, lado del ordenador. Abre la invitación, muestra su QR y espera al móvil en segundo plano. Al
 * cerrar el diálogo deja de escuchar y borra la clave, aunque nadie se haya conectado. `alTerminar` recibe lo que
 * llegó del móvil, o null si se canceló o falló.
 */
@Composable
fun DialogoQr(base: BaseDeDatos, alTerminar: (ResultadoFusion?) -> Unit) {
    val servidor = remember { runCatching { ServidorSync(base) } }
    var resultado by remember { mutableStateOf<ResultadoFusion?>(null) }
    var error by remember { mutableStateOf(servidor.exceptionOrNull()?.let { "No se puede abrir la conexión: ${it.message}" }) }

    DisposableEffect(Unit) { onDispose { servidor.getOrNull()?.close() } }
    LaunchedEffect(Unit) {
        val abierto = servidor.getOrNull() ?: return@LaunchedEffect
        try {
            resultado = withContext(Dispatchers.IO) { abierto.atender() }
        } catch (e: SocketTimeoutException) {
            error = "El código ha caducado sin que se conectara el móvil. Vuelve a intentarlo."
        } catch (e: SecurityException) {
            error = "Se ha conectado algo sin la clave del código. No se ha intercambiado nada; vuelve a intentarlo."
        } catch (e: SincronizacionException) {
            error = e.message
        } catch (e: SocketException) {
            // El diálogo se cerró y la conexión se cortó a propósito.
        } catch (e: IOException) {
            error = "Se ha perdido la conexión con el móvil. ${e.message.orEmpty()}"
        }
    }

    AlertDialog(
        onDismissRequest = { alTerminar(resultado) },
        title = { Text("Sincronizar con el móvil") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val hecho = resultado
                val invitacion = servidor.getOrNull()?.invitacion
                when {
                    hecho != null -> Text(
                        if (hecho.sinCambios) "Sincronizado. No había nada nuevo en el móvil."
                        else "Sincronizado. Del móvil: ${partesDelResumen(hecho).joinToString(", ")}.",
                    )
                    error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    invitacion != null -> {
                        CodigoQr(invitacion.comoTexto(), 220.dp)
                        Text(
                            "Esperando en ${invitacion.direcciones.joinToString(", ")}, puerto ${invitacion.puerto}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "En el móvil, abre esta base en AirPass y ve a Opciones → «Sincronizar con el ordenador». " +
                                "Los dos tenéis que estar en la misma red Wi-Fi. El código sirve una sola vez y caduca en 2 minutos.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "Si Windows pregunta, permite el acceso en redes privadas.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { alTerminar(resultado) }) { Text(if (resultado != null) "Cerrar" else "Cancelar") } },
    )
}
