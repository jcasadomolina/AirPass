package com.jcasadomolina.airpass.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlmacenesTest {

    private val contrasena get() = "airpass-test".toCharArray()
    private val original = javaClass.getResource("/keepass-aes-aeskdf.kdbx")!!.readBytes()

    // Un sitio en memoria; `roto` simula uno sin conexión.
    private class EnMemoria(var datos: ByteArray?, val roto: Boolean = false) : Almacen {
        var escrituras = 0
        override val descripcion = "memoria"
        override fun leer(): ByteArray? = if (roto) throw IOException("sin conexión") else datos
        override fun escribir(datos: ByteArray) {
            if (roto) throw IOException("sin conexión")
            this.datos = datos
            escrituras++
        }
    }

    private fun titulos(datos: ByteArray): Set<String> {
        fun todas(grupo: Grupo): List<Entrada> = grupo.entradas + grupo.grupos.flatMap { todas(it) }
        return todas(abrirKdbx(datos, contrasena).raiz).map { it.texto("Title") }.toSet()
    }

    private fun conEntrada(titulo: String): ByteArray {
        val otra = abrirKdbx(original, contrasena)
        otra.anadirEntrada(otra.raiz, DatosEntrada(titulo, "ana"), "x".toCharArray())
        return guardarKdbx(otra)
    }

    @Test
    fun todosLosSitiosQuedanConLosCambiosDeTodos() {
        val base = abrirKdbx(original, contrasena)
        val drive = EnMemoria(conEntrada("Desde el móvil"))
        val nube = EnMemoria(original)
        base.anadirEntrada(base.raiz, DatosEntrada("Local", "ana"), "x".toCharArray())

        val resultado = base.guardarEn(listOf(Destino(drive, huellaDe(original)), Destino(nube, huellaDe(original))), escribirSiempre = true)

        assertEquals(1, resultado.traido?.nuevas)
        assertTrue(resultado.escrito)
        for (sitio in listOf(drive, nube)) {
            assertTrue(setOf("Desde el móvil", "Local", "Entrada de prueba").all { it in titulos(sitio.datos!!) })
        }
    }

    @Test
    fun unSitioNuevoYVacioRecibeLaBaseAunqueNoHayaCambios() {
        val base = abrirKdbx(original, contrasena)
        val nuevo = EnMemoria(null)
        val resultado = base.guardarEn(listOf(Destino(EnMemoria(original), huellaDe(original)), Destino(nuevo, null)), escribirSiempre = false)
        assertTrue(resultado.escrito)
        assertTrue("Entrada de prueba" in titulos(nuevo.datos!!))
    }

    @Test
    fun sinCambiosNoSeEscribeAunqueOtroHayaReescritoLoMismo() {
        val base = abrirKdbx(original, contrasena)
        val reescrito = guardarKdbx(abrirKdbx(original, contrasena))
        val sitio = EnMemoria(reescrito)
        val destino = Destino(sitio, huellaDe(original))

        val resultado = base.guardarEn(listOf(destino), escribirSiempre = false)
        assertFalse(resultado.escrito)
        assertEquals(0, sitio.escrituras)
        assertFalse(base.guardarEn(listOf(destino), escribirSiempre = false).escrito)
    }

    @Test
    fun unSitioSinConexionSeSaltaYLosDemasSeGuardan() {
        val base = abrirKdbx(original, contrasena)
        val bueno = EnMemoria(original)
        val resultado = base.guardarEn(listOf(Destino(bueno, huellaDe(original)), Destino(EnMemoria(original, roto = true), huellaDe(original))), true)
        assertTrue(resultado.escrito)
        assertEquals(1, bueno.escrituras)
        assertEquals(1, resultado.fallos.size)
        assertFailsWith<IOException> { base.guardarEn(listOf(Destino(EnMemoria(original, roto = true), null)), true) }
    }

    @Test
    fun unSitioConOtraContrasenaNoDejaEscribirEnNinguno() {
        val base = abrirKdbx(original, contrasena)
        val bueno = EnMemoria(original)
        val ajeno = EnMemoria(guardarKdbx(abrirKdbx(original, contrasena), "otra-clave".toCharArray()))
        assertFailsWith<ClaveIncorrectaException> {
            base.guardarEn(listOf(Destino(bueno, huellaDe(original)), Destino(ajeno, null)), escribirSiempre = true)
        }
        assertEquals(0, bueno.escrituras)
    }
}
