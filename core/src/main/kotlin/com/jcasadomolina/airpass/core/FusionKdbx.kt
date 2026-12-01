package com.jcasadomolina.airpass.core

import com.jcasadomolina.airpass.crypto.sha256
import java.security.MessageDigest
import java.time.Instant
import org.w3c.dom.Element

class ResultadoFusion(val nuevas: Int, val actualizadas: Int, val borradas: Int, val gruposNuevos: Int) {
    val sinCambios: Boolean get() = nuevas == 0 && actualizadas == 0 && borradas == 0 && gruposNuevos == 0
}

private val NUNCA: Instant = Instant.EPOCH

/** Huella SHA-256 del contenido de un fichero, para saber después si alguien lo ha cambiado. */
fun huellaDe(datos: ByteArray): ByteArray = sha256(datos)

/**
 * Antes de guardar: si el contenido actual del fichero ya no es el que se leyó, porque otro dispositivo lo cambió,
 * lo abre con la clave de esta base y fusiona aquí sus cambios. Devuelve el resumen, o null si no había cambiado.
 * Si el fichero ya no se abre con esta clave, porque se le cambió la contraseña, lanza ClaveIncorrectaException:
 * en ese caso no hay que guardar encima, o se perderían sus cambios.
 */
fun BaseDeDatos.fusionarSiCambio(actual: ByteArray, huellaLeida: ByteArray): ResultadoFusion? {
    if (MessageDigest.isEqual(huellaDe(actual), huellaLeida)) return null
    val otra = abrirKdbxConClave(actual, copiaClaveCompuesta())
    try {
        return fusionar(otra)
    } finally {
        otra.borrarSecretos()
    }
}

/** UUID de un grupo o entrada, tal como viene en el fichero. */
private fun Element.uuid(): String? = hijo("UUID")?.textContent

/** Una fecha del bloque Times; la época si falta, para que un dato sin fecha nunca gane a uno con fecha. */
private fun Element.fecha(campo: String): Instant = leerFecha(hijo("Times")?.hijo(campo)?.textContent) ?: NUNCA

/** Recorre el árbol bajo un grupo y apunta sus grupos y entradas por UUID; las versiones del historial no cuentan. */
private fun Element.indexar(grupos: MutableMap<String, Element>, entradas: MutableMap<String, Element>) {
    for (entrada in hijos("Entry")) entrada.uuid()?.let { entradas[it] = entrada }
    for (grupo in hijos("Group")) {
        grupo.uuid()?.let { grupos[it] = grupo }
        grupo.indexar(grupos, entradas)
    }
}

/** Todos los grupos bajo uno, en orden de documento: cada padre aparece antes que sus hijos. */
private fun Element.gruposDentro(): List<Element> = hijos("Group").flatMap { listOf(it) + it.gruposDentro() }

/**
 * Copia un elemento de otra base a esta. El XML se copia con importNode; cada valor protegido recibe su propia copia
 * del secreto; los adjuntos que use se añaden a los de esta base, sin repetir, y sus referencias se renumeran.
 * Con `sinHistorial` no se copia el historial de una entrada, para guardarla como una versión más.
 */
private fun BaseDeDatos.importar(elemento: Element, origen: BaseDeDatos, sinHistorial: Boolean = false): Element {
    val copia = documento.importNode(elemento, true) as Element
    val historialOriginal = if (sinHistorial) elemento.hijo("History") else null
    if (sinHistorial) copia.hijo("History")?.let { copia.removeChild(it) }
    val originales = elemento.protegidosDentro().filter { historialOriginal == null || !it.estaDentroDe(historialOriginal) }
    for ((original, clon) in originales.zip(copia.protegidosDentro())) {
        protegidos[clon] = checkNotNull(origen.protegidos[original]).copyOf()
    }
    val referencias = copia.getElementsByTagName("Value")
    for (i in 0 until referencias.length) {
        val valor = referencias.item(i) as Element
        if (!valor.hasAttribute("Ref")) continue
        val adjunto = valor.getAttribute("Ref").toIntOrNull()?.let { origen.adjuntos.getOrNull(it) } ?: continue
        val existente = adjuntos.indexOfFirst { it.contentEquals(adjunto) }
        val indice = if (existente >= 0) existente else adjuntos.size.also { adjuntos.add(adjunto.copyOf()) }
        valor.setAttribute("Ref", indice.toString())
    }
    return copia
}

