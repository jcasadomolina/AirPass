package com.jcasadomolina.airpass.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NuevaKdbxTest {

    @Test
    fun creaUnaBaseQueSeGuardaYSeVuelveAAbrir() {
        val base = crearKdbx("Personal", "una-clave-larga".toCharArray())
        base.anadirEntrada(base.raiz, DatosEntrada("Correo", "ana"), "secreto".toCharArray())
        val datos = guardarKdbx(base)
        // Para abrirlo a mano con KeePass y KeePassXC.
        java.io.File("build/edicion").apply { mkdirs() }.resolve("nueva.kdbx").writeBytes(datos)

        val reabierta = abrirKdbx(datos, "una-clave-larga".toCharArray())
        assertEquals("Personal", reabierta.raiz.nombre)
        assertEquals(listOf("Papelera"), reabierta.raiz.grupos.map { it.nombre })
        assertEquals("secreto", reabierta.raiz.entradas.single().protegidos.getValue("Password").toString(Charsets.UTF_8))
        assertEquals(VersionKdbx(4, 0), leerCabeceraKdbx(datos).version)
        assertEquals(Cifrado.AES256, leerCabeceraKdbx(datos).cifrado)
        assertFailsWith<ClaveIncorrectaException> { abrirKdbx(datos, "otra".toCharArray()) }
    }

    @Test
    fun borrarEnUnaBaseNuevaLlevaALaPapelera() {
        val base = crearKdbx("Personal", "una-clave-larga".toCharArray())
        base.anadirEntrada(base.raiz, DatosEntrada("Correo", "ana"), "secreto".toCharArray())
        base.borrarEntrada(base.raiz.entradas.single())

        val reabierta = abrirKdbx(guardarKdbx(base), "una-clave-larga".toCharArray())
        assertTrue(reabierta.raiz.entradas.isEmpty())
        assertEquals("Correo", reabierta.raiz.grupos.single().entradas.single().texto("Title"))
    }
}
