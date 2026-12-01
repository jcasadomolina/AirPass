package com.jcasadomolina.airpass.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CsvKdbxTest {

    private fun nueva() = crearKdbx("Personal", "una-clave-larga".toCharArray())

    private fun todas(grupo: Grupo): List<Entrada> = grupo.entradas + grupo.grupos.flatMap { todas(it) }

    private fun Entrada.contrasena() = protegidos.getValue("Password").toString(Charsets.UTF_8)

    @Test
    fun leeComillasSaltosDeLineaYPuntoYComa() {
        val filas = leerCsv("﻿a,b,c\r\n\"con, coma\",\"dos\nlíneas\",\"comillas \"\"dobles\"\"\"\r\n\r\n")
        assertEquals(listOf(listOf("a", "b", "c"), listOf("con, coma", "dos\nlíneas", "comillas \"dobles\"")), filas)
        assertEquals(listOf(listOf("x", "y"), listOf("1,5", "2")), leerCsv("x;y\n1,5;2"))
        assertFailsWith<IllegalArgumentException> { leerCsv("a,\"b") }
    }

    @Test
    fun importaElCsvDeChromeConElDominioComoTitulo() {
        val base = nueva()
        val csv = "name,url,username,password,note\nGitHub,https://github.com/login,ana,clave1,\n,https://www.banco.example/acceso,ana,clave2,pin 1234\n"
        val resultado = base.importarCsv(csv.toByteArray())
        assertEquals(2, resultado.importadas)
        val banco = base.raiz.entradas.single { it.texto("Title") == "www.banco.example" }
        assertEquals("clave2", banco.contrasena())
        assertEquals("pin 1234", banco.texto("Notes"))
    }

    @Test
    fun importaElCsvDeBitwardenConSusCarpetas() {
        val base = nueva()
        val csv = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n" +
            "Trabajo/Correo,,login,Outlook,,,0,https://outlook.com,ana@trabajo.example,c-outlook,\n" +
            ",,login,Netflix,,,0,https://netflix.com,ana,c-netflix,\n"
        val resultado = base.importarCsv(csv.toByteArray())
        assertEquals(2, resultado.importadas)
        assertEquals(2, resultado.gruposNuevos)
        val correo = base.raiz.grupos.single { it.nombre == "Trabajo" }.grupos.single { it.nombre == "Correo" }
        assertEquals("c-outlook", correo.entradas.single().contrasena())
        assertEquals("Netflix", base.raiz.entradas.single().texto("Title"))
    }

    @Test
    fun exportaSinLaPapeleraYSePuedeVolverAImportarSinRepetir() {
        val base = nueva()
        base.anadirGrupo(base.raiz, "Trabajo", "#1E88E5")
        base.anadirEntrada(base.raiz.grupos.single { it.nombre == "Trabajo" }, DatosEntrada("Intranet", "ana", "https://intra", "con \"comillas\", y coma"), "c1".toCharArray())
        base.anadirEntrada(base.raiz, DatosEntrada("Borrada", "ana"), "c2".toCharArray())
        base.borrarEntrada(base.raiz.entradas.single { it.texto("Title") == "Borrada" })

        val csv = base.exportarCsv()
        assertTrue(csv.toString(Charsets.UTF_8).startsWith("\"Group\",\"Title\",\"Username\",\"Password\",\"URL\",\"Notes\"\r\n"))

        val otra = nueva()
        assertEquals(1, otra.importarCsv(csv).importadas)
        val intranet = otra.raiz.grupos.single { it.nombre == "Trabajo" }.entradas.single()
        assertEquals("c1", intranet.contrasena())
        assertEquals("con \"comillas\", y coma", intranet.texto("Notes"))
        assertTrue(todas(otra.raiz).none { it.texto("Title") == "Borrada" })

        val segunda = otra.importarCsv(csv)
        assertEquals(0, segunda.importadas)
        assertEquals(1, segunda.repetidas)
    }

    @Test
    fun rechazaUnCsvSinColumnaDeContrasena() {
        assertFailsWith<IllegalArgumentException> { nueva().importarCsv("nombre,apellido\nAna,López\n".toByteArray()) }
    }
}
