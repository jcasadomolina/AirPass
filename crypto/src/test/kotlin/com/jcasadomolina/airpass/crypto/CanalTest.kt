package com.jcasadomolina.airpass.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class CanalTest {

    private fun hex(texto: String) = texto.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // RFC 5869, apéndice A.1.
    @Test
    fun hkdfCoincideConElVectorDeLaRfc() {
        val clave = hkdfSha256(ByteArray(22) { 0x0b }, hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertContentEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), clave)
    }

    // Caso de prueba 13 de la especificación de GCM (McGrew y Viega): clave y nonce a cero, sin datos.
    @Test
    fun gcmCoincideConElVectorDeLaEspecificacion() {
        assertContentEquals(hex("530f8afbc74536b9a963b4f1c4cb738b"), aesGcmCifrar(ByteArray(32), ByteArray(12), ByteArray(0)))
    }

    @Test
    fun gcmDescifraLoSuyoYRechazaCualquierCambio() {
        val clave = bytesAleatorios(32)
        val nonce = bytesAleatorios(12)
        val cifrado = aesGcmCifrar(clave, nonce, "hola".toByteArray())
        assertContentEquals("hola".toByteArray(), aesGcmDescifrar(clave, nonce, cifrado))

        val alterado = cifrado.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFailsWith<SecurityException> { aesGcmDescifrar(clave, nonce, alterado) }
        assertFailsWith<SecurityException> { aesGcmDescifrar(bytesAleatorios(32), nonce, cifrado) }
        assertFailsWith<SecurityException> { aesGcmDescifrar(clave, bytesAleatorios(12), cifrado) }
    }
}
