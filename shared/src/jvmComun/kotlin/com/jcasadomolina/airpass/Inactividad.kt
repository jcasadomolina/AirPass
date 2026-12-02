package com.jcasadomolina.airpass

/** Los minutos sin uso tras los que AirPass puede bloquearse, a elegir en Opciones, y el valor por defecto. */
val MINUTOS_BLOQUEO = listOf(1, 2, 5, 10, 15, 30)
const val MINUTOS_BLOQUEO_POR_DEFECTO = 5

/**
 * Cuenta el tiempo sin actividad con dos relojes y se queda con el mayor. El monotónico no cambia aunque alguien
 * atrase la hora del sistema; el de pared sigue contando mientras el equipo está suspendido. Así ninguna de las dos
 * situaciones evita el bloqueo.
 */
class Inactividad(
    private val monotonico: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pared: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var desdeMonotonico = monotonico()
    @Volatile private var desdePared = pared()

    /** Anota que el usuario acaba de usar la app; puede llamarse desde cualquier hilo. */
    fun actividad() {
        desdeMonotonico = monotonico()
        desdePared = pared()
    }

    /** Si han pasado al menos `limiteMs` milisegundos sin actividad. */
    fun agotada(limiteMs: Long): Boolean = maxOf(monotonico() - desdeMonotonico, pared() - desdePared) >= limiteMs
}
