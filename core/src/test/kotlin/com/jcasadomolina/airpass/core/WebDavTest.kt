package com.jcasadomolina.airpass.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebDavTest {

    // Un servidor WebDAV mínimo en el propio equipo: usuario «ana» con contraseña «clave», ETag e If-Match.
    private class ServidorFalso(val conDoctype: Boolean = false) : Closeable {
        val ficheros = ConcurrentHashMap<String, Pair<ByteArray, String>>()
        private val version = AtomicInteger()
        private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val carpeta get() = "http://127.0.0.1:${http.address.port}/dav/"

        init {
            http.createContext("/dav/") { manejar(it) }
            http.start()
        }

        fun poner(nombre: String, datos: ByteArray) {
            ficheros[nombre] = datos to "\"v${version.incrementAndGet()}\""
        }

        private fun responder(ex: HttpExchange, codigo: Int, cuerpo: ByteArray = ByteArray(0), etiqueta: String? = null) {
            etiqueta?.let { ex.responseHeaders.add("ETag", it) }
            ex.sendResponseHeaders(codigo, if (cuerpo.isEmpty()) -1 else cuerpo.size.toLong())
            if (cuerpo.isNotEmpty()) ex.responseBody.use { it.write(cuerpo) }
            ex.close()
        }

        private fun manejar(ex: HttpExchange) {
            val esperado = "Basic " + Base64.getEncoder().encodeToString("ana:clave".toByteArray())
            if (ex.requestHeaders.getFirst("Authorization") != esperado) return responder(ex, 401)
            val nombre = URLDecoder.decode(ex.requestURI.rawPath.removePrefix("/dav/"), "UTF-8")
            val actual = ficheros[nombre]
            when (ex.requestMethod) {
                "PROPFIND" -> {
                    val enlaces = (listOf("") + ficheros.keys + "notas.txt").joinToString("") {
                        "<d:response><d:href>/dav/${URLEncoder.encode(it, "UTF-8").replace("+", "%20")}</d:href></d:response>"
                    }
                    val dtd = if (conDoctype) "<!DOCTYPE d [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" else ""
                    responder(ex, 207, "<?xml version=\"1.0\"?>$dtd<d:multistatus xmlns:d=\"DAV:\">$enlaces</d:multistatus>".toByteArray())
                }
                "GET" -> if (actual == null) responder(ex, 404) else responder(ex, 200, actual.first, actual.second)
                "PUT" -> {
                    val siCoincide = ex.requestHeaders.getFirst("If-Match")
                    val siNoExiste = ex.requestHeaders.getFirst("If-None-Match")
                    if ((siCoincide != null && siCoincide != actual?.second) || (siNoExiste == "*" && actual != null)) return responder(ex, 412)
                    poner(nombre, ex.requestBody.readBytes())
                    responder(ex, if (actual == null) 201 else 204, etiqueta = ficheros.getValue(nombre).second)
                }
                else -> responder(ex, 405)
            }
        }

        override fun close() = http.stop(0)
    }

    private val original = javaClass.getResource("/keepass-aes-aeskdf.kdbx")!!.readBytes()
    private fun abrir(datos: ByteArray) = abrirKdbx(datos, "airpass-test".toCharArray())
    private fun servidor(falso: ServidorFalso, contrasena: String = "clave") =
        ServidorWebDav(carpetaWebDav(falso.carpeta), "ana", contrasena.toCharArray())

    private fun titulos(base: BaseDeDatos): Set<String> {
        fun todas(grupo: Grupo): List<Entrada> = grupo.entradas + grupo.grupos.flatMap { todas(it) }
        return todas(base.raiz).map { it.texto("Title") }.toSet()
    }

    @Test
    fun listaSoloLosKdbxDeLaCarpeta() {
        ServidorFalso().use { falso ->
            falso.poner("AirPass.kdbx", original)
            falso.poner("Mi base.kdbx", original)
            assertEquals(listOf("AirPass.kdbx", "Mi base.kdbx"), servidor(falso).listar())
        }
    }

    @Test
    fun guardaYSincronizaConOtroDispositivoPorWebDav() {
        ServidorFalso().use { falso ->
            val ordenador = abrir(original)
            val destino = Destino(servidor(falso).almacen("AirPass.kdbx"), null)
            assertTrue(ordenador.guardarEn(listOf(destino), escribirSiempre = false).escrito)

            val movil = abrir(falso.ficheros.getValue("AirPass.kdbx").first)
            movil.anadirEntrada(movil.raiz, DatosEntrada("Del móvil", "ana"), "x".toCharArray())
            movil.guardarEn(listOf(Destino(servidor(falso).almacen("AirPass.kdbx"), null)), escribirSiempre = true)

            ordenador.anadirEntrada(ordenador.raiz, DatosEntrada("Del ordenador", "ana"), "y".toCharArray())
            assertEquals(1, ordenador.guardarEn(listOf(destino), escribirSiempre = true).traido?.nuevas)
            val enServidor = abrir(falso.ficheros.getValue("AirPass.kdbx").first)
            assertTrue(setOf("Del móvil", "Del ordenador").all { it in titulos(enServidor) })
        }
    }

    @Test
    fun noPisaLoQueOtroEscribioEntreLeerYEscribir() {
        ServidorFalso().use { falso ->
            falso.poner("AirPass.kdbx", original)
            val almacen = servidor(falso).almacen("AirPass.kdbx")
            almacen.leer()
            falso.poner("AirPass.kdbx", guardarKdbx(abrir(original)))
            val error = assertFailsWith<IOException> { almacen.escribir(original) }
            assertTrue("Otro dispositivo" in error.message.orEmpty())
        }
    }

    @Test
    fun rechazaLaContrasenaMalaYLasRespuestasConDtd() {
        ServidorFalso().use { falso ->
            val error = assertFailsWith<IOException> { servidor(falso, contrasena = "mala").listar() }
            assertTrue("usuario o la contraseña" in error.message.orEmpty())
        }
        ServidorFalso(conDoctype = true).use { falso ->
            assertFailsWith<IllegalArgumentException> { servidor(falso).listar() }
        }
    }

    @Test
    fun soloAdmiteHttpsSalvoHaciaElPropioEquipo() {
        assertEquals("https://nube.example/remote.php/dav/files/ana/", carpetaWebDav("https://nube.example/remote.php/dav/files/ana"))
        assertFailsWith<IllegalArgumentException> { carpetaWebDav("http://nube.example/dav/") }
        assertFailsWith<IllegalArgumentException> { carpetaWebDav("ftp://nube.example/") }
        assertEquals("http://localhost:8080/dav/", carpetaWebDav("http://localhost:8080/dav/"))
    }
}
