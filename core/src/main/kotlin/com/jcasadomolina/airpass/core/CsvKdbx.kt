package com.jcasadomolina.airpass.core

import java.net.URI

class ResultadoCsv(val importadas: Int, val repetidas: Int, val gruposNuevos: Int)

private const val GRIS = "#757575"

// Nombres de columna que usa cada programa al exportar, ya en minúsculas: KeePassXC, KeePass 1.x, Bitwarden,
// Chrome (y Edge) y Firefox.
private val COLUMNAS = mapOf(
    "Title" to listOf("title", "name", "account"),
    "UserName" to listOf("username", "login_username", "login name", "user name"),
    "Password" to listOf("password", "login_password"),
    "URL" to listOf("url", "login_uri", "web site", "website"),
    "Notes" to listOf("notes", "note", "comments"),
    "Group" to listOf("group", "folder"),
)

/**
 * Lee un CSV según la RFC 4180: campos entre comillas con comas, saltos de línea y comillas dobladas dentro. Acepta
 * la marca BOM y usa punto y coma como separador si la primera línea tiene más que comas, como los de Excel en
 * español. Quita las filas vacías.
 */
internal fun leerCsv(texto: String): List<List<String>> {
    val csv = texto.removePrefix("﻿")
    val primera = csv.substringBefore('\n')
    val separador = if (primera.count { it == ';' } > primera.count { it == ',' }) ';' else ','
    val filas = mutableListOf<List<String>>()
    var fila = mutableListOf<String>()
    val campo = StringBuilder()
    var entreComillas = false
    var i = 0
    while (i < csv.length) {
        val c = csv[i]
        if (entreComillas) {
            if (c == '"' && i + 1 < csv.length && csv[i + 1] == '"') {
                campo.append('"')
                i++
            } else if (c == '"') {
                entreComillas = false
            } else {
                campo.append(c)
            }
        } else {
            when (c) {
                '"' -> entreComillas = true
                separador -> {
                    fila += campo.toString()
                    campo.clear()
                }
                '\r' -> {}
                '\n' -> {
                    fila += campo.toString()
                    campo.clear()
                    filas += fila
                    fila = mutableListOf()
                }
                else -> campo.append(c)
            }
        }
        i++
    }
    require(!entreComillas) { "El CSV tiene unas comillas sin cerrar" }
    if (campo.isNotEmpty() || fila.isNotEmpty()) {
        fila += campo.toString()
        filas += fila
    }
    return filas.filter { f -> f.any { it.isNotBlank() } }
}

/** Un campo de CSV siempre entre comillas, con las comillas de dentro dobladas. */
private fun campoCsv(valor: String) = "\"" + valor.replace("\"", "\"\"") + "\""

/**
 * Exporta todas las entradas, menos las de la papelera, a un CSV con las columnas de KeePassXC: grupo (como ruta con
 * «/»), título, usuario, contraseña, URL y notas. El resultado va EN CLARO: cualquiera que lo lea ve las contraseñas.
 */
fun BaseDeDatos.exportarCsv(): ByteArray {
    check(abierta) { "La base está bloqueada" }
    val papelera = documento.documentElement.hijo("Meta")?.hijo("RecycleBinUUID")?.textContent
    val salida = StringBuilder()
    fun fila(valores: List<String>) = salida.append(valores.joinToString(",") { campoCsv(it) }).append("\r\n")

    fila(listOf("Group", "Title", "Username", "Password", "URL", "Notes"))
    fun recorrer(grupo: Grupo, ruta: String) {
        if (grupo.uuid == papelera) return
        for (entrada in grupo.entradas) {
            fila(listOf(ruta, entrada.texto("Title"), entrada.texto("UserName"), entrada.texto("Password"), entrada.texto("URL"), entrada.texto("Notes")))
        }
        for (subgrupo in grupo.grupos) recorrer(subgrupo, "$ruta/${subgrupo.nombre}")
    }
    recorrer(raiz, raiz.nombre)
    return salida.toString().toByteArray(Charsets.UTF_8)
}

/**
 * Importa un CSV exportado por KeePassXC, KeePass, Bitwarden, Chrome, Edge o Firefox: reconoce las columnas por su
 * nombre. Cada fila es una entrada nueva en su grupo, que se crea si no existe (las rutas usan «/»; si empiezan por el
 * nombre de la raíz o por «Root», ese primer tramo se ignora). Si falta el título se usa el dominio de la URL. No se
 * repite una entrada que ya esté en el mismo grupo con el mismo título, usuario y URL.
 */
fun BaseDeDatos.importarCsv(datos: ByteArray): ResultadoCsv {
    check(abierta) { "La base está bloqueada" }
    // shortcut: el CSV y sus campos acaban en String, que no se pueden borrar de la memoria; el CSV ya estaba en claro.
    val filas = leerCsv(datos.toString(Charsets.UTF_8))
    require(filas.isNotEmpty()) { "El CSV está vacío" }
    val cabecera = filas.first().map { it.trim().lowercase() }
    val indices = COLUMNAS.mapValues { (_, nombres) -> cabecera.indexOfFirst { it in nombres } }
    require(indices.getValue("Password") >= 0) {
        "No se reconocen las columnas del CSV: falta una columna de contraseña (Password o login_password)"
    }

    var importadas = 0
    var repetidas = 0
    var gruposNuevos = 0

    fun grupoPara(ruta: String): Grupo {
        var tramos = ruta.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (tramos.firstOrNull() == raiz.nombre || tramos.firstOrNull() == "Root") tramos = tramos.drop(1)
        var actual = raiz
        for ((i, tramo) in tramos.withIndex()) {
            if (actual.grupos.none { it.nombre == tramo }) {
                anadirGrupo(actual, tramo, GRIS)
                gruposNuevos++
                actual = tramos.take(i).fold(raiz) { grupo, nombre -> grupo.grupos.first { it.nombre == nombre } }
            }
            actual = actual.grupos.first { it.nombre == tramo }
        }
        return actual
    }

    for (fila in filas.drop(1)) {
        fun valor(campo: String) = indices.getValue(campo).takeIf { it >= 0 }?.let { fila.getOrNull(it) }.orEmpty()
        val url = valor("URL")
        val titulo = valor("Title").ifBlank { runCatching { URI(url).host }.getOrNull() ?: url }.ifBlank { "(sin título)" }
        val usuario = valor("UserName")
        val grupo = grupoPara(valor("Group"))
        if (grupo.entradas.any { it.texto("Title") == titulo && it.texto("UserName") == usuario && it.texto("URL") == url }) {
            repetidas++
            continue
        }
        val contrasena = valor("Password").toCharArray()
        anadirEntrada(grupo, DatosEntrada(titulo, usuario, url, valor("Notes")), contrasena)
        contrasena.fill('\u0000')
        importadas++
    }
    return ResultadoCsv(importadas, repetidas, gruposNuevos)
}