/** Quita un elemento del documento y borra de la memoria los secretos que contenía. */
private fun BaseDeDatos.eliminar(elemento: Element) {
    for (secreto in elemento.protegidosDentro()) protegidos.remove(secreto)?.fill(0)
    elemento.parentNode.removeChild(elemento)
}

/**
 * Fusiona dos versiones de la misma entrada. Gana la modificada más tarde y la que pierde pasa al historial; el
 * historial queda con las versiones de los dos lados, sin repetir ninguna fecha y ordenado de la más antigua a la más
 * reciente. Si las fechas son iguales se considera la misma versión. Devuelve true si cambió la versión actual.
 */
private fun BaseDeDatos.fusionarEntrada(local: Element, ajena: Element, origen: BaseDeDatos): Boolean {
    val historial = local.hijo("History") ?: local.anadir("History")
    val fechas = historial.hijos("Entry").map { it.fecha("LastModificationTime") }.toMutableSet()

    fun alHistorial(version: Element, desde: BaseDeDatos) {
        if (!fechas.add(version.fecha("LastModificationTime"))) return
        historial.appendChild(importar(version, desde, sinHistorial = true))
    }

    for (version in ajena.hijo("History")?.hijos("Entry").orEmpty()) alHistorial(version, origen)
    val gana = ajena.fecha("LastModificationTime") > local.fecha("LastModificationTime")
    if (gana) {
        alHistorial(local, this)
        for (hijo in local.hijos("*").filter { it.tagName != "UUID" && it !== historial }) eliminar(hijo)
        for (hijo in ajena.hijos("*").filter { it.tagName != "UUID" && it.tagName != "History" }) {
            local.insertBefore(importar(hijo, origen), historial)
        }
    } else if (ajena.fecha("LastModificationTime") < local.fecha("LastModificationTime")) {
        alHistorial(ajena, origen)
    }

    for (version in historial.hijos("Entry").sortedBy { it.fecha("LastModificationTime") }) {
        historial.removeChild(version)
        historial.appendChild(version)
    }
    return gana
}

/**
 * Fusiona en esta base los cambios de `otra`: la misma base leída otra vez del fichero, por ejemplo después de que otro
 * dispositivo la cambiara. Sigue las reglas de KeePass. Los grupos y entradas se reconocen por su UUID: lo que solo
 * está en `otra` se añade; si está en las dos, gana lo modificado más tarde y lo otro queda en el historial; si una se
 * movió de grupo después que la otra, se mueve también aquí. Los borrados de las dos (DeletedObjects) se suman y se
 * aplican, salvo a lo que se modificó después de borrarse. `otra` solo se lee. Devuelve un resumen de lo que cambió.
 * Con `importando`, `otra` es una base distinta que se trae a esta: su papelera y lo que contiene no se copian.
 */
