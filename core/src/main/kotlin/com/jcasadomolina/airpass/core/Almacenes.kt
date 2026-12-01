package com.jcasadomolina.airpass.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Un sitio donde está guardada la base: un fichero (también el de una carpeta que sincroniza Drive, OneDrive o
 * Dropbox), un documento del selector de Android o un servidor WebDAV. Solo sabe leer y escribir los bytes cifrados.
 */
interface Almacen {
    val descripcion: String

    /** El contenido actual, o null si todavía no existe. Lanza IOException si no se puede leer. */
    fun leer(): ByteArray?

    /** Sustituye el contenido. Lanza IOException si no se puede escribir. */
    fun escribir(datos: ByteArray)
}

/** Un fichero del disco, escrito de forma atómica. */
class AlmacenFichero(private val ruta: Path) : Almacen {
    override val descripcion: String get() = ruta.toAbsolutePath().toString()

    override fun leer(): ByteArray? = if (Files.exists(ruta)) Files.readAllBytes(ruta) else null

    override fun escribir(datos: ByteArray) = escribirAtomico(datos, ruta)
}

/**
 * Un sitio de la sesión y la huella de lo último que AirPass leyó o escribió en él; null si aún no se conoce, por
 * ejemplo en un sitio recién añadido. Si la huella cambia, otro dispositivo lo ha modificado.
 */
class Destino(val almacen: Almacen, huella: ByteArray?) {
    internal var huella: ByteArray? = huella
}

class ResultadoGuardado(val traido: ResultadoFusion?, val escrito: Boolean, val fallos: List<String>)

/** Suma dos resúmenes de fusión. */
private operator fun ResultadoFusion?.plus(otro: ResultadoFusion?): ResultadoFusion? = when {
    this == null -> otro
    otro == null -> this
    else -> ResultadoFusion(nuevas + otro.nuevas, actualizadas + otro.actualizadas, borradas + otro.borradas, gruposNuevos + otro.gruposNuevos)
}

/**
 * Guarda y sincroniza la base en todos sus sitios. Primero lee cada sitio y, si otro dispositivo lo cambió, fusiona
 * aquí sus cambios; después escribe el mismo resultado en todos, así que todos quedan iguales. Escribe si
 * `escribirSiempre`, si llegó algo nuevo o si algún sitio está vacío o desfasado. Un sitio que no se puede leer o
 * escribir se salta y se anota en `fallos`; se pondrá al día la próxima vez. Si ninguno se puede leer, lanza
 * IOException. Si un sitio tiene la base con otra contraseña, lanza ClaveIncorrectaException sin escribir en ninguno.
 */
fun BaseDeDatos.guardarEn(destinos: List<Destino>, escribirSiempre: Boolean): ResultadoGuardado {
    require(destinos.isNotEmpty()) { "La base no tiene ningún sitio donde guardarse" }
    val fallos = mutableListOf<String>()
    val leidos = destinos.mapNotNull { destino ->
        try {
            destino to destino.almacen.leer()
        } catch (e: IOException) {
            fallos += "${destino.almacen.descripcion}: ${e.message ?: e.javaClass.simpleName}"
            null
        }
    }
    if (leidos.isEmpty()) throw IOException("No se puede leer la base en ningún sitio. ${fallos.joinToString("; ")}")

    var traido: ResultadoFusion? = null
    for ((destino, actual) in leidos) {
        if (actual != null) traido = traido + fusionarSiCambio(actual, destino.huella ?: ByteArray(0))
    }
    // Un sitio vacío o recién añadido necesita la base completa. Si otro solo la reescribió sin aportar nada, basta
    // con anotar su huella: volver a escribir haría que la nube subiera el fichero una y otra vez.
    val desfasado = leidos.any { (destino, actual) -> actual == null || destino.huella == null }
    val escribir = escribirSiempre || traido?.sinCambios == false || desfasado
    if (!escribir) {
        for ((destino, actual) in leidos) destino.huella = huellaDe(checkNotNull(actual))
        return ResultadoGuardado(traido, false, fallos)
    }

    val datos = guardarVerificado(this)
    val huella = huellaDe(datos)
    var escritos = 0
    for ((destino, _) in leidos) {
        try {
            destino.almacen.escribir(datos)
            destino.huella = huella
            escritos++
        } catch (e: IOException) {
            fallos += "${destino.almacen.descripcion}: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    if (escritos == 0) throw IOException("No se ha podido escribir la base en ningún sitio. ${fallos.joinToString("; ")}")
    return ResultadoGuardado(traido, true, fallos)
}
