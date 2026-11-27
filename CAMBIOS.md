# Cambios aplicados a MonitorReaccionIoT

## Problema principal (por el que la app no mostraba ni guardaba nada)
El Arduino actual (HC-05) envía las líneas en el formato:

```
DATO;<ms>;<NIVEL>        p.ej. DATO;287;RAPIDO
INFO;<mensaje>           p.ej. INFO;Salida en falso / INFO;Muy lento
```

...pero la app esperaba el formato antiguo `REACCION:<ms>:<NIVEL>` (separador `:`).
Como ninguna línea real empezaba por `REACCION:`, la app **descartaba todas las
mediciones**: no se mostraba el tiempo ni se guardaba en el historial.

## Qué se cambió
1. **Nuevo archivo `ProtocoloArduino.kt`**: lógica pura (sin dependencias de Android)
   que interpreta cada línea y devuelve `Medida`, `Aviso` o `Ignorar`.
   - Entiende el formato actual `DATO;` / `INFO;`.
   - Mantiene compatibilidad con el antiguo `REACCION:` (incluidos
     `REACCION:0:FALSO` y `REACCION:0:TIMEOUT`).
   - Tolera mayúsculas/minúsculas, espacios y descarta líneas mal formadas.
2. **`MonitorActivity.kt`**: `escuchar()` ahora usa `ProtocoloArduino.interpretar(...)`.
   Las `Medida` se muestran y se guardan; las `Aviso` solo se muestran.
3. **Textos de interfaz**: se mantienen como "HC-05" (módulo real del montaje).
4. **`BluetoothHelper.kt`**: comentarios corregidos (ejemplo de protocolo real).
5. **`codigo_arduino_bluetooth.ino`**: firmware actual HC-05
   (`SoftwareSerial bt(11, 2)`, protocolo `DATO;`/`INFO;`), SIN buzzer y SIN sensor de luz (LDR).
6. **`README.md`**: sección de protocolo actualizada.

## El código de Arduino (.txt) NO se modificó
Su protocolo (`DATO;`) es la referencia correcta y coincide con la guía de
conexión del HC-05; lo prudente fue adaptar la app al Arduino, no al revés.

## Pruebas
`pruebas/Prueba.java` replica fielmente el troceo de `BluetoothHelper` y el parser
de `ProtocoloArduino` y los ejecuta en la JVM (28 casos, todos en verde):
parseo de ambos protocolos, mayúsculas/minúsculas, espacios, números inválidos,
negativos, basura, líneas vacías, líneas partidas entre lecturas y fragmentación
byte a byte.

Ejecutar:
```
cd pruebas && javac Prueba.java && java Prueba
```
