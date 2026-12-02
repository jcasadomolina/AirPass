package com.jcasadomolina.airpass

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SitiosTest {

    @Test
    fun recuerdaLosSitiosSinMezclarlosNiGuardarContrasenas() {
        val webdav = DatosWebDav("https://nube.example/dav/", "ana", "AirPass.kdbx")
        val sitios = listOf("f:C:/Users/ana/AirPass.kdbx", webdav.comoSitio(), "u:content://proveedor/documento%3A1")

        val leidos = separarSitios(unirSitios(sitios))

        assertEquals(sitios, leidos)
        val recuperado = webDavDe(leidos[1])!!
        assertEquals(listOf(webdav.carpeta, webdav.usuario, webdav.fichero), listOf(recuperado.carpeta, recuperado.usuario, recuperado.fichero))
        assertNull(webDavDe(leidos[0]))
        assertEquals(emptyList(), separarSitios(null))
    }
}
