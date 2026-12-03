package com.jcasadomolina.airpass

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CancellationException
import com.jcasadomolina.airpass.core.Almacen
import com.jcasadomolina.airpass.core.AlmacenWebDav
import com.jcasadomolina.airpass.core.Destino
import com.jcasadomolina.airpass.core.guardarEn
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jcasadomolina.airpass.core.BaseDeDatos
import com.jcasadomolina.airpass.core.ClaveIncorrectaException
import com.jcasadomolina.airpass.core.DesbloqueoRapido
import com.jcasadomolina.airpass.core.Entrada
import com.jcasadomolina.airpass.core.FicheroManipuladoException
import com.jcasadomolina.airpass.core.Grupo
import com.jcasadomolina.airpass.core.abrirKdbx
import com.jcasadomolina.airpass.core.abrirKdbxConClave
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.jcasadomolina.airpass.core.SincronizacionException
import com.jcasadomolina.airpass.core.crearKdbx
import com.jcasadomolina.airpass.core.leerInvitacion
import com.jcasadomolina.airpass.core.sincronizarCon
import com.jcasadomolina.airpass.core.exportarCsv
import com.jcasadomolina.airpass.core.importarCsv
import com.jcasadomolina.airpass.core.huellaDe
import com.jcasadomolina.airpass.core.anadirEntrada
import com.jcasadomolina.airpass.core.borrarEntrada
import com.jcasadomolina.airpass.core.guardarVerificado
import com.jcasadomolina.airpass.core.modificarEntrada
import com.jcasadomolina.airpass.core.restaurarVersionAnterior
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// En Android no hay rutas: el fichero se identifica por una Uri que da el selector del sistema.
// `destinos` son los sitios donde se guarda la base, cada uno con la huella de lo último que AirPass leyó o escribió;
// el primero es el principal. `pendientes` son las copias en WebDAV que esperan la contraseña del servidor; null
// cuando ya se han atendido.
private const val PERMISO_RED_LOCAL = "android.permission.ACCESS_LOCAL_NETWORK"

private class SesionAndroid(
    val base: BaseDeDatos,
    // null si la base está en un servidor WebDAV.
    val uri: Uri?,
    val nombre: String,
    var rapido: DesbloqueoRapido?,
    val destinos: MutableList<Destino>,
    var pendientes: List<DatosWebDav>? = emptyList(),
)

