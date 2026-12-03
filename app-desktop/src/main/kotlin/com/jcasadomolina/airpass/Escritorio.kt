package com.jcasadomolina.airpass

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import kotlinx.coroutines.CancellationException
import com.jcasadomolina.airpass.core.Almacen
import java.nio.file.Path
import com.jcasadomolina.airpass.core.AlmacenWebDav
import com.jcasadomolina.airpass.core.AlmacenFichero
import com.jcasadomolina.airpass.core.Destino
import com.jcasadomolina.airpass.core.guardarEn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.jcasadomolina.airpass.core.BaseDeDatos
import com.jcasadomolina.airpass.core.ClaveIncorrectaException
import com.jcasadomolina.airpass.core.DesbloqueoRapido
import com.jcasadomolina.airpass.core.Entrada
import com.jcasadomolina.airpass.core.FicheroManipuladoException
import com.jcasadomolina.airpass.core.Grupo
import com.jcasadomolina.airpass.core.abrirKdbx
import com.jcasadomolina.airpass.core.crearKdbx
import com.jcasadomolina.airpass.core.exportarCsv
import com.jcasadomolina.airpass.core.importarCsv
import com.jcasadomolina.airpass.core.huellaDe
import com.jcasadomolina.airpass.core.anadirEntrada
import com.jcasadomolina.airpass.core.borrarEntrada
import com.jcasadomolina.airpass.core.guardarEnFichero
import com.jcasadomolina.airpass.core.modificarEntrada
import com.jcasadomolina.airpass.core.restaurarVersionAnterior
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// `destinos` son los sitios donde se guarda la base, cada uno con la huella de lo último que AirPass leyó o escribió;
// el primero es el principal. `pendientes` son las copias en WebDAV que esperan la contraseña del servidor; null cuando
// ya se han atendido.
private class Sesion(
    val base: BaseDeDatos,
    val nombre: String,
    var rapido: DesbloqueoRapido?,
    val destinos: MutableList<Destino>,
    var pendientes: List<DatosWebDav>?,
)

/** Cómo se recuerda un sitio de guardado: «f:» y la ruta de un fichero, o los datos de un servidor WebDAV. */
private fun sitioDe(almacen: Almacen): String = if (almacen is AlmacenWebDav) almacen.datos().comoSitio() else "f:" + almacen.descripcion

/** Recuerda el sitio principal como última base y el resto como sus copias. */
private fun recordarSitios(destinos: List<Destino>) {
    val principal = destinos.first().almacen
    if (principal is AlmacenWebDav) UltimaBase.recordarWebDav(principal.datos()) else UltimaBase.recordar(File(principal.descripcion))
    val sitios = destinos.map { sitioDe(it.almacen) }
    UltimaBase.recordarCopias(sitios.first(), sitios.drop(1))
}

