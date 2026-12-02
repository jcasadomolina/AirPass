package com.jcasadomolina.airpass

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() = application {
    // Cerrar la ventana no sale directamente: Escritorio decide, por si hay cambios sin guardar.
    var pideSalir by remember { mutableStateOf(false) }
    Window(
        onCloseRequest = { pideSalir = true },
        title = "AirPass",
        icon = remember { BitmapPainter(Image.makeFromEncoded(checkNotNull(javaClass.getResourceAsStream("/airpass.png")).readBytes()).toComposeImageBitmap()) },
    ) {
        Escritorio(
            pideSalir = pideSalir,
            alSalir = ::exitApplication,
            alCancelarSalida = { pideSalir = false },
        )
    }
}
