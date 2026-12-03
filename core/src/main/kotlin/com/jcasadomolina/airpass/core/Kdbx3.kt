package com.jcasadomolina.airpass.core

import com.jcasadomolina.airpass.crypto.FlujoChaCha20
import com.jcasadomolina.airpass.crypto.FlujoSalsa20
import com.jcasadomolina.airpass.crypto.aes256CbcDescifrar
import com.jcasadomolina.airpass.crypto.aesKdf
import com.jcasadomolina.airpass.crypto.iguales
import com.jcasadomolina.airpass.crypto.sha256
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.w3c.dom.Element

internal const val SALSA20_INTERNO = 2
private val NONCE_SALSA20 = byteArrayOf(0xE8.toByte(), 0x30, 0x09, 0x4B, 0x97.toByte(), 0x20, 0x5D, 0x2A)

/** El flujo interno de KDBX 3: Salsa20 con el SHA-256 de su clave y un nonce fijo, el mismo para todos los ficheros. */
internal fun flujoSalsa20(claveInterna: ByteArray): FlujoSalsa20 {
    val clave = sha256(claveInterna)
    return FlujoSalsa20(clave, NONCE_SALSA20).also { clave.fill(0) }
}

/**
 * Abre un fichero KDBX 3.1, el formato anterior que todavía usan muchas bases de Keepass2Android. La cabecera lleva
 * campos de 2 bytes de longitud y los parámetros de AES-KDF sueltos; el contenido se comprueba con los primeros 32
 * bytes descifrados (que delatan una contraseña incorrecta) y con un SHA-256 por bloque. La base queda en memoria
 * como una KDBX 4: adjuntos fuera del XML, fechas en Base64 y Argon2id, así que el primer guardado escribe KDBX 4.
 */
internal fun abrirKdbx3(datos: ByteArray, compuesta: ByteArray): BaseDeDatos {
    val lector = ByteBuffer.wrap(datos).order(ByteOrder.LITTLE_ENDIAN)
    lector.position(12)
    val campos = HashMap<Int, ByteArray>()
    while (true) {
        require(lector.remaining() >= 3) { "La cabecera termina sin el campo de fin" }
        val tipo = lector.get().toInt()
        val valor = lector.leerBytes(lector.getShort().toInt() and 0xFFFF, "El campo $tipo de la cabecera")
        if (tipo == 0) break
        campos[tipo] = valor
    }

    fun campo(tipo: Int, nombre: String, longitud: Int? = null): ByteArray {
        val valor = requireNotNull(campos[tipo]) { "Falta el campo obligatorio de la cabecera: $nombre" }
        require(longitud == null || valor.size == longitud) { "El campo $nombre mide ${valor.size} bytes y debería medir $longitud" }
        return valor
    }
    fun entero(tipo: Int, nombre: String): Int = ByteBuffer.wrap(campo(tipo, nombre, 4)).order(ByteOrder.LITTLE_ENDIAN).getInt()

    val idCifrado = campo(2, "cifrado", 16).toHexString()
    val cifrado = requireNotNull(Cifrado.entries.find { it.id == idCifrado }) { "Algoritmo de cifrado no compatible: $idCifrado" }
    val compresion = entero(3, "compresión")
    require(compresion in 0..1) { "Algoritmo de compresión no compatible: $compresion" }
    val rondas = ByteBuffer.wrap(campo(6, "rondas de AES-KDF", 8)).order(ByteOrder.LITTLE_ENDIAN).getLong()
    require(rondas >= 0) { "Número de rondas de AES-KDF no válido" }
    require(entero(10, "cifrado interno") == SALSA20_INTERNO) { "Cifrado interno no compatible" }

    val transformada = aesKdf(compuesta, campo(5, "semilla de AES-KDF", 32), rondas)
    val claves = clavesFinales(campo(4, "semilla maestra", 32), transformada)
    transformada.fill(0)
    claves.hmac.fill(0)
    val cifradoDatos = datos.copyOfRange(lector.position(), datos.size)
    val iv = campo(7, "vector de inicialización", cifrado.longitudIv)
    val descifrado = try {
        when (cifrado) {
            Cifrado.AES256 -> aes256CbcDescifrar(claves.cifrado, iv, cifradoDatos)
            Cifrado.CHACHA20 -> FlujoChaCha20(claves.cifrado, iv).aplicar(cifradoDatos)
        }
    } catch (e: GeneralSecurityException) {
        throw ClaveIncorrectaException()
    } finally {
        claves.cifrado.fill(0)
    }

    if (descifrado.size < 32 || !iguales(descifrado.copyOf(32), campo(9, "bytes de inicio", 32))) {
        descifrado.fill(0)
        throw ClaveIncorrectaException()
    }
    val bloques = leerBloquesConResumen(descifrado, 32)
    descifrado.fill(0)
    val xml = if (compresion == 1) {
        GZIPInputStream(bloques.inputStream()).use { it.readBytes() }.also { bloques.fill(0) }
    } else {
        bloques
    }

    val contenido = ContenidoKdbx(SALSA20_INTERNO, campo(8, "clave del cifrado interno"), xml)
    try {
        val leido = leerXmlKdbx(contenido)
        val adjuntos = convertirAKdbx4(leido)
        val cabecera = CabeceraKdbx(
            version = VersionKdbx(4, 0),
            cifrado = cifrado,
            comprimido = compresion == 1,
            semillaMaestra = ByteArray(32),
            iv = ByteArray(cifrado.longitudIv),
            parametrosKdf = parametrosArgon2id(),
            datosPublicos = null,
            longitud = 0,
        )
        return BaseDeDatos(cabecera, adjuntos, leido.documento, leido.protegidos, compuesta, desdeKdbx3 = true)
    } finally {
        contenido.claveInterna.fill(0)
        xml.fill(0)
    }
}

