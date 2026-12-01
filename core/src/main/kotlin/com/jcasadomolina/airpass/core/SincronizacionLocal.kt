package com.jcasadomolina.airpass.core

import com.jcasadomolina.airpass.crypto.aesGcmCifrar
import com.jcasadomolina.airpass.crypto.aesGcmDescifrar
import com.jcasadomolina.airpass.crypto.bytesAleatorios
import com.jcasadomolina.airpass.crypto.hkdfSha256
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.util.Base64

private val MAGIA = "AIRPASS-SYNC-1".toByteArray()
private const val MAX_MENSAJE = 64 * 1024 * 1024
private const val ESPERA_CONEXION_MS = 120_000
private const val ESPERA_DATOS_MS = 60_000
private const val ESPERA_CONECTAR_MS = 4_000
private const val CORRECTO: Byte = 0
private const val FALLO: Byte = 1

class SincronizacionException(mensaje: String) : Exception(mensaje)

class InvitacionSync internal constructor(val direcciones: List<String>, val puerto: Int, internal val clave: ByteArray) {
    /** El texto del QR: versión del protocolo, direcciones locales del ordenador, puerto y clave de un solo uso. */
    fun comoTexto(): String =
        "airpass://sync?v=1&h=${direcciones.joinToString(",")}&p=$puerto&k=${Base64.getUrlEncoder().withoutPadding().encodeToString(clave)}"
}

/** true si el texto es una dirección IPv4 escrita en números y de red local (o el propio equipo): nunca de Internet. */
private fun esDireccionLocal(texto: String): Boolean {
    if (!Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(texto)) return false
    val direccion = runCatching { InetAddress.getByName(texto) }.getOrNull() ?: return false
    return direccion.isSiteLocalAddress || direccion.isLinkLocalAddress || direccion.isLoopbackAddress
}

/**
 * Lee el texto de un QR de sincronización. El QR viene de la cámara, así que se valida todo: el esquema, la versión,
 * el puerto, una clave de 32 bytes y que las direcciones sean IPv4 de red local, para no conectar nunca a Internet.
 */
fun leerInvitacion(texto: String): InvitacionSync {
    val uri = runCatching { URI(texto.trim()) }.getOrNull()
    require(uri != null && uri.scheme == "airpass" && uri.host == "sync") { "El código no es de sincronización de AirPass." }
    val parametros = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    require(parametros["v"] == "1") { "El código es de otra versión de AirPass." }
    val puerto = requireNotNull(parametros["p"]?.toIntOrNull()?.takeIf { it in 1024..65535 }) { "El código no tiene un puerto válido." }
    val clave = requireNotNull(runCatching { Base64.getUrlDecoder().decode(parametros["k"]) }.getOrNull()?.takeIf { it.size == 32 }) {
        "El código no tiene una clave válida."
    }
    val direcciones = parametros["h"].orEmpty().split(',').filter(::esDireccionLocal)
    require(direcciones.isNotEmpty()) { "El código no tiene ninguna dirección de red local." }
    return InvitacionSync(direcciones, puerto, clave)
}

/**
 * Canal cifrado y autenticado sobre una conexión. Los dos lados se mandan un número aleatorio y derivan con HKDF, de la
 * clave del QR y esos números, una clave AES-256-GCM para cada sentido. Cada mensaje va con su longitud y un nonce que
 * es un contador: sin la clave no se puede leer ni falsificar nada, y un mensaje repetido u omitido se rechaza.
 */
private class Canal(conexion: Socket, clave: ByteArray, servidor: Boolean) {
    private val entrada = DataInputStream(conexion.getInputStream().buffered())
    private val salida = DataOutputStream(conexion.getOutputStream().buffered())
    private val claveEnvio: ByteArray
    private val claveRecibo: ByteArray
    private var enviados = 0L
    private var recibidos = 0L

    init {
        val propio = bytesAleatorios(32)
        val ajeno = ByteArray(32)
        if (servidor) {
            val magia = ByteArray(MAGIA.size).also { entrada.readFully(it) }
            if (!magia.contentEquals(MAGIA)) throw SincronizacionException("Quien se ha conectado no es AirPass.")
            entrada.readFully(ajeno)
            salida.write(propio)
        } else {
            salida.write(MAGIA)
            salida.write(propio)
            salida.flush()
            entrada.readFully(ajeno)
        }
        salida.flush()
        val (delCliente, delServidor) = if (servidor) ajeno to propio else propio to ajeno
        val claves = hkdfSha256(clave, delCliente + delServidor, MAGIA, 64)
        val clienteAServidor = claves.copyOfRange(0, 32)
        val servidorACliente = claves.copyOfRange(32, 64)
        claves.fill(0)
        claveEnvio = if (servidor) servidorACliente else clienteAServidor
        claveRecibo = if (servidor) clienteAServidor else servidorACliente
    }

    /** El nonce de 12 bytes: cuatro ceros y el número del mensaje. Nunca se repite con la misma clave. */
    private fun nonce(numero: Long) = ByteBuffer.allocate(12).putInt(0).putLong(numero).array()

    fun enviar(datos: ByteArray) {
        val cifrado = aesGcmCifrar(claveEnvio, nonce(enviados++), datos)
        salida.writeInt(cifrado.size)
        salida.write(cifrado)
        salida.flush()
    }

    fun recibir(): ByteArray {
        val longitud = entrada.readInt()
        if (longitud !in 16..MAX_MENSAJE + 16) throw SincronizacionException("Mensaje de tamaño no válido.")
        val cifrado = ByteArray(longitud).also { entrada.readFully(it) }
        return aesGcmDescifrar(claveRecibo, nonce(recibidos++), cifrado)
    }

