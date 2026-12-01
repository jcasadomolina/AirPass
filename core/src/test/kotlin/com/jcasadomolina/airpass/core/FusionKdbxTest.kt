package com.jcasadomolina.airpass.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Cada test abre dos veces el mismo fichero, como si fueran el ordenador y el móvil, y los cambia por separado.
class FusionKdbxTest {

    private val keepass = "keepass-aes-aeskdf.kdbx"
    private val keepassxc = "keepassxc-chacha20-argon2id.kdbx"
    private val contrasena get() = "airpass-test".toCharArray()

    private fun abrir(nombre: String) = abrirKdbx(javaClass.getResource("/$nombre")!!.readBytes(), contrasena)

    private fun reabrir(base: BaseDeDatos) = abrirKdbx(guardarKdbx(base), contrasena)

    private fun todas(grupo: Grupo): List<Entrada> = grupo.entradas + grupo.grupos.flatMap { todas(it) }

    private fun buscar(base: BaseDeDatos, titulo: String) = todas(base.raiz).singleOrNull { it.texto("Title") == titulo }

    private fun grupoDe(base: BaseDeDatos, titulo: String): String? {
        fun buscarEn(grupo: Grupo): String? =
            if (grupo.entradas.any { it.texto("Title") == titulo }) grupo.nombre else grupo.grupos.firstNotNullOfOrNull { buscarEn(it) }
        return buscarEn(base.raiz)
    }

    private fun Entrada.contrasena() = protegidos.getValue("Password").toString(Charsets.UTF_8)

    // Las fechas tienen resolución de segundos: para decidir quién gana, se fijan a mano.
    private fun fechar(entrada: Entrada, campo: String, iso: String) {
        entrada.elemento.hijo("Times")!!.hijo(campo)!!.textContent = iso
    }

    @Test
    fun alGuardarFusionaSoloSiElFicheroCambio() {
        val datos = javaClass.getResource("/$keepass")!!.readBytes()
        val ordenador = abrirKdbx(datos, contrasena)
        val huella = huellaDe(datos)
        assertNull(ordenador.fusionarSiCambio(datos, huella))

        val movil = abrirKdbx(datos, contrasena)
        movil.anadirEntrada(movil.raiz, DatosEntrada("Del móvil", "ana"), "movil".toCharArray())
        val escritoPorElMovil = guardarKdbx(movil)
        ordenador.anadirEntrada(ordenador.raiz, DatosEntrada("Del ordenador", "ana"), "pc".toCharArray())

        assertEquals(1, ordenador.fusionarSiCambio(escritoPorElMovil, huella)!!.nuevas)
        assertNotNull(buscar(ordenador, "Del móvil"))
        assertNotNull(buscar(ordenador, "Del ordenador"))

        val conOtraContrasena = guardarKdbx(abrirKdbx(datos, contrasena), "otra-clave".toCharArray())
        assertFailsWith<ClaveIncorrectaException> { ordenador.fusionarSiCambio(conOtraContrasena, huella) }
    }

    @Test
    fun importarOtraBaseTraeSusEntradasPeroNoSuPapelera() {
        val base = abrir(keepass)
        val otra = crearKdbx("Antigua", "otra-clave-larga".toCharArray())
        otra.anadirGrupo(otra.raiz, "Trabajo", "#1E88E5")
        otra.anadirEntrada(otra.raiz.grupos.single { it.nombre == "Trabajo" }, DatosEntrada("Intranet", "ana"), "x".toCharArray())
        otra.anadirEntrada(otra.raiz, DatosEntrada("Correo viejo", "ana"), "y".toCharArray())
        otra.anadirEntrada(otra.raiz, DatosEntrada("Borrada", "ana"), "z".toCharArray())
        otra.borrarEntrada(otra.raiz.entradas.single { it.texto("Title") == "Borrada" })

        val resultado = base.fusionar(otra, importando = true)
        assertEquals(2, resultado.nuevas)
        val reabierta = reabrir(base)
        assertNotNull(buscar(reabierta, "Correo viejo"))
        assertEquals("Intranet", reabierta.raiz.grupos.single { it.nombre == "Trabajo" }.entradas.single().texto("Title"))
        assertNull(buscar(reabierta, "Borrada"))
        assertTrue(reabierta.raiz.grupos.none { it.nombre == "Papelera" })
        assertNotNull(buscar(reabierta, "Entrada de prueba"))
    }

    @Test
    fun anadeLasEntradasNuevasDeLosDosLados() {
        for (nombre in listOf(keepass, keepassxc)) {
            val ordenador = abrir(nombre)
            val movil = abrir(nombre)
            ordenador.anadirEntrada(ordenador.raiz, DatosEntrada("Del ordenador", "ana"), "pc".toCharArray())
            movil.anadirEntrada(movil.raiz, DatosEntrada("Del móvil", "ana"), "movil".toCharArray())

            val resultado = ordenador.fusionar(movil)
            assertEquals(1, resultado.nuevas, nombre)
            movil.fusionar(ordenador)

            for (base in listOf(reabrir(ordenador), reabrir(movil))) {
                assertEquals("pc", buscar(base, "Del ordenador")!!.contrasena())
                assertEquals("movil", buscar(base, "Del móvil")!!.contrasena())
                assertEquals("secreto123", buscar(base, "Entrada de prueba")!!.contrasena())
            }
        }
    }

