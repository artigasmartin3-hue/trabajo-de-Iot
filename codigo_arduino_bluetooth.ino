// Medidor de tiempo de reaccion - Bluetooth HC-05 (protocolo DATO;/INFO;)
// Variante SIN buzzer y SIN sensor de luz (LDR).
// Conexion HC-05: SoftwareSerial bt(11, 2)  ->  TXD->D11 directo, RXD<-D2 con divisor 1k+2k.

#include <Wire.h>
#include <LiquidCrystal_I2C.h>
#include <SoftwareSerial.h>

const uint8_t PIN_TRIG   = 9;
const uint8_t PIN_ECHO   = 10;
const uint8_t PIN_LED_V  = 3;
const uint8_t PIN_LED_R  = 4;


const uint8_t PIN_BT_RX  = 11;   
const uint8_t PIN_BT_TX  = 2;    
SoftwareSerial bt(PIN_BT_RX, PIN_BT_TX);

const float UMBRAL_CM      = 15.0;
const unsigned long TIMEOUT = 25000;
const unsigned long DURACION_VERDE = 3000;

const unsigned long LIMITE_RAPIDO   = 250;
const unsigned long LIMITE_PROMEDIO = 400;

LiquidCrystal_I2C lcd(0x27, 16, 2);

unsigned long mejorTiempo = 0;
unsigned long sumaTiempos = 0;
unsigned int  numIntentos = 0;

void setup() {
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_LED_V, OUTPUT);
  pinMode(PIN_LED_R, OUTPUT);
  Serial.begin(9600);
  bt.begin(9600);              // <-- inicia el Bluetooth
  randomSeed(analogRead(A1));

  lcd.init();
  lcd.backlight();
  lcd.setCursor(0, 0);
  lcd.print("Test de reaccion");
  lcd.setCursor(0, 1);
  lcd.print("Acerca la mano");
  Serial.println("Acerca la mano al sensor para empezar.");
}

float medirDistancia() {
  digitalWrite(PIN_TRIG, LOW);  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH); delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);
  unsigned long dur = pulseIn(PIN_ECHO, HIGH, TIMEOUT);
  if (dur == 0) return -1;
  return dur * 0.0343 / 2.0;
}

bool manoDetectada() {
  float d = medirDistancia();
  return (d > 0 && d < UMBRAL_CM);
}

void esperarManoFuera() {
  while (manoDetectada()) delay(30);
}

String clasificar(unsigned long ms) {
  if (ms < LIMITE_RAPIDO)        return "RAPIDO";
  else if (ms < LIMITE_PROMEDIO) return "PROMEDIO";
  else                           return "LENTO";
}

void mostrarResultado(unsigned long ms) {
  numIntentos++;
  sumaTiempos += ms;
  if (mejorTiempo == 0 || ms < mejorTiempo) mejorTiempo = ms;
  unsigned long promedio = sumaTiempos / numIntentos;
  String nivel = clasificar(ms);

  lcd.clear();
  lcd.setCursor(0, 0);
  lcd.print("Reaccion:");
  lcd.print(ms);
  lcd.print("ms");
  lcd.setCursor(0, 1);
  lcd.print("Nivel: ");
  lcd.print(nivel);

  Serial.print("Reaccion: ");       Serial.print(ms);
  Serial.print(" ms | Nivel: ");    Serial.print(nivel);
  Serial.print(" | Mejor: ");       Serial.print(mejorTiempo);
  Serial.print(" ms | Promedio: "); Serial.print(promedio);
  Serial.println(" ms");

  // Línea para la app Android por Bluetooth
  bt.print("DATO;");
  bt.print(ms);
  bt.print(";");
  bt.println(nivel);
}

void loop() {
  // 1) Reposo: ROJO encendido, esperar que acerquen y retiren la mano
  digitalWrite(PIN_LED_R, HIGH);
  digitalWrite(PIN_LED_V, LOW);
  while (!manoDetectada()) delay(30);
  esperarManoFuera();

  // 2) Pausa de 2 s tras detectar la mano, luego "Espera al verde"
  delay(2000);
  lcd.clear();
  lcd.setCursor(0, 0);
  lcd.print("Espera al verde");

  // 3) Ventana de 30 s: el verde se prende en un instante aleatorio
  unsigned long instanteVerde = random(1000, 30000);
  unsigned long t0 = millis();
  bool salidaFalsa = false;
  while (millis() - t0 < instanteVerde) {
    if (manoDetectada()) { salidaFalsa = true; break; }
  }

  // Salida en falso
  if (salidaFalsa) {
    lcd.clear();
    lcd.setCursor(0, 0);
    lcd.print("Salida en falso");
    Serial.println("Salida en falso");
    bt.println("INFO;Salida en falso");
    for (int i = 0; i < 4; i++) {
      digitalWrite(PIN_LED_R, LOW);  delay(120);
      digitalWrite(PIN_LED_R, HIGH); delay(120);
    }
    esperarManoFuera();
    delay(1000);
    return;
  }

  // 4) Estimulo: se apaga ROJO, se prende VERDE y arranca medicion
  digitalWrite(PIN_LED_R, LOW);
  digitalWrite(PIN_LED_V, HIGH);
  unsigned long tEstimulo = millis();
  bool reacciono = false;

  while (millis() - tEstimulo < DURACION_VERDE) {
    if (manoDetectada()) { reacciono = true; break; }
  }
  unsigned long reaccion = millis() - tEstimulo;
  digitalWrite(PIN_LED_V, LOW);

  if (!reacciono) {
    lcd.clear();
    lcd.setCursor(0, 0);
    lcd.print("Muy lento!");
    lcd.setCursor(0, 1);
    lcd.print("Intenta de nuevo");
    Serial.println("Sin reaccion (timeout)");
    bt.println("INFO;Muy lento");
    esperarManoFuera();
    delay(1500);
    return;
  }

  mostrarResultado(reaccion);
  esperarManoFuera();
  delay(2000);
}