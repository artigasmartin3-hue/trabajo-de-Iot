package com.inacap.monitorreaccion

/**
 * Interpreta las lineas que el Arduino envia por Bluetooth.
 *
 * Firmware actual (HC-05):
 *   - "DATO;<ms>;<NIVEL>"   -> medicion valida (ej: "DATO;287;RAPIDO")
 *   - "INFO;<mensaje>"      -> aviso informativo (ej: "INFO;Salida en falso", "INFO;Muy lento")
 *
 * Firmware antiguo (HC-05), se mantiene por compatibilidad:
 *   - "REACCION:<ms>:<NIVEL>"
 *   - "REACCION:0:FALSO"     -> aviso "Salida en falso"
 *   - "REACCION:0:TIMEOUT"   -> aviso "Muy lento"
 *
 * NIVEL valido para contar como medicion: RAPIDO, PROMEDIO o LENTO.
 *
 * Esta logica es pura (no depende de Android), de modo que puede probarse
 * de forma aislada en la JVM. La separacion usa indexOf en lugar de split
 * para que el comportamiento sea identico ante espacios o tokens vacios.
 */
sealed class Lectura {
    /** Medicion valida: se muestra en pantalla y se guarda en el historial. */
    data class Medida(val ms: Int, val nivel: String) : Lectura()

    /** Aviso informativo (salida en falso, muy lento...): se muestra, NO se guarda. */
    data class Aviso(val mensaje: String) : Lectura()

    /** Linea vacia o no reconocida: se ignora por completo. */
    object Ignorar : Lectura()
}

object ProtocoloArduino {

    private val NIVELES_VALIDOS = setOf("RAPIDO", "PROMEDIO", "LENTO")

    fun interpretar(crudo: String): Lectura {
        val linea = crudo.trim()
        if (linea.isEmpty()) return Lectura.Ignorar
        val arriba = linea.uppercase()

        return when {
            arriba.startsWith("DATO;")     -> medida(linea.substring(5), ';')
            arriba.startsWith("INFO;")     -> avisoDesde(linea.substring(5).trim())
            arriba.startsWith("REACCION:") -> legacy(linea.substring(9))
            else                           -> Lectura.Ignorar
        }
    }

    /** "<ms><sep><NIVEL>" -> Medida, validando que el numero y el nivel sean correctos. */
    private fun medida(resto: String, sep: Char): Lectura {
        val i = resto.indexOf(sep)
        if (i < 0) return Lectura.Ignorar
        val ms = resto.substring(0, i).trim().toIntOrNull() ?: return Lectura.Ignorar
        if (ms < 0) return Lectura.Ignorar
        val nivel = resto.substring(i + 1).trim().uppercase()
        return if (nivel in NIVELES_VALIDOS) Lectura.Medida(ms, nivel) else Lectura.Ignorar
    }

    private fun avisoDesde(mensaje: String): Lectura =
        if (mensaje.isEmpty()) Lectura.Ignorar else Lectura.Aviso(mensaje)

    /** Formato antiguo con ":" y avisos FALSO / TIMEOUT. */
    private fun legacy(resto: String): Lectura {
        val i = resto.indexOf(':')
        if (i < 0) return Lectura.Ignorar
        val nivel = resto.substring(i + 1).trim().uppercase()
        return when (nivel) {
            "FALSO"   -> Lectura.Aviso("Salida en falso")
            "TIMEOUT" -> Lectura.Aviso("Muy lento")
            in NIVELES_VALIDOS -> {
                val ms = resto.substring(0, i).trim().toIntOrNull() ?: return Lectura.Ignorar
                if (ms < 0) Lectura.Ignorar else Lectura.Medida(ms, nivel)
            }
            else -> Lectura.Ignorar
        }
    }
}
