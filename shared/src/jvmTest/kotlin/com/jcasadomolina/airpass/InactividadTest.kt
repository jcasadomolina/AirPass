package com.jcasadomolina.airpass

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InactividadTest {

    // Relojes falsos que el test mueve a mano, en milisegundos.
    private var monotonico = 0L
    private var pared = 0L

    private fun inactividad() = Inactividad(monotonico = { monotonico }, pared = { pared })

    private fun avanzar(ms: Long) {
        monotonico += ms
        pared += ms
    }

    @Test
    fun seAgotaAlLlegarAlLimiteSinActividad() {
        val inactividad = inactividad()

        avanzar(999)
        assertFalse(inactividad.agotada(1000))
        avanzar(1)
        assertTrue(inactividad.agotada(1000))
    }

    @Test
    fun laActividadReiniciaLaCuenta() {
        val inactividad = inactividad()

        avanzar(900)
        inactividad.actividad()
        avanzar(900)

        assertFalse(inactividad.agotada(1000))
    }

    @Test
    fun atrasarLaHoraDelSistemaNoEvitaElBloqueo() {
        val inactividad = inactividad()

        monotonico += 1000
        pared -= 60_000

        assertTrue(inactividad.agotada(1000))
    }

    // Con el equipo suspendido, el reloj monotónico puede no avanzar.
    @Test
    fun elTiempoSuspendidoCuenta() {
        val inactividad = inactividad()

        pared += 3_600_000

        assertTrue(inactividad.agotada(1000))
    }
}
