package com.jcasadomolina.airpass.core

import com.jcasadomolina.airpass.crypto.sha256
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Kdbx3Test {

    // Generado por generar-kdbx31.py, un escritor independiente de AirPass.
    private val fichero = javaClass.getResource("/kdbx31-aes-aeskdf.kdbx")!!.readBytes()
    private fun abrir(datos: ByteArray) = abrirKdbx(datos, "airpass-test".toCharArray())

    @Test
    fun abreUnaBaseKdbx31ConSusContrasenasFechasEHistorial() {
        val base = abrir(fichero)
        val correo = base.raiz.entradas.single()

        assertTrue(base.desdeKdbx3)
        assertEquals("Correo", correo.texto("Title"))
        assertEquals("ana", correo.texto("UserName"))
        assertEquals("secreto31", correo.texto("Password"))
        assertEquals(Instant.parse("2024-03-01T10:00:00Z"), correo.creada)
        assertNotNull(correo.versionAnterior)
    }

    @Test
    fun alGuardarlaPasaAKdbx4ConArgon2idSinPerderNada() {
        val guardado = guardarKdbx(abrir(fichero))

        assertEquals(4, leerVersionKdbx(guardado).mayor)
        val kdf = leerDiccionarioVariante(leerCabeceraKdbx(guardado).parametrosKdf)["\$UUID"] as ByteArray
        assertEquals("9e298b1956db4773b23dfc3ec6f0a1e6", kdf.toHexString())

        val otra = abrir(guardado)
        val correo = otra.raiz.entradas.single()
        assertEquals("secreto31", correo.texto("Password"))
        assertEquals(Instant.parse("2024-03-02T12:30:00Z"), correo.modificada)
        otra.restaurarVersionAnterior(correo)
        assertEquals("antigua31", otra.raiz.entradas.single().texto("Password"))
        assertEquals("hola desde KDBX 3", otra.adjuntos.single().copyOfRange(1, otra.adjuntos.single().size).decodeToString())
    }

    @Test
    fun rechazaOtraContrasena() {
        assertFailsWith<ClaveIncorrectaException> { abrirKdbx(fichero, "otra".toCharArray()) }
    }

    @Test
    fun detectaUnBloqueCambiado() {
        val datos = "contenido de un bloque".toByteArray()
        val bloques = ByteArrayOutputStream().apply {
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array())
            write(sha256(datos))
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(datos.size).array())
            write(datos)
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array())
            write(ByteArray(36))
        }.toByteArray()

        assertEquals("contenido de un bloque", leerBloquesConResumen(bloques, 0).decodeToString())
        bloques[40] = 'C'.code.toByte()
        assertFailsWith<FicheroManipuladoException> { leerBloquesConResumen(bloques, 0) }
    }
}