// `pideSalir` llega a true cuando el usuario cierra la ventana. La aplicación no sale
// hasta que se llama a `alSalir`, para poder avisar si hay cambios sin guardar.
@Composable
fun Escritorio(pideSalir: Boolean, alSalir: () -> Unit, alCancelarSalida: () -> Unit) {
    TemaAirPass {
        Box(modifier = Modifier.fillMaxSize()) {
            var sesion by remember { mutableStateOf<Sesion?>(null) }
            var sinGuardar by remember { mutableStateOf(false) }
            var bloqueada by remember { mutableStateOf(false) }
            var motivo by remember { mutableStateOf<String?>(null) }
            // Acción que espera a que el usuario confirme que descarta sus cambios.
            var pendiente by remember { mutableStateOf<(() -> Unit)?>(null) }
            val inactividad = remember { Inactividad() }
            var minutosBloqueo by remember { mutableStateOf(UltimaBase.minutosBloqueo()) }

            // Cualquier pulsación o movimiento en una ventana de AirPass, también en sus diálogos, cuenta como actividad.
            DisposableEffect(Unit) {
                val oyente = AWTEventListener { inactividad.actividad() }
                val eventos = AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK
                Toolkit.getDefaultToolkit().addAWTEventListener(oyente, eventos)
                onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(oyente) }
            }

            fun cerrarSesion() {
                Portapapeles.borrar()
                sesion?.rapido?.olvidar()
                sesion?.destinos?.forEach { (it.almacen as? AlmacenWebDav)?.servidor?.olvidar() }
                sesion?.base?.borrarSecretos()
                sesion = null
                sinGuardar = false
                bloqueada = false
            }

            fun intentar(accion: () -> Unit) {
                if (sinGuardar) pendiente = accion else accion()
            }

            fun bloquear() {
                val rapido = sesion?.rapido
                if (rapido == null) {
                    intentar { cerrarSesion() }
                    return
                }
                Portapapeles.borrar()
                rapido.bloquear()
                bloqueada = true
            }

            fun bloquearPorInactividad() {
                pendiente = null
                if (sesion?.rapido != null) {
                    bloquear()
                } else {
                    motivo = "AirPass se ha bloqueado tras ${if (minutosBloqueo == 1) "1 minuto" else "$minutosBloqueo minutos"} sin uso."
                    cerrarSesion()
                }
            }

            LaunchedEffect(pideSalir) {
                if (pideSalir) intentar { cerrarSesion(); alSalir() }
            }

            val abierta = sesion
            if (abierta == null) {
                PantallaAbrir(motivo = motivo, alAbrir = { base, nombre, rapido, destino ->
                    motivo = null
                    val copias = UltimaBase.copias(sitioDe(destino.almacen))
                    val ficheros = copias.filter { it.startsWith("f:") }.map { Destino(AlmacenFichero(Path.of(it.drop(2))), null) }
                    sesion = Sesion(base, nombre, rapido, (listOf(destino) + ficheros).toMutableList(), copias.mapNotNull(::webDavDe))
                })
            } else if (bloqueada) {
                PantallaDesbloqueoRapido(
                    rapido = checkNotNull(abierta.rapido),
                    sinGuardar = sinGuardar,
                    alDesbloquear = { bloqueada = false },
                    alCerrar = {
                        motivo = it
                        cerrarSesion()
                    },
                )
            } else {
                PantallaEntradas(
                    sesion = abierta,
                    sinGuardar = sinGuardar,
                    alCambiar = { sinGuardar = true },
                    alGuardar = { sinGuardar = false },
                    alBloquear = { bloquear() },
                    inactividad = inactividad,
                    minutosBloqueo = minutosBloqueo,
                    alCambiarMinutos = {
                        minutosBloqueo = it
                        UltimaBase.recordarMinutosBloqueo(it)
                    },
                    alBloquearPorInactividad = { bloquearPorInactividad() },
                )
            }

            pendiente?.let { accion ->
                AlertDialog(
                    onDismissRequest = { pendiente = null; alCancelarSalida() },
                    title = { Text("Hay cambios sin guardar") },
                    text = { Text("Si continúas, los cambios hechos desde el último guardado se perderán.") },
                    confirmButton = {
                        TextButton(onClick = { pendiente = null; accion() }) { Text("Descartar cambios") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendiente = null; alCancelarSalida() }) { Text("Cancelar") }
                    },
                )
            }
        }
    }
}

private fun elegirFichero(titulo: String = "Elegir base de datos", filtro: String = "*.kdbx", directorio: File? = null): File? {
    val dialogo = FileDialog(null as Frame?, titulo, FileDialog.LOAD)
    dialogo.file = filtro
    if (directorio != null) dialogo.directory = directorio.absolutePath
    dialogo.isVisible = true
    return dialogo.file?.let { File(dialogo.directory, it) }
}

