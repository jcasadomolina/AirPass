package com.jcasadomolina.airpass.core

import com.jcasadomolina.airpass.crypto.bytesAleatorios
import java.util.IdentityHashMap
import javax.xml.parsers.DocumentBuilderFactory

private const val ARGON2ID_UUID = "9e298b1956db4773b23dfc3ec6f0a1e6"
private const val MEMORIA_ARGON2 = 67_108_864uL // 64 MiB
private const val ITERACIONES_ARGON2 = 2uL
private const val PARALELISMO_ARGON2 = 2u
private const val VERSION_ARGON2 = 0x13u

/**
 * Parámetros de la KDF de una base nueva: Argon2id con 64 MiB, 2 iteraciones y 2 hilos, como KeePassXC. Resiste
 * mejor que AES-KDF los ataques con tarjetas gráficas porque exige memoria. La sal se renueva al guardar.
 */
internal fun parametrosArgon2id(): ByteArray = escribirDiccionarioVariante(
    linkedMapOf(
        "\$UUID" to ARGON2ID_UUID.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
        "S" to bytesAleatorios(32),
        "P" to PARALELISMO_ARGON2,
        "M" to MEMORIA_ARGON2,
        "I" to ITERACIONES_ARGON2,
        "V" to VERSION_ARGON2,
    ),
)

/**
 * Crea una base de datos vacía en memoria: KDBX 4.0, cifrada con AES-256, Argon2id y compresión, con el grupo raíz
 * llamado `nombre` y una papelera, como las crea KeePass. No escribe nada: se guarda con las funciones de siempre,
 * que generan la semilla, el vector de inicialización y la sal. La contraseña se puede borrar al volver.
 */
fun crearKdbx(nombre: String, contrasena: CharArray): BaseDeDatos {
    val documento = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
    val archivo = documento.createElement("KeePassFile")
    documento.appendChild(archivo)

    val meta = archivo.anadir("Meta")
    meta.anadir("Generator", "AirPass")
    meta.anadir("DatabaseName", nombre)
    meta.anadir("DatabaseNameChanged", ahora())
    meta.anadir("MaintenanceHistoryDays", "365")
    meta.anadir("RecycleBinEnabled", "True")
    val papeleraUuid = meta.anadir("RecycleBinUUID")
    meta.anadir("RecycleBinChanged", ahora())
    meta.anadir("HistoryMaxItems", "10")
    meta.anadir("HistoryMaxSize", "6291456")
    val proteccion = meta.anadir("MemoryProtection")
    for ((campo, protegido) in listOf("Title" to false, "UserName" to false, "Password" to true, "URL" to false, "Notes" to false)) {
        proteccion.anadir("Protect$campo", if (protegido) "True" else "False")
    }

    val root = archivo.anadir("Root")
    val raiz = root.anadir("Group")
    raiz.anadirIdentidad(icono = "48")
    raiz.anadir("Name", nombre)
    raiz.anadir("IsExpanded", "True")
    val papelera = raiz.anadir("Group")
    papelera.anadirIdentidad(icono = "43")
    papelera.anadir("Name", "Papelera")
    papelera.anadir("EnableAutoType", "false")
    papelera.anadir("EnableSearching", "false")
    papeleraUuid.textContent = papelera.hijo("UUID")!!.textContent
    root.anadir("DeletedObjects")

    val cabecera = CabeceraKdbx(
        version = VersionKdbx(4, 0),
        cifrado = Cifrado.AES256,
        comprimido = true,
        semillaMaestra = ByteArray(32),
        iv = ByteArray(Cifrado.AES256.longitudIv),
        parametrosKdf = parametrosArgon2id(),
        datosPublicos = null,
        longitud = 0,
    )
    return BaseDeDatos(cabecera, mutableListOf(), documento, IdentityHashMap(), claveCompuesta(contrasena))
}