@Composable
fun PantallaAndroid() {
    TemaAirPass {
        val inactividad = remember { Inactividad() }
        // shortcut: solo cuentan los toques en la ventana principal; escribir con el teclado o usar un diálogo durante
        // todo el tiempo de bloqueo no lo reinicia. Mirar también los cambios de texto si llega a molestar.
        Box(
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        inactividad.actividad()
                    }
                }
            },
        ) {
            val contexto = LocalContext.current
            val ambito = rememberCoroutineScope()
            var sesion by remember { mutableStateOf<SesionAndroid?>(null) }
            var borradoPendiente by remember { mutableStateOf<Job?>(null) }
            var sinGuardar by remember { mutableStateOf(false) }
            var bloqueada by remember { mutableStateOf(false) }
            var motivo by remember { mutableStateOf<String?>(null) }
            // Acción que espera a que el usuario confirme que descarta sus cambios.
            var pendiente by remember { mutableStateOf<(() -> Unit)?>(null) }
            var minutosBloqueo by remember { mutableStateOf(minutosBloqueo(contexto)) }

            fun cerrar() {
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
                    intentar { cerrar() }
                    return
                }
                rapido.bloquear()
                bloqueada = true
            }

            fun bloquearPorInactividad() {
                pendiente = null
                if (sesion?.rapido != null) {
                    bloquear()
                } else {
                    motivo = "AirPass se ha bloqueado tras ${if (minutosBloqueo == 1) "1 minuto" else "$minutosBloqueo minutos"} sin uso."
                    cerrar()
                }
            }

            // Con una base abierta, «atrás» bloquea en lugar de cerrar la app sin avisar.
            BackHandler(enabled = sesion != null && !bloqueada) { bloquear() }

            // La cuenta atrás vive aquí y no en la lista: bloquear no la cancela, y así lo
            // copiado se borra igual aunque la base de datos ya esté cerrada.
            fun copiar(secreto: ByteArray) {
                copiarSecreto(contexto, secreto)
                borradoPendiente?.cancel()
                borradoPendiente = ambito.launch {
                    delay(SEGUNDOS_HASTA_BORRAR * 1000L)
                    borrarPortapapeles(contexto)
                }
            }

            Box(modifier = Modifier.safeDrawingPadding()) {
                val abierta = sesion
                if (abierta == null) {
                    PantallaAbrir(motivo = motivo, alAbrir = {
                        motivo = null
                        sesion = it
                    })
                } else if (bloqueada) {
                    PantallaDesbloqueoRapido(
                        rapido = checkNotNull(abierta.rapido),
                        sinGuardar = sinGuardar,
                        alDesbloquear = { bloqueada = false },
                        alCerrar = {
                            motivo = it
                            cerrar()
                        },
                    )
                } else {
                    PantallaEntradas(
                        sesion = abierta,
                        sinGuardar = sinGuardar,
                        alCambiar = { sinGuardar = true },
                        alGuardar = { sinGuardar = false },
                        alCopiar = { copiar(it) },
                        alBloquear = { bloquear() },
                        inactividad = inactividad,
                        minutosBloqueo = minutosBloqueo,
                        alCambiarMinutos = {
                            minutosBloqueo = it
                            recordarMinutosBloqueo(contexto, it)
                        },
                        alBloquearPorInactividad = { bloquearPorInactividad() },
                    )
                }
            }

            pendiente?.let { accion ->
                AlertDialog(
                    onDismissRequest = { pendiente = null },
                    title = { Text("Hay cambios sin guardar") },
                    text = { Text("Si continúas, los cambios hechos desde el último guardado se perderán.") },
                    confirmButton = {
                        TextButton(onClick = { pendiente = null; accion() }) { Text("Descartar cambios") }
                    },
                    dismissButton = { TextButton(onClick = { pendiente = null }) { Text("Cancelar") } },
                )
            }
        }
    }
}

private fun nombreDe(contexto: Context, uri: Uri): String? =
    contexto.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

/** Un documento como sitio de guardado, descrito con la app que lo guarda (Drive, OneDrive…) y su nombre. */
private fun almacenDe(contexto: Context, uri: Uri): AlmacenUri {
    val gestor = contexto.packageManager
    val app = uri.authority?.let { gestor.resolveContentProvider(it, 0)?.loadLabel(gestor)?.toString() }
    val nombre = nombreDe(contexto, uri) ?: "Base de datos"
    return AlmacenUri(contexto.contentResolver, uri, if (app != null) "$app · $nombre" else nombre)
}

/** Cómo se recuerda un sitio de guardado: «u:» y la Uri de un documento, o los datos de un servidor WebDAV. */
private fun sitioDe(almacen: Almacen): String = if (almacen is AlmacenWebDav) almacen.datos().comoSitio() else "u:" + (almacen as AlmacenUri).uri

/** Recuerda las copias de la base y el sitio principal como última base. */
private fun recordarSitios(contexto: Context, destinos: List<Destino>) {
    val sitios = destinos.map { sitioDe(it.almacen) }
    recordarCopias(contexto, sitios.first(), sitios.drop(1))
    when (val principal = destinos.first().almacen) {
        is AlmacenWebDav -> recordarWebDav(contexto, principal.datos())
        is AlmacenUri -> recordarUltimaBase(contexto, principal.uri)
    }
}