private fun elegirDestino(titulo: String, nombre: String, extension: String = ".kdbx", directorio: File? = null): File? {
    val dialogo = FileDialog(null as Frame?, titulo, FileDialog.SAVE)
    dialogo.file = nombre
    if (directorio != null) dialogo.directory = directorio.absolutePath
    dialogo.isVisible = true
    val nombre = dialogo.file ?: return null
    return File(dialogo.directory, if (nombre.endsWith(extension, ignoreCase = true)) nombre else "$nombre$extension")
}

/**
 * Pantalla de apertura del escritorio. La base puede ser un fichero (también en la carpeta de Drive, OneDrive o
 * Dropbox) o un fichero de un servidor WebDAV (`remoto`). Si la última fue de WebDAV, pide enseguida la contraseña del
 * servidor, que nunca se guarda.
 */
@Composable
private fun PantallaAbrir(motivo: String?, alAbrir: (BaseDeDatos, String, DesbloqueoRapido?, Destino) -> Unit) {
    var fichero by remember { mutableStateOf(UltimaBase.leer()) }
    val recordadoWebDav = remember { if (fichero == null) UltimaBase.leerWebDav() else null }
    var remoto by remember { mutableStateOf<AlmacenWebDav?>(null) }
    var error by remember { mutableStateOf(motivo) }
    var estado by remember { mutableStateOf(EstadoAccion.Reposo) }
    var nuevaEn by remember { mutableStateOf<File?>(null) }
    var nuevaRemota by remember { mutableStateOf<AlmacenWebDav?>(null) }
    // El asistente de servicios abierto: true para crear una base, false para elegir una; null, cerrado.
    var asistente by remember { mutableStateOf<Boolean?>(null) }
    // El diálogo de WebDAV abierto, con el mismo significado.
    var webdav by remember { mutableStateOf(if (recordadoWebDav != null) false else null) }
    val ambito = rememberCoroutineScope()

    fun lanzar(caracteres: CharArray, accion: suspend () -> Unit) {
        error = null
        estado = EstadoAccion.Trabajando
        ambito.launch {
            try {
                accion()
            } catch (e: ClaveIncorrectaException) {
                error = "La contraseña no es correcta o el fichero ha sido manipulado."
            } catch (e: FicheroManipuladoException) {
                error = "El contenido del fichero ha sido modificado o está dañado."
            } catch (e: IllegalArgumentException) {
                error = "No se puede abrir el fichero. ${e.message}"
            } catch (e: IOException) {
                error = e.message ?: "No se puede leer el fichero."
            } finally {
                caracteres.fill('\u0000')
                if (estado == EstadoAccion.Trabajando) estado = EstadoAccion.Reposo
            }
        }
    }

    suspend fun entrar(base: BaseDeDatos, nombre: String, caracteres: CharArray, destino: Destino) {
        val codigo = UltimaBase.caracteresRapido()?.let { DesbloqueoRapido.desde(caracteres, it) }
        estado = EstadoAccion.Hecho
        delay(650)
        alAbrir(base, nombre, codigo, destino)
    }

    fun crear(destino: File, caracteres: CharArray) {
        nuevaEn = null
        lanzar(caracteres) {
            val base = crearKdbx(destino.nameWithoutExtension, caracteres)
            // Guardar deriva la clave con Argon2, y eso tarda: fuera del hilo de la interfaz.
            val datos = withContext(Dispatchers.IO) { guardarEnFichero(base, destino.toPath()) }
            fichero = destino
            UltimaBase.recordar(destino)
            entrar(base, destino.name, caracteres, Destino(AlmacenFichero(destino.toPath()), huellaDe(datos)))
        }
    }

    fun crearRemota(almacen: AlmacenWebDav, caracteres: CharArray) {
        nuevaRemota = null
        lanzar(caracteres) {
            val base = crearKdbx(almacen.nombre.removeSuffix(".kdbx"), caracteres)
            val destino = Destino(almacen, null)
            withContext(Dispatchers.IO) { base.guardarEn(listOf(destino), escribirSiempre = true) }
            remoto = almacen
            UltimaBase.recordarWebDav(almacen.datos())
            entrar(base, almacen.nombre, caracteres, destino)
        }
    }

    fun abrir(caracteres: CharArray) {
        val enServidor = remoto
        val elegido = fichero
        if (enServidor == null && elegido == null) {
            caracteres.fill('\u0000')
            if (recordadoWebDav != null) webdav = false
            return
        }
        lanzar(caracteres) {
            // La derivación de la clave tarda a propósito: fuera del hilo de la interfaz.
            val datos = withContext(Dispatchers.IO) {
                enServidor?.let { it.leer() ?: throw IOException("El fichero ya no está en el servidor.") } ?: checkNotNull(elegido).readBytes()
            }
            val base = withContext(Dispatchers.IO) { abrirKdbx(datos, caracteres) }
            if (enServidor != null) {
                UltimaBase.recordarWebDav(enServidor.datos())
                entrar(base, enServidor.nombre, caracteres, Destino(enServidor, huellaDe(datos)))
            } else {
                val local = checkNotNull(elegido)
                UltimaBase.recordar(local)
                entrar(base, local.name, caracteres, Destino(AlmacenFichero(local.toPath()), huellaDe(datos)))
            }
        }
    }

    PantallaApertura(
        fichero = remoto?.nombre ?: fichero?.name ?: recordadoWebDav?.fichero,
        ruta = remoto?.descripcion ?: fichero?.parent ?: recordadoWebDav?.carpeta,
        estado = estado,
        error = error,
        alElegir = { asistente = false },
        alAbrir = ::abrir,
        alCrear = { asistente = true },
    )

    asistente?.let { crearNueva ->
        DialogoServicios(
            titulo = if (crearNueva) "¿Dónde quieres crear la base?" else "¿Dónde está tu base?",
            opciones = remember { opcionesServicios() },
            alElegir = { servicio ->
                asistente = null
                val carpeta = carpetaDe(servicio)
                when {
                    servicio == Servicio.WEBDAV -> webdav = crearNueva
                    crearNueva -> elegirDestino("Crear base de datos", "AirPass.kdbx", directorio = carpeta)?.let { nuevaEn = it }
                    else -> elegirFichero(directorio = carpeta)?.let {
                        fichero = it
                        remoto?.servidor?.olvidar()
                        remoto = null
                        error = null
                    }
                }
            },
            alInstalar = ::descargarApp,
            alCancelar = { asistente = null },
        )
    }

    webdav?.let { crearNueva ->
        DialogoWebDav(
            crear = crearNueva,
            inicial = if (crearNueva) null else recordadoWebDav,
            alElegir = { almacen ->
                webdav = null
                error = null
                if (crearNueva) {
                    nuevaRemota = almacen
                } else {
                    remoto = almacen
                    fichero = null
                }
            },
            alCancelar = { webdav = null },
        )
    }

    nuevaEn?.let { destino ->
        DialogoNuevaBase(destino.absolutePath, alCrear = { crear(destino, it) }, alCancelar = { nuevaEn = null })
    }
    nuevaRemota?.let { almacen ->
        DialogoNuevaBase(almacen.descripcion, alCrear = { crearRemota(almacen, it) }, alCancelar = {
            almacen.servidor.olvidar()
            nuevaRemota = null
        })
    }
}