fun BaseDeDatos.fusionar(otra: BaseDeDatos, importando: Boolean = false): ResultadoFusion {
    check(abierta && otra.abierta) { "Las dos bases tienen que estar abiertas" }
    val root = checkNotNull(documento.documentElement.hijo("Root"))
    val raiz = checkNotNull(root.hijo("Group"))
    val rootAjeno = checkNotNull(otra.documento.documentElement.hijo("Root"))
    val raizAjena = checkNotNull(rootAjeno.hijo("Group"))
    val papeleraAjena = otra.documento.documentElement.hijo("Meta")?.hijo("RecycleBinUUID")?.textContent
    val grupoPapeleraAjena = if (importando) raizAjena.gruposDentro().firstOrNull { it.uuid() == papeleraAjena } else null
    fun ignorado(elemento: Element) =
        grupoPapeleraAjena != null && (elemento === grupoPapeleraAjena || elemento.estaDentroDe(grupoPapeleraAjena))

    val borradosLocales = root.hijo("DeletedObjects") ?: root.anadir("DeletedObjects")
    val borrados = HashMap<String, Instant>()
    val registros = HashMap<String, Element>()
    for (registro in borradosLocales.hijos("DeletedObject")) {
        val uuid = registro.uuid() ?: continue
        borrados[uuid] = leerFecha(registro.hijo("DeletionTime")?.textContent) ?: NUNCA
        registros[uuid] = registro
    }
    for (registro in rootAjeno.hijo("DeletedObjects")?.hijos("DeletedObject").orEmpty()) {
        val uuid = registro.uuid() ?: continue
        val cuando = leerFecha(registro.hijo("DeletionTime")?.textContent) ?: NUNCA
        val local = registros[uuid]
        if (local == null) {
            registros[uuid] = borradosLocales.appendChild(documento.importNode(registro, true)) as Element
        } else if (cuando > borrados.getValue(uuid)) {
            local.hijo("DeletionTime")?.textContent = registro.hijo("DeletionTime")?.textContent
        }
        if (cuando > (borrados[uuid] ?: NUNCA)) borrados[uuid] = cuando
    }
    fun borradoDespues(uuid: String, modificado: Instant) = borrados[uuid]?.let { it >= modificado } == true

    val grupos = HashMap<String, Element>()
    val entradas = HashMap<String, Element>()
    raiz.uuid()?.let { grupos[it] = raiz }
    raiz.indexar(grupos, entradas)
    raizAjena.uuid()?.let { grupos.putIfAbsent(it, raiz) }
    fun destino(ajeno: Element): Element = (ajeno.parentNode as Element).uuid()?.let { grupos[it] } ?: raiz

    var gruposNuevos = 0
    for (ajeno in raizAjena.gruposDentro()) {
        val uuid = ajeno.uuid() ?: continue
        if (ignorado(ajeno) || borradoDespues(uuid, ajeno.fecha("LastModificationTime"))) continue
        val padre = destino(ajeno)
        val local = grupos[uuid]
        if (local == null) {
            val nuevo = documento.importNode(ajeno, false) as Element
            for (hijo in ajeno.hijos("*").filter { it.tagName != "Group" && it.tagName != "Entry" }) {
                nuevo.appendChild(documento.importNode(hijo, true))
            }
            padre.appendChild(nuevo)
            grupos[uuid] = nuevo
            gruposNuevos++
            continue
        }
        if (ajeno.fecha("LastModificationTime") > local.fecha("LastModificationTime")) {
            val primerHijo = local.hijos("*").firstOrNull { it.tagName == "Entry" || it.tagName == "Group" }
            for (hijo in local.hijos("*").filter { it.tagName != "UUID" && it.tagName != "Entry" && it.tagName != "Group" }) {
                local.removeChild(hijo)
            }
            for (hijo in ajeno.hijos("*").filter { it.tagName != "UUID" && it.tagName != "Entry" && it.tagName != "Group" }) {
                local.insertBefore(documento.importNode(hijo, true), primerHijo)
            }
        }
        if (ajeno.fecha("LocationChanged") > local.fecha("LocationChanged") && local.parentNode !== padre && !padre.estaDentroDe(local) && padre !== local) {
            local.parentNode.removeChild(local)
            padre.appendChild(local)
        }
    }

    var nuevas = 0
    var actualizadas = 0
    val ajenas = HashMap<String, Element>()
    raizAjena.indexar(HashMap(), ajenas)
    for ((uuid, ajena) in ajenas) {
        if (ignorado(ajena) || borradoDespues(uuid, ajena.fecha("LastModificationTime"))) continue
        val padre = destino(ajena)
        val local = entradas[uuid]
        if (local == null) {
            val nueva = importar(ajena, otra)
            padre.insertarEntrada(nueva)
            entradas[uuid] = nueva
            nuevas++
            continue
        }
        val reubicadaAntes = local.fecha("LocationChanged")
        if (fusionarEntrada(local, ajena, otra)) actualizadas++
        if (ajena.fecha("LocationChanged") > reubicadaAntes && local.parentNode !== padre) {
            local.parentNode.removeChild(local)
            padre.insertarEntrada(local)
        }
    }

    var borradas = 0
    for ((uuid, cuando) in borrados) {
        entradas[uuid]?.takeIf { it.parentNode != null && it.fecha("LastModificationTime") <= cuando }?.let {
            eliminar(it)
            borradas++
        }
        grupos[uuid]?.takeIf { it !== raiz && it.parentNode != null && it.fecha("LastModificationTime") <= cuando }?.let { eliminar(it) }
    }

    val metaLocal = documento.documentElement.hijo("Meta")
    val papeleraLocal = metaLocal?.hijo("RecycleBinUUID")
    if (metaLocal != null && papeleraAjena != null && papeleraAjena in grupos &&
        (papeleraLocal == null || papeleraLocal.textContent.isBlank() || papeleraLocal.textContent.trimEnd('=').all { it == 'A' })
    ) {
        (papeleraLocal ?: metaLocal.anadir("RecycleBinUUID")).textContent = papeleraAjena
    }

    refrescar()
    return ResultadoFusion(nuevas, actualizadas, borradas, gruposNuevos)
}