    fun cerrar() {
        claveEnvio.fill(0)
        claveRecibo.fill(0)
    }
}

/** Abre los datos recibidos con la clave de esta base y los fusiona aquí. Si es otra base u otra contraseña, falla. */
private fun BaseDeDatos.fusionarRecibido(datos: ByteArray): ResultadoFusion {
    val otra = try {
        abrirKdbxConClave(datos, copiaClaveCompuesta())
    } catch (e: ClaveIncorrectaException) {
        throw SincronizacionException("El otro dispositivo tiene otra base o la misma con otra contraseña.")
    }
    try {
        return fusionar(otra)
    } finally {
        otra.borrarSecretos()
    }
}

/** Direcciones IPv4 de red local de este equipo, de los adaptadores activos que no son virtuales. */
private fun direccionesLocales(): List<String> =
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }
        .map { it.hostAddress }
        .ifEmpty { listOf("127.0.0.1") }

/**
 * Lado del ordenador. Al crearlo abre un puerto libre y prepara la invitación para el QR, con una clave nueva.
 * `atender` espera una sola conexión, recibe la base del móvil, la fusiona con esta y le devuelve el resultado.
 * Al cerrarlo deja de escuchar y borra la clave; hay que cerrarlo siempre, también si se cancela.
 */
class ServidorSync(private val base: BaseDeDatos) : Closeable {
    private val socket = ServerSocket(0).apply { soTimeout = ESPERA_CONEXION_MS }
    val invitacion = InvitacionSync(direccionesLocales(), socket.localPort, bytesAleatorios(32))

    /** Bloquea hasta que el móvil se conecta y termina el intercambio. Devuelve lo que llegó del móvil. */
    fun atender(): ResultadoFusion {
        socket.accept().use { conexion ->
            conexion.soTimeout = ESPERA_DATOS_MS
            val canal = Canal(conexion, invitacion.clave, servidor = true)
            try {
                val recibido = canal.recibir()
                val resultado = try {
                    base.fusionarRecibido(recibido)
                } catch (e: SincronizacionException) {
                    canal.enviar(byteArrayOf(FALLO) + e.message.orEmpty().toByteArray())
                    throw e
                } finally {
                    recibido.fill(0)
                }
                canal.enviar(byteArrayOf(CORRECTO) + guardarVerificado(base))
                return resultado
            } finally {
                canal.cerrar()
            }
        }
    }

    override fun close() {
        socket.close()
        invitacion.clave.fill(0)
    }
}

/**
 * Traduce el fallo de una conexión a su causa probable, para que el usuario sepa dónde mirar: sin respuesta suele ser
 * un cortafuegos o un router que aísla los dispositivos; rechazada, que nadie escucha en ese puerto; sin permiso, que
 * el sistema no deja a la app usar la red local.
 */
internal fun causaDeFallo(error: IOException): String {
    val mensaje = error.message.orEmpty()
    return when {
        error is java.net.SocketTimeoutException -> "no responde (cortafuegos del ordenador o router que aísla los dispositivos)"
        "EPERM" in mensaje || "EACCES" in mensaje || "ermission" in mensaje -> "el sistema no deja a AirPass usar la red local"
        "refused" in mensaje || "ECONNREFUSED" in mensaje -> "rechaza la conexión (el código ya no está activo en el ordenador)"
        "unreachable" in mensaje || "ENETUNREACH" in mensaje || "EHOSTUNREACH" in mensaje -> "no se llega a esa red (¿otra Wi-Fi o datos móviles?)"
        else -> mensaje.ifBlank { error.javaClass.simpleName }
    }
}

/** Conecta con la primera dirección de la invitación que responda; si ninguna lo hace, explica qué pasó con cada una. */
private fun conectar(invitacion: InvitacionSync): Socket {
    val fallos = mutableListOf<String>()
    for (direccion in invitacion.direcciones) {
        val conexion = Socket()
        try {
            conexion.connect(InetSocketAddress(direccion, invitacion.puerto), ESPERA_CONECTAR_MS)
            return conexion
        } catch (e: IOException) {
            conexion.close()
            fallos += "$direccion:${invitacion.puerto}: ${causaDeFallo(e)}"
        }
    }
    throw IOException("No se encuentra el ordenador. ${fallos.joinToString("; ")}.")
}

/**
 * Lado del móvil: se conecta al ordenador de la invitación, le envía esta base, recibe la fusión de las dos y la fusiona
 * aquí. Devuelve lo que llegó del ordenador. Bloquea: hay que llamarla fuera del hilo de la interfaz.
 */
fun BaseDeDatos.sincronizarCon(invitacion: InvitacionSync): ResultadoFusion {
    conectar(invitacion).use { conexion ->
        conexion.soTimeout = ESPERA_DATOS_MS
        val canal = Canal(conexion, invitacion.clave, servidor = false)
        try {
            canal.enviar(guardarVerificado(this))
            val respuesta = canal.recibir()
            try {
                if (respuesta.firstOrNull() != CORRECTO) {
                    throw SincronizacionException(respuesta.copyOfRange(1, respuesta.size).toString(Charsets.UTF_8))
                }
                return fusionarRecibido(respuesta.copyOfRange(1, respuesta.size))
            } finally {
                respuesta.fill(0)
            }
        } finally {
            canal.cerrar()
        }
    }
}
