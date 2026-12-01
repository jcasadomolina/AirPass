package com.jcasadomolina.airpass.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * HKDF-SHA256 (RFC 5869): deriva `longitud` bytes de clave a partir de un secreto, una sal y un contexto (`info`).
 * Con contextos distintos salen claves independientes del mismo secreto.
 */
fun hkdfSha256(secreto: ByteArray, sal: ByteArray, info: ByteArray, longitud: Int): ByteArray {
    val generador = HKDFBytesGenerator(SHA256Digest())
    generador.init(HKDFParameters(secreto, sal, info))
    return ByteArray(longitud).also { generador.generateBytes(it, 0, longitud) }
}

/** Cifra o descifra con AES-GCM de BouncyCastle, igual en todas las plataformas. */
private fun aesGcm(cifrar: Boolean, clave: ByteArray, nonce: ByteArray, datos: ByteArray): ByteArray {
    require(clave.size == 32) { "La clave de AES-256-GCM debe medir 32 bytes" }
    require(nonce.size == 12) { "El nonce de AES-GCM debe medir 12 bytes" }
    val gcm = GCMBlockCipher.newInstance(AESEngine.newInstance())
    gcm.init(cifrar, AEADParameters(KeyParameter(clave), 128, nonce))
    val salida = ByteArray(gcm.getOutputSize(datos.size))
    val escritos = gcm.processBytes(datos, 0, datos.size, salida, 0)
    return try {
        val total = escritos + gcm.doFinal(salida, escritos)
        if (total == salida.size) salida else salida.copyOf(total)
    } catch (e: InvalidCipherTextException) {
        salida.fill(0)
        throw SecurityException("El mensaje ha sido alterado o la clave no es la correcta", e)
    }
}

/**
 * AES-256-GCM: cifra y además autentica, añadiendo una etiqueta de 16 bytes. El nonce de 12 bytes no debe repetirse
 * nunca con la misma clave, o se rompe la seguridad.
 */
fun aesGcmCifrar(clave: ByteArray, nonce: ByteArray, datos: ByteArray): ByteArray = aesGcm(true, clave, nonce, datos)

/** Descifra AES-256-GCM. Si un solo bit del mensaje o de la etiqueta cambió, lanza SecurityException y no devuelve nada. */
fun aesGcmDescifrar(clave: ByteArray, nonce: ByteArray, datos: ByteArray): ByteArray = aesGcm(false, clave, nonce, datos)
