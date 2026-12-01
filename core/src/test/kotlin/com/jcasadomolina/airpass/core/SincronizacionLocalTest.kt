package com.jcasadomolina.airpass.core

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SincronizacionLocalTest {

    private val contrasena get() = "airpass-test".toCharArray()

    private fun abrir() = abrirKdbx(javaClass.getResource("/keepass-aes-aeskdf.kdbx")!!.readBytes(), contrasena)

    private fun titulos(base: BaseDeDatos): Set<String> {
        fun todas(grupo: Grupo): List<Entrada> = grupo.entradas + grupo.grupos.flatMap { todas(it) }
        return todas(base.raiz).map { it.texto("Title") }.toSet()
    }

    // La invitación del servidor apunta a las direcciones de red local del equipo; en los tests se usa el propio equipo.
    private fun local(invitacion: InvitacionSync) = InvitacionSync(listOf("127.0.0.1"), invitacion.puerto, invitacion.clave)

    @Test
    fun losDosQuedanConLasEntradasDeLosDos() {
        val ordenador = abrir()
        val movil = abrir()
        ordenador.anadirEntrada(ordenador.raiz, DatosEntrada("Del ordenador", "ana"), "pc".toCharArray())
        movil.anadirEntrada(movil.raiz, DatosEntrada("Del móvil", "ana"), "movil".toCharArray())

        val hilo = Executors.newSingleThreadExecutor()
        ServidorSync(ordenador).use { servidor ->
            val enOrdenador = hilo.submit<ResultadoFusion> { servidor.atender() }
            val enMovil = movil.sincronizarCon(local(servidor.invitacion))
            assertEquals(1, enOrdenador.get(30, TimeUnit.SECONDS).nuevas)
            assertEquals(1, enMovil.nuevas)
        }
        hilo.shutdown()

        for (base in listOf(ordenador, movil)) {
            assertTrue(setOf("Del ordenador", "Del móvil", "Entrada de prueba").all { it in titulos(base) }, "${titulos(base)}")
        }
    }

    @Test
    fun sinLaClaveDelQrNoSeIntercambiaNada() {
        val ordenador = abrir()
        val movil = abrir()
        movil.anadirEntrada(movil.raiz, DatosEntrada("No debe llegar", "ana"), "x".toCharArray())

        val hilo = Executors.newSingleThreadExecutor()
        ServidorSync(ordenador).use { servidor ->
            val enOrdenador = hilo.submit<ResultadoFusion> { servidor.atender() }
            val falsa = InvitacionSync(listOf("127.0.0.1"), servidor.invitacion.puerto, ByteArray(32) { 7 })
            assertFailsWith<IOException> { movil.sincronizarCon(falsa) }
            val error = assertFailsWith<java.util.concurrent.ExecutionException> { enOrdenador.get(30, TimeUnit.SECONDS) }
            assertTrue(error.cause is SecurityException, "${error.cause}")
        }
        hilo.shutdown()
        assertTrue("No debe llegar" !in titulos(ordenador))
    }

    @Test
    fun conOtraBaseAvisaYNoTocaNinguna() {
        val ordenador = abrir()
        val otra = crearKdbx("Otra", "una-clave-larga".toCharArray())

        val hilo = Executors.newSingleThreadExecutor()
        ServidorSync(ordenador).use { servidor ->
            val enOrdenador = hilo.submit<ResultadoFusion> { servidor.atender() }
            val error = assertFailsWith<SincronizacionException> { otra.sincronizarCon(local(servidor.invitacion)) }
            assertTrue("otra contraseña" in error.message.orEmpty())
            assertFailsWith<java.util.concurrent.ExecutionException> { enOrdenador.get(30, TimeUnit.SECONDS) }
        }
        hilo.shutdown()
    }

    @Test
    fun siNadieEscuchaExplicaQuePasoConCadaDireccion() {
        val puertoCerrado = java.net.ServerSocket(0).use { it.localPort }
        val invitacion = InvitacionSync(listOf("127.0.0.1"), puertoCerrado, ByteArray(32))
        val error = assertFailsWith<IOException> { abrir().sincronizarCon(invitacion) }
        assertTrue("127.0.0.1:$puertoCerrado: rechaza la conexión" in error.message.orEmpty(), error.message)
        assertEquals("el sistema no deja a AirPass usar la red local", causaDeFallo(java.net.SocketException("connect failed: EPERM (Operation not permitted)")))
    }

    @Test
    fun laInvitacionSoloAceptaRedLocalYUnaClaveCompleta() {
        val clave = "A".repeat(43)
        val buena = leerInvitacion("airpass://sync?v=1&h=8.8.8.8,192.168.1.20&p=47123&k=$clave")
        assertEquals(listOf("192.168.1.20"), buena.direcciones)
        assertEquals(47123, buena.puerto)
        val vuelta = leerInvitacion(buena.comoTexto())
        assertNotNull(vuelta)
        assertEquals(buena.direcciones, vuelta.direcciones)

        assertFailsWith<IllegalArgumentException> { leerInvitacion("airpass://sync?v=1&h=8.8.8.8&p=47123&k=$clave") }
        assertFailsWith<IllegalArgumentException> { leerInvitacion("airpass://sync?v=1&h=malo.example&p=47123&k=$clave") }
        assertFailsWith<IllegalArgumentException> { leerInvitacion("https://sync?v=1&h=192.168.1.20&p=47123&k=$clave") }
        assertFailsWith<IllegalArgumentException> { leerInvitacion("airpass://sync?v=2&h=192.168.1.20&p=47123&k=$clave") }
        assertFailsWith<IllegalArgumentException> { leerInvitacion("airpass://sync?v=1&h=192.168.1.20&p=47123&k=corta") }
        assertFailsWith<IllegalArgumentException> { leerInvitacion("airpass://sync?v=1&h=192.168.1.20&p=80&k=$clave") }
    }
}
