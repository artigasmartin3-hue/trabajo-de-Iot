package com.inacap.monitorreaccion

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pantalla principal: conecta al HC-05 y muestra en vivo los tiempos de reaccion
 * que manda el Arduino. Cada medicion recibida se guarda en SQLite.
 */
class MonitorActivity : AppCompatActivity() {

    private lateinit var db: DBHelper
    // Se inicializa en onCreate(): antes de ese momento el Context de la Activity
    // aun no esta listo y pedir applicationContext lanzaria NullPointerException.
    private lateinit var bt: BluetoothHelper
    private lateinit var usuario: String

    private lateinit var tvEstado: TextView
    private lateinit var tvTiempo: TextView
    private lateinit var tvNivel: TextView

    private val PERM_CODE = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitor)

        db = DBHelper(this)
        bt = BluetoothHelper(this)
        usuario = intent.getStringExtra("usuario") ?: "invitado"

        tvEstado = findViewById(R.id.tvEstado)
        tvTiempo = findViewById(R.id.tvTiempo)
        tvNivel = findViewById(R.id.tvNivel)
        val tvBienvenida = findViewById<TextView>(R.id.tvBienvenida)
        val btnConectar = findViewById<Button>(R.id.btnConectar)
        val btnHistorial = findViewById<Button>(R.id.btnHistorial)

        tvBienvenida.text = "Hola, $usuario"

        btnConectar.setOnClickListener {
            if (tienePermisos()) mostrarDispositivos() else pedirPermisos()
        }

        btnHistorial.setOnClickListener {
            val intent = Intent(this, HistorialActivity::class.java)
            intent.putExtra("usuario", usuario)
            startActivity(intent)
        }

        val btnCerrarSesion = findViewById<Button>(R.id.btnCerrarSesion)
        btnCerrarSesion.setOnClickListener {
            cerrarSesion()
        }
    }

    /**
     * Cierra la sesion de forma segura:
     *  - corta la conexion Bluetooth activa,
     *  - vuelve al Login limpiando TODA la pila de actividades
     *    (CLEAR_TASK + NEW_TASK), de modo que el boton "atras" del
     *    telefono no pueda devolver al usuario a una pantalla ya
     *    autenticada despues de haber cerrado la sesion.
     */
    private fun cerrarSesion() {
        bt.cerrar()
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun tienePermisos(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun pedirPermisos() {
        val permisos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        ActivityCompat.requestPermissions(this, permisos, PERM_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Verificamos que TODOS los permisos pedidos fueron concedidos,
        // no solo el primero (antes solo se revisaba grantResults[0]).
        val todosConcedidos = grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (requestCode == PERM_CODE && todosConcedidos) {
            mostrarDispositivos()
        } else {
            Toast.makeText(this, "Se necesitan permisos de Bluetooth", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mostrarDispositivos() {
        val dispositivos = bt.dispositivosEmparejados()
        if (dispositivos.isEmpty()) {
            Toast.makeText(this, "Empareja primero el HC-05 desde Ajustes de Android", Toast.LENGTH_LONG).show()
            return
        }

        val nombres = dispositivos.map { d ->
            try { "${d.name}\n${d.address}" } catch (e: SecurityException) { d.address }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, nombres)

        AlertDialog.Builder(this)
            .setTitle("Elige el HC-05")
            .setAdapter(adapter) { _, pos -> conectar(dispositivos[pos]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun conectar(device: BluetoothDevice) {
        tvEstado.text = "Conectando..."
        Thread {
            // Cerramos cualquier conexion previa antes de abrir una nueva.
            // Asi evitamos dejar un socket y un hilo de escucha "huerfanos"
            // si el usuario pulsa "Conectar" estando ya conectado.
            bt.cerrar()
            val ok = bt.conectar(device)
            runOnUiThread {
                if (ok) {
                    tvEstado.text = "Conectado (${bt.metodoUsado ?: "?"})"
                    escuchar()
                } else {
                    tvEstado.text = "No se pudo conectar"
                    val motivo = bt.ultimoError ?: "revisa que el HC-05 este encendido y emparejado"
                    Toast.makeText(this, "Error de conexion: $motivo", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun escuchar() {
        bt.escuchar(onLinea = { linea ->
            // MODO DIAGNOSTICO: mostramos en pantalla la linea CRUDA que llega del HC-05,
            // antes de interpretarla. Asi se ve si llega "DATO;...", basura (baudrate) o nada.
            runOnUiThread { tvEstado.text = "RX: $linea" }

            // El firmware actual (HC-05) envia "DATO;<ms>;<NIVEL>" e "INFO;<mensaje>".
            // ProtocoloArduino tambien acepta el formato antiguo "REACCION:<ms>:<NIVEL>".
            when (val r = ProtocoloArduino.interpretar(linea)) {
                is Lectura.Medida -> {
                    val fecha = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())
                    val guardado = db.guardarMedicion(usuario, r.ms, r.nivel, fecha)
                    runOnUiThread {
                        tvTiempo.text = "${r.ms} ms"
                        tvNivel.text = r.nivel
                        Toast.makeText(
                            this,
                            if (guardado) "Medicion guardada: ${r.ms} ms" else "No se pudo guardar en la BD",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is Lectura.Aviso -> runOnUiThread {
                    // Salida en falso / muy lento: se avisa pero no cuenta como medicion.
                    tvTiempo.text = "--"
                    tvNivel.text = r.mensaje
                }
                Lectura.Ignorar -> {
                    // Linea vacia o no reconocida: se ignora.
                }
            }
        }, onCerrado = { motivo ->
            // La escucha termino: el socket se cerro o fallo la lectura.
            // Esto delata si el HC-05 "conecta" pero el canal muere enseguida.
            runOnUiThread {
                tvEstado.text = "Conexion perdida" + (motivo?.let { ": $it" } ?: "")
            }
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        bt.cerrar()
    }
}