@Composable
private fun PantallaAbrir(motivo: String?, alAbrir: (SesionAndroid) -> Unit) {
    val contexto = LocalContext.current
    var uri by remember { mutableStateOf(leerUltimaBase(contexto)) }
    var nombre by remember { mutableStateOf(uri?.let { nombreDe(contexto, it) }) }
    val recordadoWebDav = remember { if (uri == null) leerWebDav(contexto) else null }
    var remoto by remember { mutableStateOf<AlmacenWebDav?>(null) }
    var nuevaRemota by remember { mutableStateOf<AlmacenWebDav?>(null) }
    // El diálogo de WebDAV abierto: true para crear una base, false para elegir una; null, cerrado.
    var webdav by remember { mutableStateOf(if (recordadoWebDav != null) false else null) }
    var error by remember { mutableStateOf(motivo) }
    var estado by remember { mutableStateOf(EstadoAccion.Reposo) }
    val ambito = rememberCoroutineScope()
    var huella by remember(uri) { mutableStateOf(uri?.let { tieneHuella(contexto, it) } == true) }
    var nuevaEn by remember { mutableStateOf<Uri?>(null) }
    // El asistente de servicios abierto: true para crear una base, false para elegir una; null, cerrado.
    var asistente by remember { mutableStateOf<Boolean?>(null) }

    // El selector de documentos del sistema: AirPass solo recibe acceso al fichero elegido,
    // sin pedir permiso para leer todo el almacenamiento.
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { elegido ->
        if (elegido != null) {
            uri = elegido
            nombre = nombreDe(contexto, elegido)
            remoto?.servidor?.olvidar()
            remoto = null
            error = null
        }
    }

    // Crear documento: el usuario elige dónde, también en Drive u otra nube, y el sistema da permiso sobre ese fichero.
    val crearDocumento = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { creado ->
        if (creado != null) nuevaEn = creado
    }

    fun sitios(uri: Uri, datos: ByteArray) = mutableListOf(Destino(almacenDe(contexto, uri), huellaDe(datos)))

    suspend fun leerDatos(elegido: Uri): ByteArray = withContext(Dispatchers.IO) {
        contexto.contentResolver.openInputStream(elegido)?.use { it.readBytes() } ?: throw IOException("No se puede leer el fichero")
    }

    fun lanzar(accion: suspend () -> Unit) {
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
            } catch (e: GeneralSecurityException) {
                olvidarHuella(contexto)
                huella = false
                error = "La huella ya no es válida, por ejemplo porque se ha añadido otra al dispositivo. " +
                    "Abre con la contraseña y vuelve a activarla."
            } finally {
                if (estado == EstadoAccion.Trabajando) estado = EstadoAccion.Reposo
            }
        }
    }

    suspend fun entrar(sesion: SesionAndroid) {
        val enDocumento = sesion.uri
        if (enDocumento != null) recordarUltimaBase(contexto, enDocumento)
        (sesion.destinos.first().almacen as? AlmacenWebDav)?.let { recordarWebDav(contexto, it.datos()) }
        val copias = copias(contexto, sitioDe(sesion.destinos.first().almacen))
        sesion.destinos += copias.filter { it.startsWith("u:") }.map { Uri.parse(it.drop(2)) }
            .filter { tienePermiso(contexto, it) }
            .map { Destino(almacenDe(contexto, it), null) }
        sesion.pendientes = copias.mapNotNull(::webDavDe)
        estado = EstadoAccion.Hecho
        delay(650)
        alAbrir(sesion)
    }

    fun abrir(caracteres: CharArray) {
        val enServidor = remoto
        val elegido = uri
        if (enServidor == null && elegido == null) {
            caracteres.fill('\u0000')
            if (recordadoWebDav != null) webdav = false
            return
        }
        lanzar {
            try {
                // La derivación de la clave tarda a propósito: fuera del hilo de la interfaz.
                val datos = if (enServidor != null) {
                    withContext(Dispatchers.IO) { enServidor.leer() } ?: throw IOException("El fichero ya no está en el servidor.")
                } else {
                    leerDatos(checkNotNull(elegido))
                }
                val base = withContext(Dispatchers.IO) { abrirKdbx(datos, caracteres) }
                val codigo = caracteresRapido(contexto)?.let { DesbloqueoRapido.desde(caracteres, it) }
                if (enServidor != null) {
                    entrar(SesionAndroid(base, null, enServidor.nombre, codigo, mutableListOf(Destino(enServidor, huellaDe(datos)))))
                } else {
                    entrar(SesionAndroid(base, elegido, nombre ?: "Base de datos", codigo, sitios(checkNotNull(elegido), datos)))
                }
            } finally {
                caracteres.fill('\u0000')
            }
        }
    }

    fun crear(destino: Uri, caracteres: CharArray) {
        nuevaEn = null
        lanzar {
            try {
                val nombreNuevo = nombreDe(contexto, destino)
                val base = crearKdbx(nombreNuevo?.substringBeforeLast('.') ?: "AirPass", caracteres)
                // Guardar deriva la clave con Argon2, y eso tarda: fuera del hilo de la interfaz.
                val datos = withContext(Dispatchers.IO) {
                    guardarVerificado(base).also { escribirEnUri(contexto.contentResolver, destino, it) }
                }
                uri = destino
                nombre = nombreNuevo
                val codigo = caracteresRapido(contexto)?.let { DesbloqueoRapido.desde(caracteres, it) }
                entrar(SesionAndroid(base, destino, nombreNuevo ?: "Base de datos", codigo, sitios(destino, datos)))
            } finally {
                caracteres.fill('\u0000')
            }
        }
    }

    fun crearRemota(almacen: AlmacenWebDav, caracteres: CharArray) {
        nuevaRemota = null
        lanzar {
            try {
                val base = crearKdbx(almacen.nombre.removeSuffix(".kdbx"), caracteres)
                val destino = Destino(almacen, null)
                // Guardar deriva la clave con Argon2, y eso tarda: fuera del hilo de la interfaz.
                withContext(Dispatchers.IO) { base.guardarEn(listOf(destino), escribirSiempre = true) }
                remoto = almacen
                val codigo = caracteresRapido(contexto)?.let { DesbloqueoRapido.desde(caracteres, it) }
                entrar(SesionAndroid(base, null, almacen.nombre, codigo, mutableListOf(destino)))
            } finally {
                caracteres.fill('\u0000')
            }
        }
    }

    fun abrirConHuella() {
        val elegido = uri ?: return
        if (estado != EstadoAccion.Reposo || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        lanzar {
            val datos = leerDatos(elegido)
            val compuesta = leerHuella(contexto) ?: return@lanzar
            try {
                val base = withContext(Dispatchers.IO) { abrirKdbxConClave(datos, compuesta) }
                entrar(SesionAndroid(base, elegido, nombre ?: "Base de datos", null, sitios(elegido, datos)))
            } catch (e: ClaveIncorrectaException) {
                olvidarHuella(contexto)
                huella = false
                error = "La contraseña de la base ha cambiado desde que activaste la huella. Ábrela con la contraseña."
            }
        }
    }

    PantallaApertura(
        fichero = remoto?.nombre ?: nombre ?: uri?.let { "Base de datos" } ?: recordadoWebDav?.fichero,
        ruta = remoto?.descripcion ?: uri?.let(::rutaLegible) ?: recordadoWebDav?.carpeta,
        estado = estado,
        error = error,
        alElegir = { asistente = false },
        alAbrir = ::abrir,
        alCrear = { asistente = true },
        acciones = {
            if (huella && remoto == null && estado == EstadoAccion.Reposo) {
                OutlinedButton(onClick = { abrirConHuella() }) {
                    Icon(Iconos.Huella, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Abrir con huella")
                }
            }
        },
    )

    asistente?.let { crearNueva ->
        DialogoServicios(
            titulo = if (crearNueva) "¿Dónde quieres crear la base?" else "¿Dónde está tu base?",
            opciones = remember { opcionesServicios(contexto) },
            alElegir = { servicio ->
                asistente = null
                when {
                    servicio == Servicio.WEBDAV -> webdav = crearNueva
                    crearNueva -> crearDocumento.launch("AirPass.kdbx")
                    else -> elegir.launch(arrayOf("*/*"))
                }
            },
            alInstalar = { instalarApp(contexto, it) },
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
                    uri = null
                    nombre = null
                }
            },
            alCancelar = { webdav = null },
        )
    }

    nuevaEn?.let { destino ->
        DialogoNuevaBase(nombreDe(contexto, destino) ?: "el fichero elegido", alCrear = { crear(destino, it) }, alCancelar = { nuevaEn = null })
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
    sesion: SesionAndroid,
    sinGuardar: Boolean,
    alCambiar: () -> Unit,
    alGuardar: () -> Unit,
    alCopiar: (ByteArray) -> Unit,
    alBloquear: () -> Unit,
    inactividad: Inactividad,
    minutosBloqueo: Int,
    alCambiarMinutos: (Int) -> Unit,
    alBloquearPorInactividad: () -> Unit,
) {
    val contexto = LocalContext.current
    val base = sesion.base
    // Cada cambio en la base de datos suma uno, y eso hace que la lista se vuelva a leer.
    var version by remember { mutableIntStateOf(0) }
    val raiz = remember(sesion, version) { base.raiz }
    var detalle by remember { mutableStateOf<Entrada?>(null) }
    val biometria = remember { biometriaDisponible(contexto) }
    var huella by remember { mutableStateOf(sesion.uri?.let { tieneHuella(contexto, it) } == true) }
    var opciones by remember { mutableStateOf(false) }
    var importando by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var rapido by remember { mutableStateOf(sesion.rapido) }
    var anadiendo by remember { mutableStateOf(false) }
    var pendientes by remember { mutableStateOf(sesion.pendientes) }
    var sitios by remember { mutableStateOf(sesion.destinos.map { it.almacen.descripcion }) }
    var edicion by remember { mutableStateOf<Edicion?>(null) }
    // La última edición mostrada, para que la pantalla siga pintándose mientras se desliza al cerrarse.
    val mostrada = remember { mutableStateOf<Edicion?>(null) }.apply { if (edicion != null) value = edicion }.value
    var paraBorrar by remember { mutableStateOf<Entrada?>(null) }
    var estadoGuardar by remember { mutableStateOf(EstadoAccion.Reposo) }
    val guardando = estadoGuardar == EstadoAccion.Trabajando
    var aviso by remember { mutableStateOf(if (sesion.base.desdeKdbx3) AVISO_KDBX3 else null) }
    var error by remember { mutableStateOf<String?>(null) }
    val ambito = rememberCoroutineScope()

    fun cambiado() {
        version++
        aviso = null
        error = null
        alCambiar()
    }

    // La copia es la misma base cifrada con la misma contraseña, con su propia semilla y sal: no comparte claves.
    fun exportarA(destino: Uri) {
        if (guardando) return
        opciones = false
        error = null
        aviso = "Exportando la copia…"
        estadoGuardar = EstadoAccion.Trabajando
        ambito.launch {
            try {
                // Exportar vuelve a derivar la clave, y eso tarda: fuera del hilo de la interfaz.
                withContext(Dispatchers.IO) { escribirEnUri(contexto.contentResolver, destino, guardarVerificado(base)) }
                aviso = "Copia guardada en ${nombreDe(contexto, destino) ?: "el fichero elegido"}."
            } catch (e: Exception) {
                aviso = null
                error = "No se ha podido exportar la copia. ${e.message.orEmpty()}"
            } finally {
                estadoGuardar = EstadoAccion.Reposo
            }
        }
    }

    val elegirExportar = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destino ->
        if (destino != null) exportarA(destino)
    }
    val elegirImportar = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { origen ->
        if (origen != null) {
            val datos = runCatching { contexto.contentResolver.openInputStream(origen)?.use { it.readBytes() } }.getOrNull()
            if (datos == null) error = "No se puede leer el fichero." else importando = (nombreDe(contexto, origen) ?: "otra base") to datos
        }
    }

    fun exportar() = elegirExportar.launch("${base.raiz.nombre} (copia).kdbx")

    fun importar() = elegirImportar.launch(arrayOf("*/*"))

    // El CSV va en claro: solo existe en memoria el tiempo justo y el aviso recuerda borrarlo.
    val elegirExportarCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { destino ->
        if (destino != null) {
            opciones = false
            val datos = base.exportarCsv()
            ambito.launch {
                try {
                    withContext(Dispatchers.IO) {
                        contexto.contentResolver.openOutputStream(destino, "wt")?.use { it.write(datos) }
                            ?: throw IOException("No se puede escribir el fichero")
                    }
                    aviso = "CSV guardado en ${nombreDe(contexto, destino) ?: "el fichero elegido"}. Va sin cifrar: bórralo cuando termines."
                } catch (e: IOException) {
                    error = "No se ha podido exportar el CSV. ${e.message.orEmpty()}"
                } finally {
                    datos.fill(0)
                }
            }
        }
    }
    val elegirImportarCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { origen ->
        if (origen != null) {
            val nombreCsv = nombreDe(contexto, origen) ?: "el CSV"
            ambito.launch {
                try {
                    val datos = withContext(Dispatchers.IO) {
                        contexto.contentResolver.openInputStream(origen)?.use { it.readBytes() } ?: throw IOException("No se puede leer el fichero")
                    }
                    val resultado = try {
                        base.importarCsv(datos)
                    } finally {
                        datos.fill(0)
                    }
                    opciones = false
                    cambiado()
                    aviso = resumenCsv(resultado, nombreCsv)
                } catch (e: IOException) {
                    error = "No se puede leer $nombreCsv."
                } catch (e: IllegalArgumentException) {
                    error = "No se puede importar $nombreCsv. ${e.message.orEmpty()}"
                }
            }
        }
    }

    fun exportarCsv() = elegirExportarCsv.launch("${base.raiz.nombre}.csv")

    fun importarCsv() = elegirImportarCsv.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream"))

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
                if (anadido != null) recordarSitios(contexto, sesion.destinos)
                sitios = sesion.destinos.map { it.almacen.descripcion }
                if (resultado?.sinCambios == false) version++
                if (escrito) alGuardar()
                val traido = resumenSincronizacion(resultado)
                val delante = antes ?: anadido?.let { "Ahora también se guarda en ${it.almacen.descripcion}." }
                aviso = (delante?.let { "$it " } ?: "") + if (escrito) "Cambios guardados. " + traido else traido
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
                error = "No se han podido guardar los cambios. ${e.message.orEmpty()}"
                estadoGuardar = EstadoAccion.Reposo
                return@launch
            }
            delay(1200)
            estadoGuardar = EstadoAccion.Reposo
        }
    }

    val elegirCopia = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destino ->
        if (destino != null) {
            conservarPermiso(contexto, destino)
            opciones = false
            guardar(nuevo = Destino(almacenDe(contexto, destino), null))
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

    // Sincronización por QR, lado del móvil: el escáner de Google Play Services lee el código sin que AirPass tenga
    // permiso de cámara, y la conexión con el ordenador va en segundo plano.
    fun sincronizarPorQr(texto: String) {
        val invitacion = try {
            leerInvitacion(texto)
        } catch (e: IllegalArgumentException) {
            error = e.message
            return
        }
        if (guardando) return
        opciones = false
        error = null
        aviso = "Sincronizando con el ordenador…"
        estadoGuardar = EstadoAccion.Trabajando
        ambito.launch {
            try {
                val resultado = withContext(Dispatchers.IO) { base.sincronizarCon(invitacion) }
                estadoGuardar = EstadoAccion.Reposo
                if (!resultado.sinCambios) cambiado()
                val delOrdenador = if (resultado.sinCambios) "Sincronizado con el ordenador." else "Del ordenador: ${partesDelResumen(resultado).joinToString(", ")}."
                guardar(antes = delOrdenador)
            } catch (e: SincronizacionException) {
                aviso = null
                error = e.message
            } catch (e: SecurityException) {
                aviso = null
                error = "La conexión no es de confianza: el código no coincide. No se ha intercambiado nada."
            } catch (e: IOException) {
                aviso = null
                error = e.message ?: "Se ha perdido la conexión con el ordenador."
            } finally {
                if (estadoGuardar == EstadoAccion.Trabajando) estadoGuardar = EstadoAccion.Reposo
            }
        }
    }

    fun escanearQr() {
        val opcionesEscaner = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(contexto, opcionesEscaner).startScan()
            .addOnSuccessListener { codigo -> codigo.rawValue?.let(::sincronizarPorQr) }
            .addOnFailureListener { error = "No se puede usar el escáner de códigos: ${it.message.orEmpty()}" }
    }

    // Desde Android 17 (API 37), sin este permiso el sistema bloquea las conexiones a la red local y el ordenador
    // parece no existir. Se pide justo antes de usarlo, con la explicación del sistema.
    val pedirRedLocal = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        if (concedido) {
            escanearQr()
        } else {
            error = "Sin el permiso de dispositivos de la red local, AirPass no puede conectarse al ordenador. " +
                "Puedes darlo en Ajustes → Aplicaciones → AirPass → Permisos."
        }
    }

    fun escanearQrConPermiso() {
        val falta = Build.VERSION.SDK_INT >= 37 && contexto.checkSelfPermission(PERMISO_RED_LOCAL) != PackageManager.PERMISSION_GRANTED
        if (falta) pedirRedLocal.launch(PERMISO_RED_LOCAL) else escanearQr()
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
            )
        }

        detalle?.let { entrada ->
            DialogoDetalle(
                entrada = entrada,
                alCopiar = { entrada.protegidos["Password"]?.let(alCopiar) },
                alEditar = {
                    detalle = null
                    edicion = Edicion(entrada)
                },
                alBorrar = {
                    detalle = null
                    paraBorrar = entrada
                },
                alRestaurar = {
                    base.restaurarVersionAnterior(entrada)
                    detalle = null
                    cambiado()
                },
                alCerrar = { detalle = null },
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
                    recordarRapido(contexto, it?.caracteres)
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
                            recordarSitios(contexto, sesion.destinos)
                            sitios = sesion.destinos.map { it.almacen.descripcion }
                        },
                        alQuitar = { i ->
                            val quitado = sesion.destinos.removeAt(i)
                            (quitado.almacen as? AlmacenWebDav)?.servidor?.olvidar()
                            recordarSitios(contexto, sesion.destinos)
                            sitios = sesion.destinos.map { it.almacen.descripcion }
                            aviso = "Ya no se guarda en ${quitado.almacen.descripcion}. El fichero sigue allí."
                        },
                    )
                    TarjetaAcciones {
                        FilaAccion("Sincronizar con el ordenador", "Escanea el código QR que muestra AirPass en el ordenador, en la misma Wi-Fi.") { escanearQrConPermiso() }
                    }
                    if (biometria && sesion.uri != null) {
                        TarjetaDesplegable(
                            titulo = "Desbloqueo con huella",
                            desplegada = huella,
                            alCambiar = { encender ->
                                if (!encender) {
                                    olvidarHuella(contexto)
                                    huella = false
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    ambito.launch {
                                        val compuesta = base.copiaClaveCompuesta()
                                        try {
                                            huella = runCatching { sesion.uri?.let { guardarHuella(contexto, it, compuesta) } ?: false }.getOrDefault(false)
                                        } finally {
                                            compuesta.fill(0)
                                        }
                                    }
                                }
                            },
                            conInterruptor = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            NotaOpcion(
                                "Abre esta base con la huella desde la pantalla de apertura. Se desactiva sola si se añade " +
                                    "otra huella al dispositivo.",
                            )
                        }
                    }
                },
            )
        }
    }

    if (anadiendo) {
        DialogoAnadirSitio(
            opciones = remember { opcionesServicios(contexto) },
            nombre = sesion.nombre,
            alFichero = {
                anadiendo = false
                elegirCopia.launch(sesion.nombre)
            },
            alWebDav = {
                anadiendo = false
                opciones = false
                guardar(nuevo = Destino(it, null))
            },
            alInstalar = { instalarApp(contexto, it) },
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
}