    @Test
    fun ganaLaModificacionMasRecienteYLaOtraQuedaEnElHistorial() {
        for (nombre in listOf(keepass, keepassxc)) {
            val ordenador = abrir(nombre)
            val movil = abrir(nombre)
            ordenador.modificarEntrada(buscar(ordenador, "Entrada de prueba")!!, DatosEntrada("Desde el ordenador", "ana"), "del-pc".toCharArray())
            movil.modificarEntrada(buscar(movil, "Entrada de prueba")!!, DatosEntrada("Desde el móvil", "eva"), "del-movil".toCharArray())
            fechar(buscar(ordenador, "Desde el ordenador")!!, "LastModificationTime", "2030-01-01T00:00:00Z")
            fechar(buscar(movil, "Desde el móvil")!!, "LastModificationTime", "2031-01-01T00:00:00Z")
            ordenador.refrescar()
            movil.refrescar()

            assertEquals(1, ordenador.fusionar(movil).actualizadas, nombre)
            val reabierta = reabrir(ordenador)
            val entrada = buscar(reabierta, "Desde el móvil")!!
            assertEquals("del-movil", entrada.contrasena())
            assertNull(buscar(ordenador, "Desde el ordenador"))

            val versiones = entrada.elemento.hijo("History")!!.hijos("Entry")
            val contrasenas = versiones.map { version ->
                val valor = version.hijos("String").single { it.hijo("Key")!!.textContent == "Password" }.hijo("Value")!!
                reabierta.protegidos[valor]?.toString(Charsets.UTF_8) ?: valor.textContent
            }
            assertTrue("del-pc" in contrasenas, "$contrasenas")
            val fechas = versiones.map { leerFecha(it.hijo("Times")!!.hijo("LastModificationTime")!!.textContent)!! }
            assertEquals(fechas.sorted(), fechas)
        }
    }

    @Test
    fun unBorradoSinPapeleraSeAplicaEnLaOtraBase() {
        val ordenador = abrir(keepass)
        val movil = abrir(keepass)
        movil.documento.documentElement.hijo("Meta")!!.hijo("RecycleBinEnabled")!!.textContent = "False"
        movil.borrarEntrada(buscar(movil, "Entrada de prueba")!!)

        assertEquals(1, ordenador.fusionar(movil).borradas)
        assertNull(buscar(reabrir(ordenador), "Entrada de prueba"))
    }

    @Test
    fun loQueSeMueveALaPapeleraSeMueveTambien() {
        val ordenador = abrir(keepass)
        val movil = abrir(keepass)
        fechar(buscar(ordenador, "Entrada de prueba")!!, "LocationChanged", "2020-01-01T00:00:00Z")
        ordenador.refrescar()
        movil.borrarEntrada(buscar(movil, "Entrada de prueba")!!)
        val papelera = grupoDe(movil, "Entrada de prueba")

        ordenador.fusionar(movil)
        assertEquals(papelera, grupoDe(reabrir(ordenador), "Entrada de prueba"))
    }

    @Test
    fun traeLosGruposNuevosConSuColorYSusEntradas() {
        val ordenador = abrir(keepassxc)
        val movil = abrir(keepassxc)
        movil.anadirGrupo(movil.raiz, "Bancos", "#43A047")
        movil.anadirEntrada(movil.raiz.grupos.single { it.nombre == "Bancos" }, DatosEntrada("Banco", "ana"), "1234".toCharArray())

        val resultado = ordenador.fusionar(movil)
        assertEquals(1, resultado.gruposNuevos)
        val bancos = reabrir(ordenador).raiz.grupos.single { it.nombre == "Bancos" }
        assertEquals("#43A047", bancos.color)
        assertEquals("1234", bancos.entradas.single().contrasena())
    }

    @Test
    fun fusionarDosVecesNoDuplicaNada() {
        val ordenador = abrir(keepassxc)
        val movil = abrir(keepassxc)
        movil.modificarEntrada(buscar(movil, "Entrada de prueba")!!, DatosEntrada("Cambiada", "eva"), "nueva".toCharArray())
        movil.anadirEntrada(movil.raiz, DatosEntrada("Otra", "eva"), "x".toCharArray())

        ordenador.fusionar(movil)
        val versiones = buscar(ordenador, "Cambiada")!!.elemento.hijo("History")!!.hijos("Entry").size
        val segunda = ordenador.fusionar(movil)

        assertTrue(segunda.sinCambios)
        assertEquals(versiones, buscar(ordenador, "Cambiada")!!.elemento.hijo("History")!!.hijos("Entry").size)
        assertEquals(1, todas(ordenador.raiz).count { it.texto("Title") == "Otra" })
    }

    @Test
    fun copiaLosAdjuntosYRenumeraSusReferencias() {
        val ordenador = abrir(keepass)
        val movil = abrir(keepass)
        ordenador.adjuntos.add(byteArrayOf(0) + "ya estaba".toByteArray())
        movil.anadirEntrada(movil.raiz, DatosEntrada("Con adjunto", "ana"), "x".toCharArray())
        val adjunto = byteArrayOf(0) + "hola".toByteArray()
        movil.adjuntos.add(adjunto)
        val binario = movil.documento.createElement("Binary")
        binario.appendChild(movil.documento.createElement("Key")).textContent = "nota.txt"
        (binario.appendChild(movil.documento.createElement("Value")) as org.w3c.dom.Element).setAttribute("Ref", (movil.adjuntos.size - 1).toString())
        buscar(movil, "Con adjunto")!!.elemento.appendChild(binario)

        ordenador.fusionar(movil)
        val reabierta = reabrir(ordenador)
        val referencia = buscar(reabierta, "Con adjunto")!!.elemento.hijo("Binary")!!.hijo("Value")!!.getAttribute("Ref").toInt()
        assertNotNull(reabierta.adjuntos.getOrNull(referencia))
        assertTrue(reabierta.adjuntos[referencia].contentEquals(adjunto))
    }
}