// Qué está editando el diálogo: una entrada existente, o una nueva dentro de `grupo`.
private class Edicion(val entrada: Entrada?, val grupo: Grupo? = null)

@Composable
private fun PantallaEntradas(
    sesion: Sesion,
    sinGuardar: Boolean,
    alCambiar: () -> Unit,
    alGuardar: () -> Unit,
    alBloquear: () -> Unit,
    inactividad: Inactividad,
    minutosBloqueo: Int,
    alCambiarMinutos: (Int) -> Unit,
    alBloquearPorInactividad: () -> Unit,
) {
    val base = sesion.base
    // Cada cambio en la base de datos suma uno, y eso hace que la lista se vuelva a leer.
    var version by remember { mutableIntStateOf(0) }
    val raiz = remember(version) { base.raiz }

    var aviso by remember { mutableStateOf(if (sesion.base.desdeKdbx3) AVISO_KDBX3 else null) }
    var error by remember { mutableStateOf<String?>(null) }
    var estadoGuardar by remember { mutableStateOf(EstadoAccion.Reposo) }
    val guardando = estadoGuardar == EstadoAccion.Trabajando
    var borradoPendiente by remember { mutableStateOf<Job?>(null) }
    var edicion by remember { mutableStateOf<Edicion?>(null) }
    var paraBorrar by remember { mutableStateOf<Entrada?>(null) }
    var detalle by remember { mutableStateOf<Entrada?>(null) }
    var opciones by remember { mutableStateOf(false) }
    var importando by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var qr by remember { mutableStateOf(false) }
    var rapido by remember { mutableStateOf(sesion.rapido) }
    var anadiendo by remember { mutableStateOf(false) }
    var pendientes by remember { mutableStateOf(sesion.pendientes) }
    var sitios by remember { mutableStateOf(sesion.destinos.map { it.almacen.descripcion }) }
    // La última edición mostrada, para que la pantalla siga pintándose mientras se desliza al cerrarse.
    val mostrada = remember { mutableStateOf<Edicion?>(null) }.apply { if (edicion != null) value = edicion }.value
    val ambito = rememberCoroutineScope()

    fun cambiado() {
        version++
        error = null
        alCambiar()
    }

    fun copiarContrasena(entrada: Entrada) {
        val contrasena = entrada.protegidos["Password"] ?: return
        Portapapeles.copiarSecreto(contrasena)
        aviso = "Contraseña copiada. Se borrará del portapapeles en $SEGUNDOS_HASTA_BORRAR segundos."
        // Una copia nueva reinicia la cuenta atrás.
        borradoPendiente?.cancel()
        borradoPendiente = ambito.launch {
            delay(SEGUNDOS_HASTA_BORRAR * 1000L)
            Portapapeles.borrar()
            aviso = null
        }
    }

    // La copia es la misma base cifrada con la misma contraseña, con su propia semilla y sal: no comparte claves.
    fun exportar() {
        if (guardando) return
        val destino = elegirDestino("Exportar una copia", "${base.raiz.nombre} (copia).kdbx") ?: return
        opciones = false
        error = null
        aviso = "Exportando la copia…"
        estadoGuardar = EstadoAccion.Trabajando
        ambito.launch {
            try {
                // Exportar vuelve a derivar la clave, y eso tarda: fuera del hilo de la interfaz.
                withContext(Dispatchers.IO) { guardarEnFichero(base, destino.toPath()) }
                aviso = "Copia guardada en ${destino.absolutePath}."
            } catch (e: Exception) {
                aviso = null
                error = "No se ha podido exportar la copia. ${e.message.orEmpty()}"
            } finally {
                estadoGuardar = EstadoAccion.Reposo
            }
        }
    }

    // El CSV va en claro: solo existe en memoria el tiempo justo y el aviso recuerda borrarlo.
    fun exportarCsv() {
        val destino = elegirDestino("Exportar a CSV", "${base.raiz.nombre}.csv", ".csv") ?: return
        opciones = false
        val datos = base.exportarCsv()
        try {
            Files.write(destino.toPath(), datos)
            aviso = "CSV guardado en ${destino.absolutePath}. Va sin cifrar: bórralo cuando termines."
        } catch (e: IOException) {
            error = "No se ha podido exportar el CSV. ${e.message.orEmpty()}"
        } finally {
            datos.fill(0)
        }
    }

    fun importarCsv() {
        val origen = elegirFichero("Importar un CSV", "*.csv") ?: return
        try {
            val datos = origen.readBytes()
            val resultado = try {
                base.importarCsv(datos)
            } finally {
                datos.fill(0)
            }
            opciones = false
            cambiado()
            aviso = resumenCsv(resultado, origen.name)
        } catch (e: IOException) {
            error = "No se puede leer ${origen.name}."
        } catch (e: IllegalArgumentException) {
            error = "No se puede importar ${origen.name}. ${e.message.orEmpty()}"
        }
    }

    fun importar() {
        val origen = elegirFichero() ?: return
        try {
            importando = origen.name to origen.readBytes()
        } catch (e: IOException) {
            error = "No se puede leer ${origen.name}."
        }
    }

    // Guardar y sincronizar son lo mismo: antes de escribir se lee el fichero y, si otro dispositivo lo cambió
    // (por ejemplo, Drive bajó una versión nueva), se fusionan sus cambios. Sincronizar solo escribe si hay algo nuevo.
    // Con `nuevo`, además añade ese sitio a la base; si no se puede escribir en él, no se queda.
    fun guardar(soloSiHayCambios: Boolean = false, antes: String? = null, nuevo: Destino? = null) {
        if (guardando) return
        if (nuevo != null && sesion.destinos.any { sitioDe(it.almacen) == sitioDe(nuevo.almacen) }) {
            error = "La base ya se guarda en ${nuevo.almacen.descripcion}."
            return
        }
        nuevo?.let { sesion.destinos += it }
        estadoGuardar = EstadoAccion.Trabajando
        error = null
        ambito.launch {
            try {
                // Leer, fusionar y derivar la clave tarda: fuera del hilo de la interfaz.
                val guardado = withContext(Dispatchers.IO) {
                    base.guardarEn(sesion.destinos, escribirSiempre = !soloSiHayCambios || sinGuardar)
                }
                val resultado = guardado.traido
                val escrito = guardado.escrito
                if (guardado.fallos.isNotEmpty()) error = "No se ha podido sincronizar con: ${guardado.fallos.joinToString("; ")}."
                val anadido = nuevo?.takeIf { n -> guardado.fallos.none { it.startsWith("${n.almacen.descripcion}: ") } }
                if (nuevo != null && anadido == null) sesion.destinos.remove(nuevo)
                if (anadido != null) recordarSitios(sesion.destinos)
                sitios = sesion.destinos.map { it.almacen.descripcion }
                if (resultado?.sinCambios == false) version++
                if (escrito) alGuardar()
                val traido = resumenSincronizacion(resultado)
                val delante = antes ?: anadido?.let { "Ahora también se guarda en ${it.almacen.descripcion}." }
                aviso = (delante?.let { "$it " } ?: "") + if (escrito) "Cambios guardados en ${sesion.nombre}. " + traido else traido
                estadoGuardar = EstadoAccion.Hecho
            } catch (e: ClaveIncorrectaException) {
                nuevo?.let { sesion.destinos.remove(it) }
                error = if (nuevo != null) {
                    "En ${nuevo.almacen.descripcion} hay una base con otra contraseña. No se ha añadido ese sitio."
                } else {
                    "El fichero se ha cambiado con otra contraseña desde otro dispositivo. No se ha guardado, para no " +
                        "perder esos cambios: bloquea y ábrelo con la contraseña nueva."
                }
                estadoGuardar = EstadoAccion.Reposo
                return@launch
            } catch (e: Exception) {
                nuevo?.let { sesion.destinos.remove(it) }
                error = "No se han podido guardar los cambios. El fichero no se ha modificado. ${e.message.orEmpty()}"
                estadoGuardar = EstadoAccion.Reposo
                return@launch
            }
            delay(1200)
            estadoGuardar = EstadoAccion.Reposo
        }
    }

    val sinGuardarAhora by rememberUpdatedState(sinGuardar)
    val minutosAhora by rememberUpdatedState(minutosBloqueo)

    // Bloqueo automático: si hay cambios sin guardar y no hay desbloqueo rápido que los conserve en memoria, los guarda
    // antes; si no puede, no bloquea para no perderlos, avisa y vuelve a contar.
    LaunchedEffect(Unit) {
        inactividad.actividad()
        while (true) {
            delay(1000)
            if (estadoGuardar == EstadoAccion.Trabajando || !inactividad.agotada(minutosAhora * 60_000L)) continue
            if (sinGuardarAhora && sesion.rapido == null) {
                try {
                    withContext(Dispatchers.IO) { base.guardarEn(sesion.destinos, escribirSiempre = true) }
                    alGuardar()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = "No se ha podido guardar para el bloqueo automático, así que AirPass sigue abierto. Guarda a mano. " +
                        e.message.orEmpty()
                    inactividad.actividad()
                    continue
                }
            }
            alBloquearPorInactividad()
            break
        }
    }

    fun siguienteCopia(resto: List<DatosWebDav>) {
        pendientes = resto
        sesion.pendientes = resto
    }

    LaunchedEffect(pendientes) {
        if (pendientes?.isEmpty() == true) {
            pendientes = null
            sesion.pendientes = null
            if (sesion.destinos.size > 1) guardar(soloSiHayCambios = true)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            CabeceraBase(
                titulo = sesion.nombre,
                subtitulo = (if (raiz.totalEntradas() == 1) "1 entrada" else "${raiz.totalEntradas()} entradas") +
                if (sinGuardar) " · cambios sin guardar" else "",
                aviso = aviso,
                error = error,
                ocupado = guardando,
                alSincronizar = { guardar(soloSiHayCambios = true) },
                alOpciones = { opciones = true },
                alBloquear = alBloquear,
            )
            NavegadorGrupos(
                base = base,
                raiz = raiz,
                habilitado = !guardando,
                alCambiar = { cambiado() },
                estadoGuardar = estadoGuardar,
                // Mientras se guarda no se edita: el documento se está leyendo en otro hilo.
                puedeGuardar = sinGuardar && !guardando,
                alGuardar = { guardar() },
                alAbrirEntrada = { detalle = it },
                alNuevaEntrada = { edicion = Edicion(null, it) },
                modifier = Modifier.fillMaxSize(),
                accionesEntrada = { entrada ->
                    Row {
                        if ("Password" in entrada.protegidos) {
                            TextButton(onClick = { copiarContrasena(entrada) }) { Text("Copiar contraseña") }
                        }
                        TextButton(onClick = { edicion = Edicion(entrada) }, enabled = !guardando) { Text("Editar") }
                        TextButton(onClick = { paraBorrar = entrada }, enabled = !guardando) { Text("Borrar") }
                    }
                },
            )
        }
        PantallaSuperpuesta(visible = edicion != null) {
            mostrada?.let { actual ->
                key(actual) {
                    PantallaEdicion(
                        entrada = actual.entrada,
                        alAceptar = { datos, contrasena ->
                            val existente = actual.entrada
                            if (existente == null) {
                                base.anadirEntrada(actual.grupo ?: base.raiz, datos, contrasena)
                            } else {
                                base.modificarEntrada(existente, datos, contrasena)
                            }
                            contrasena.fill('\u0000')
                            edicion = null
                            cambiado()
                        },
                        alCancelar = { edicion = null },
                    )
                }
            }
        }
        PantallaSuperpuesta(visible = opciones) {
            PantallaOpciones(
                base = base,
                rapido = rapido,
                alCambiarRapido = {
                    rapido = it
                    sesion.rapido = it
                    UltimaBase.recordarRapido(it?.caracteres)
                },
                minutosBloqueo = minutosBloqueo,
                alCambiarMinutos = alCambiarMinutos,
                alVolver = { opciones = false },
                alExportar = { exportar() },
                alImportar = { importar() },
                alExportarCsv = { exportarCsv() },
                alImportarCsv = { importarCsv() },
                extras = {
                    TarjetaSitios(
                        sitios = sitios,
                        habilitado = !guardando,
                        alAnadir = { anadiendo = true },
                        alHacerPrincipal = { i ->
                            sesion.destinos.add(0, sesion.destinos.removeAt(i))
                            recordarSitios(sesion.destinos)
                            sitios = sesion.destinos.map { it.almacen.descripcion }
                        },
                        alQuitar = { i ->
                            val quitado = sesion.destinos.removeAt(i)
                            (quitado.almacen as? AlmacenWebDav)?.servidor?.olvidar()
                            recordarSitios(sesion.destinos)
                            sitios = sesion.destinos.map { it.almacen.descripcion }
                            aviso = "Ya no se guarda en ${quitado.almacen.descripcion}. El fichero sigue allí."
                        },
                    )
                    TarjetaAcciones {
                        FilaAccion("Sincronizar con el móvil", "Muestra un código QR para que AirPass del móvil se conecte por la Wi-Fi.") { opciones = false; qr = true }
                    }
                },
            )
        }
    }

    if (anadiendo) {
        DialogoAnadirSitio(
            opciones = remember { opcionesServicios() },
            nombre = sesion.nombre,
            alFichero = { servicio ->
                anadiendo = false
                elegirDestino("Guardar otra copia", sesion.nombre, directorio = carpetaDe(servicio))?.let {
                    opciones = false
                    guardar(nuevo = Destino(AlmacenFichero(it.toPath()), null))
                }
            },
            alWebDav = {
                anadiendo = false
                opciones = false
                guardar(nuevo = Destino(it, null))
            },
            alInstalar = ::descargarApp,
            alCancelar = { anadiendo = false },
        )
    }

    pendientes?.let { lista ->
        DialogoCopiasWebDav(
            pendientes = lista,
            alConectar = {
                sesion.destinos += Destino(it, null)
                sitios = sesion.destinos.map { d -> d.almacen.descripcion }
                siguienteCopia(lista.drop(1))
            },
            alSaltar = {
                aviso = "Esta vez no se guardará la copia de ${it.fichero} en ${it.carpeta}."
                siguienteCopia(lista.drop(1))
            },
        )
    }

    if (qr) {
        DialogoQr(base) { resultado ->
            qr = false
            if (resultado != null) {
                if (!resultado.sinCambios) cambiado()
                val delMovil = if (resultado.sinCambios) "Sincronizado con el móvil." else "Del móvil: ${partesDelResumen(resultado).joinToString(", ")}."
                guardar(antes = delMovil)
            }
        }
    }

    importando?.let { (nombre, datos) ->
        DialogoImportar(base, nombre, datos) { resultado ->
            importando = null
            if (resultado != null && !resultado.sinCambios) {
                cambiado()
                aviso = "Importado de $nombre: ${partesDelResumen(resultado).joinToString(", ")}."
            }
        }
    }

    paraBorrar?.let { entrada ->
        AlertDialog(
            onDismissRequest = { paraBorrar = null },
            title = { Text("Borrar la entrada") },
            text = {
                Text(
                    "«${entrada.campos["Title"].orEmpty()}» se moverá a la papelera, o se eliminará si la " +
                        "base de datos no tiene papelera. El cambio no llega al fichero hasta que guardes.",
                )
            },
            confirmButton = {
                TextButton(onClick = { base.borrarEntrada(entrada); paraBorrar = null; cambiado() }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { paraBorrar = null }) { Text("Cancelar") } },
        )
    }
    detalle?.let { entrada ->
        DialogoDetalle(
            entrada = entrada,
            alCopiar = { copiarContrasena(entrada) },
            alEditar = {
                detalle = null
                edicion = Edicion(entrada)
            },
            alRestaurar = {
                base.restaurarVersionAnterior(entrada)
                detalle = null
                cambiado()
            },
            alCerrar = { detalle = null },
            alBorrar = {
                detalle = null
                paraBorrar = entrada
            },
        )
    }
}
