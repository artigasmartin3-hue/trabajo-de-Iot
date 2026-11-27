package com.inacap.monitorreaccion

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.InputStream
import java.util.UUID

/**
 * Maneja la conexion RFCOMM (cliente) con el modulo HC-05 del Arduino y la
 * escucha de los datos que llegan por Bluetooth.
 *
 * El Arduino solo ENVIA ("DATO;<ms>;<NIVEL>" e "INFO;<mensaje>"); la app solo lee.
 */
class BluetoothHelper(context: Context) {

    // Contexto de aplicacion: evita fugas de memoria al pedir el servicio de Bluetooth.
    private val appContext = context.applicationContext

    companion object {
        // UUID estandar del Serial Port Profile (SPP), el que usan HC-05 / HC-06.
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var inputStream: InputStream? = null

    @Volatile
    private var escuchando = false

    // Motivo del ultimo fallo de conexion, para mostrarlo en pantalla.
    @Volatile
    var ultimoError: String? = null
        private set

    // Nombre del metodo con el que se logro conectar (diagnostico).
    @Volatile
    var metodoUsado: String? = null
        private set

    /** Adaptador Bluetooth via BluetoothManager (API recomendada). */
    private fun adapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    /** Dispositivos ya emparejados en Android (el HC-05 debe emparejarse antes). */
    @SuppressLint("MissingPermission")
    fun dispositivosEmparejados(): List<BluetoothDevice> {
        return adapter()?.bondedDevices?.toList() ?: emptyList()
    }

    /**
     * Abre la conexion con el HC-05. Prueba varios metodos de socket en orden,
     * empezando por el INSEGURO (sin cifrado), que es el que acepta el HC-05 en
     * la mayoria de telefonos. Si uno falla, prueba el siguiente.
     *
     * Devuelve true si logro conectar. En caso de fallo, [ultimoError] trae el motivo.
     */
    @SuppressLint("MissingPermission")
    fun conectar(device: BluetoothDevice): Boolean {
        ultimoError = null
        metodoUsado = null
        adapter()?.cancelDiscovery()   // escanear interfiere con connect()

        val metodos = listOf<Pair<String, () -> BluetoothSocket>>(
            "SDP inseguro" to { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            "SDP seguro" to { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            "canal 1 inseguro" to {
                device.javaClass
                    .getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                    .invoke(device, 1) as BluetoothSocket
            },
            "canal 1 seguro" to {
                device.javaClass
                    .getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    .invoke(device, 1) as BluetoothSocket
            }
        )

        for ((etiqueta, crear) in metodos) {
            try {
                cerrar()                 // suelta cualquier socket anterior
                val s = crear()
                s.connect()              // bloquea hasta conectar o fallar
                socket = s
                inputStream = s.inputStream
                escuchando = true
                metodoUsado = etiqueta
                return true
            } catch (e: Exception) {
                ultimoError = e.message ?: ultimoError
                try { socket?.close() } catch (_: Exception) { }
                socket = null
                inputStream = null
                try { Thread.sleep(400) } catch (_: InterruptedException) { }
            }
        }
        return false
    }

    /**
     * Lee el socket en un hilo aparte y entrega una linea completa cada vez que
     * aparece un '\n'. El contenido de cada linea lo interpreta ProtocoloArduino.
     */
    fun escuchar(onLinea: (String) -> Unit, onCerrado: (String?) -> Unit = {}) {
        val input = inputStream ?: run { onCerrado("sin stream de entrada"); return }
        escuchando = true
        Thread {
            val buffer = ByteArray(1024)
            val sb = StringBuilder()
            var motivo: String? = null
            try {
                while (escuchando) {
                    val n = input.read(buffer)
                    if (n < 0) { motivo = "fin de datos (el HC-05 cerro la conexion)"; break }
                    if (n > 0) {
                        sb.append(String(buffer, 0, n))
                        var i = sb.indexOf("\n")
                        while (i >= 0) {
                            val linea = sb.substring(0, i).trim()
                            sb.delete(0, i + 1)
                            if (linea.isNotEmpty()) onLinea(linea)
                            i = sb.indexOf("\n")
                        }
                    }
                }
            } catch (e: Exception) {
                motivo = e.message ?: "error de lectura"
            } finally {
                escuchando = false
                onCerrado(motivo)
            }
        }.start()
    }

    /** Corta la escucha y cierra el socket. */
    fun cerrar() {
        escuchando = false
        try { inputStream?.close() } catch (_: Exception) { }
        try { socket?.close() } catch (_: Exception) { }
        inputStream = null
        socket = null
    }

    fun estaConectado(): Boolean = socket?.isConnected == true
}