/**
 * Bloques de KDBX 3: índice, SHA-256 del bloque, longitud y datos, hasta un bloque vacío con el resumen a ceros. Un
 * bloque que falta, sobra o cambia lanza FicheroManipuladoException.
 */
internal fun leerBloquesConResumen(datos: ByteArray, inicio: Int): ByteArray {
    val lector = ByteBuffer.wrap(datos).order(ByteOrder.LITTLE_ENDIAN)
    lector.position(inicio)
    val salida = ByteArrayOutputStream()
    var indice = 0
    while (true) {
        require(lector.remaining() >= 40) { "El fichero termina antes del bloque final" }
        if (lector.getInt() != indice) throw FicheroManipuladoException()
        val resumen = lector.leerBytes(32, "El resumen del bloque $indice")
        val longitud = lector.getInt()
        if (longitud == 0) {
            if (resumen.any { it != 0.toByte() }) throw FicheroManipuladoException()
            return salida.toByteArray()
        }
        require(longitud > 0) { "Longitud de bloque no válida" }
        val bloque = lector.leerBytes(longitud, "El bloque $indice")
        if (!iguales(sha256(bloque), resumen)) throw FicheroManipuladoException()
        salida.write(bloque)
        bloque.fill(0)
        indice++
    }
}

/**
 * Pasa el XML de KDBX 3 a la forma de KDBX 4: los adjuntos de Meta/Binaries salen a la lista de la cabecera interna
 * (con sus referencias renumeradas), se quita el resumen de cabecera de KDBX 3 y las fechas ISO pasan a Base64,
 * que es como KeePass las espera en KDBX 4. Devuelve los adjuntos.
 */
private fun convertirAKdbx4(leido: XmlLeido): MutableList<ByteArray> {
    val meta = requireNotNull(leido.documento.documentElement.hijo("Meta")) { "El XML no contiene Meta" }
    meta.hijo("HeaderHash")?.let { meta.removeChild(it) }

    val adjuntos = ArrayList<ByteArray>()
    val indices = HashMap<String, Int>()
    meta.hijo("Binaries")?.let { binarios ->
        for (binario in binarios.hijos("Binary")) {
            val protegido = binario.esProtegido()
            var contenido = leido.protegidos.remove(binario) ?: Base64.getDecoder().decode(binario.textContent)
            if (binario.getAttribute("Compressed").equals("True", ignoreCase = true)) {
                contenido = GZIPInputStream(contenido.inputStream()).use { it.readBytes() }
            }
            indices[binario.getAttribute("ID")] = adjuntos.size
            adjuntos.add(byteArrayOf(if (protegido) 1 else 0) + contenido)
        }
        meta.removeChild(binarios)
    }

    val todos = leido.documento.getElementsByTagName("*")
    for (i in 0 until todos.length) {
        val elemento = todos.item(i) as Element
        if (elemento.tagName == "Value" && elemento.hasAttribute("Ref")) {
            elemento.setAttribute("Ref", (indices[elemento.getAttribute("Ref")] ?: continue).toString())
        } else if ((elemento.tagName.endsWith("Time") || elemento.tagName.endsWith("Changed")) && elemento.hijos("*").isEmpty()) {
            leerFecha(elemento.textContent)?.let { elemento.textContent = fechaKdbx(it) }
        }
    }
    return adjuntos
}
