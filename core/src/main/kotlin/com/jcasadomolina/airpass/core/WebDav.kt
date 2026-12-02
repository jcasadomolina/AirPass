package com.jcasadomolina.airpass.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element

private val CLIENTE: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .build()

private val XML = "application/xml; charset=utf-8".toMediaType()
private val BINARIO = "application/octet-stream".toMediaType()
private const val MAX_RESPUESTA = 64L * 1024 * 1024

/**
 * Valida la dirección WebDAV de una carpeta: solo HTTPS, para que la contraseña del servidor y la base no viajen en
 * claro; se admite HTTP únicamente hacia el propio equipo, para pruebas. Devuelve la dirección terminada en «/».
 */
fun carpetaWebDav(texto: String): String = urlCarpeta(texto).toString()

/** La misma validación, con el tipo de OkHttp, que no sale de core. */
private fun urlCarpeta(texto: String): HttpUrl {
    val url = requireNotNull(texto.trim().toHttpUrlOrNull()) { "La dirección no es válida. Debe empezar por https://" }
    require(url.isHttps || url.host == "localhost" || url.host == "127.0.0.1") { "Solo se admiten servidores con https://" }
    return if (url.encodedPath.endsWith("/")) url else url.newBuilder().addPathSegment("").build()
}

/** Explica un código de error HTTP del servidor en palabras del usuario. */
private fun errorHttp(respuesta: Response): IOException = IOException(
    when (respuesta.code) {
        401 -> "El servidor no acepta el usuario o la contraseña."
        403 -> "El servidor no deja acceder a esa carpeta."
        404 -> "La carpeta o el fichero no existen en el servidor."
        412 -> "Otro dispositivo ha cambiado la base en el servidor mientras guardabas. Vuelve a sincronizar."
        507 -> "El servidor no tiene espacio."
        else -> "El servidor ha respondido con el error ${respuesta.code}."
    },
)

/** Lee el cuerpo de una respuesta con un límite de tamaño, para que un servidor no pueda agotar la memoria. */
private fun cuerpo(respuesta: Response): ByteArray {
    val cuerpo = respuesta.body ?: return ByteArray(0)
    if (cuerpo.contentLength() > MAX_RESPUESTA) throw IOException("La respuesta del servidor es demasiado grande.")
    val bytes = cuerpo.source().readByteArray()
    if (bytes.size > MAX_RESPUESTA) throw IOException("La respuesta del servidor es demasiado grande.")
    return bytes
}

/**
 * Una carpeta en un servidor WebDAV, como Nextcloud, con su usuario y contraseña. La contraseña solo vive en memoria
 * y `olvidar` la borra.
 */
class ServidorWebDav(carpeta: String, val usuario: String, private val contrasena: CharArray) {
    private val url: HttpUrl = urlCarpeta(carpeta)
    val carpeta: String get() = url.toString()
    val host: String get() = url.host

    // shortcut: OkHttp necesita la cabecera de autenticación como String, que no se puede borrar de la memoria.
    internal fun autorizacion(): String = Credentials.basic(usuario, String(contrasena))

    /**
     * Lista los .kdbx de la carpeta con PROPFIND. La respuesta es XML del servidor, así que se lee con las mismas
     * defensas que el .kdbx: sin DTD y, con ello, sin entidades externas.
     */
    fun listar(): List<String> {
        val consulta = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val peticion = Request.Builder().url(url)
            .header("Authorization", autorizacion())
            .header("Depth", "1")
            .method("PROPFIND", consulta.toRequestBody(XML))
            .build()
        val xml = CLIENTE.newCall(peticion).execute().use { respuesta ->
            if (respuesta.code != 207 && !respuesta.isSuccessful) throw errorHttp(respuesta)
            cuerpo(respuesta)
        }
        rechazarDtd(xml)
        val fabrica = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        try {
            fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        } catch (e: ParserConfigurationException) {
            // Android: se confía en rechazarDtd y en la comprobación de después.
        }
        val documento = try {
            fabrica.newDocumentBuilder().apply { setErrorHandler(null) }.parse(xml.inputStream())
        } catch (e: org.xml.sax.SAXException) {
            throw IOException("El servidor ha respondido algo que no es WebDAV.")
        }
        if (documento.doctype != null) throw IOException("El servidor ha respondido algo que no es WebDAV.")
        val enlaces = documento.getElementsByTagNameNS("DAV:", "href")
        return (0 until enlaces.length)
            .mapNotNull { url.resolve((enlaces.item(it) as Element).textContent.trim()) }
            .mapNotNull { url -> url.pathSegments.lastOrNull { it.isNotEmpty() } }
            .filter { it.endsWith(".kdbx", ignoreCase = true) }
            .distinct()
            .sorted()
    }

    /** El sitio de guardado para un fichero de esta carpeta, exista ya o no. */
    fun almacen(nombre: String): AlmacenWebDav {
        require(nombre.isNotBlank() && '/' !in nombre && '\\' !in nombre) { "Nombre de fichero no válido" }
        return AlmacenWebDav(this, url.newBuilder().addPathSegment(nombre).build(), nombre)
    }

    /** Borra la contraseña de la memoria; después ya no se puede usar el servidor. */
    fun olvidar() = contrasena.fill('\u0000')
}

/**
 * Un .kdbx en un servidor WebDAV. Recuerda la etiqueta de versión (ETag) de lo último que leyó y, al escribir, pide al
 * servidor que solo acepte si sigue siendo esa (If-Match): si otro dispositivo escribió entretanto, el servidor
 * responde 412 y no se pisa su trabajo. Para un fichero que aún no existe usa If-None-Match: * por lo mismo.
 */
class AlmacenWebDav internal constructor(val servidor: ServidorWebDav, private val url: HttpUrl, val nombre: String) : Almacen {
    private var etiqueta: String? = null
    private var existe = false

    override val descripcion: String get() = "${url.host} · $nombre"

    override fun leer(): ByteArray? {
        val peticion = Request.Builder().url(url).header("Authorization", servidor.autorizacion()).get().build()
        return CLIENTE.newCall(peticion).execute().use { respuesta ->
            when {
                respuesta.code == 404 -> {
                    existe = false
                    etiqueta = null
                    null
                }
                !respuesta.isSuccessful -> throw errorHttp(respuesta)
                else -> {
                    existe = true
                    etiqueta = respuesta.header("ETag")
                    cuerpo(respuesta)
                }
            }
        }
    }

    override fun escribir(datos: ByteArray) {
        val peticion = Request.Builder().url(url).header("Authorization", servidor.autorizacion()).put(datos.toRequestBody(BINARIO))
        val condicion = etiqueta
        when {
            condicion != null -> peticion.header("If-Match", condicion)
            !existe -> peticion.header("If-None-Match", "*")
        }
        CLIENTE.newCall(peticion.build()).execute().use { respuesta ->
            if (!respuesta.isSuccessful) throw errorHttp(respuesta)
            existe = true
            etiqueta = respuesta.header("ETag")
        }
    }
}
