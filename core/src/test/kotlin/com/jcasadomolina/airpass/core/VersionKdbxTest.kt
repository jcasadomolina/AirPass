package com.jcasadomolina.airpass.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class VersionKdbxTest {

    private val fichero: ByteArray =
        javaClass.getResource("/keepass-aes-aeskdf.kdbx")!!.readBytes()

    @Test
    fun leeLaVersionDeUnFicheroDeKeePass() {
        assertEquals(VersionKdbx(mayor = 4, menor = 0), leerVersionKdbx(fichero))
    }

    @Test
    fun rechazaUnaFirmaIncorrecta() {
        val manipulado = fichero.copyOf()
        manipulado[0] = 0x00

        assertFailsWith<IllegalArgumentException> { leerVersionKdbx(manipulado) }
    }

    @Test
    fun rechazaUnFicheroTruncado() {
        val truncado = fichero.copyOf(11)

        assertFailsWith<IllegalArgumentException> { leerVersionKdbx(truncado) }
    }

    @Test
    fun aceptaKdbx3Y4PeroRechazaOtrasVersiones() {
        val kdbx3 = fichero.copyOf().also { it[10] = 0x03 }
        val kdbx2 = fichero.copyOf().also { it[10] = 0x02 }

        assertEquals(3, leerVersionKdbx(kdbx3).mayor)
        assertFailsWith<IllegalArgumentException> { leerVersionKdbx(kdbx2) }
    }
}
