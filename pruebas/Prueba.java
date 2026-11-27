import java.util.*;

/**
 * Replica FIEL (linea por linea) de:
 *   - ProtocoloArduino.interpretar(...)  [parser de contenido]
 *   - BluetoothHelper.escuchar(...)      [troceo del stream en lineas por '\n']
 * Permite probar la logica exacta que se enviara en la app, sin Android SDK.
 */
public class Prueba {

    // ---------- Modelo de resultado (equivalente a sealed class Lectura) ----------
    static final int MEDIDA=0, AVISO=1, IGNORAR=2;
    static class Lectura {
        int tipo; int ms; String txt;
        static Lectura medida(int ms,String niv){Lectura l=new Lectura();l.tipo=MEDIDA;l.ms=ms;l.txt=niv;return l;}
        static Lectura aviso(String m){Lectura l=new Lectura();l.tipo=AVISO;l.txt=m;return l;}
        static Lectura ignorar(){Lectura l=new Lectura();l.tipo=IGNORAR;return l;}
        public String toString(){
            if(tipo==MEDIDA) return "Medida("+ms+","+txt+")";
            if(tipo==AVISO)  return "Aviso("+txt+")";
            return "Ignorar";
        }
        public boolean equals(Object o){ if(!(o instanceof Lectura))return false; Lectura b=(Lectura)o;
            return tipo==b.tipo && ms==b.ms && Objects.equals(txt,b.txt); }
    }

    static final Set<String> NIVELES = new HashSet<>(Arrays.asList("RAPIDO","PROMEDIO","LENTO"));

    static Integer toIntOrNull(String s){ try { return Integer.valueOf(s.trim()); } catch(Exception e){ return null; } }

    // ----- Mirror de ProtocoloArduino.interpretar -----
    static Lectura interpretar(String crudo){
        String linea = crudo.trim();
        if (linea.isEmpty()) return Lectura.ignorar();
        String arriba = linea.toUpperCase(Locale.ROOT);
        if (arriba.startsWith("DATO;"))      return medida(linea.substring(5), ';');
        if (arriba.startsWith("INFO;"))      return avisoDesde(linea.substring(5).trim());
        if (arriba.startsWith("REACCION:"))  return legacy(linea.substring(9));
        return Lectura.ignorar();
    }
    static Lectura medida(String resto, char sep){
        int i = resto.indexOf(sep);
        if (i < 0) return Lectura.ignorar();
        Integer ms = toIntOrNull(resto.substring(0,i));
        if (ms == null) return Lectura.ignorar();
        if (ms < 0) return Lectura.ignorar();
        String nivel = resto.substring(i+1).trim().toUpperCase(Locale.ROOT);
        return NIVELES.contains(nivel) ? Lectura.medida(ms, nivel) : Lectura.ignorar();
    }
    static Lectura avisoDesde(String m){ return m.isEmpty()? Lectura.ignorar() : Lectura.aviso(m); }
    static Lectura legacy(String resto){
        int i = resto.indexOf(':');
        if (i < 0) return Lectura.ignorar();
        String nivel = resto.substring(i+1).trim().toUpperCase(Locale.ROOT);
        if (nivel.equals("FALSO"))   return Lectura.aviso("Salida en falso");
        if (nivel.equals("TIMEOUT")) return Lectura.aviso("Muy lento");
        if (NIVELES.contains(nivel)){
            Integer ms = toIntOrNull(resto.substring(0,i));
            if (ms == null || ms < 0) return Lectura.ignorar();
            return Lectura.medida(ms, nivel);
        }
        return Lectura.ignorar();
    }

    // ----- Mirror del troceo de BluetoothHelper.escuchar (procesa un chunk) -----
    static void procesarChunk(StringBuilder sb, byte[] buffer, int bytes, List<String> salida){
        if (bytes > 0){
            String texto = new String(buffer, 0, bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
            sb.append(texto);
            int idx = sb.indexOf("\n");
            while (idx != -1){
                String linea = sb.substring(0, idx).trim();
                sb.delete(0, idx + 1);
                if (!linea.isEmpty()) salida.add(linea);
                idx = sb.indexOf("\n");
            }
        }
    }

    // ---------- Infra de test ----------
    static int pass=0, fail=0;
    static void check(String caso, Object got, Object exp){
        boolean ok = Objects.equals(got, exp);
        if(ok) pass++; else { fail++; System.out.println("FALLA ["+caso+"] got="+got+" exp="+exp); }
    }

    public static void main(String[] a){
        // 1) Parser directo
        Object[][] casos = {
            {"DATO;287;RAPIDO",        Lectura.medida(287,"RAPIDO")},
            {"DATO;350;PROMEDIO",      Lectura.medida(350,"PROMEDIO")},
            {"DATO;999;LENTO",         Lectura.medida(999,"LENTO")},
            {"DATO;0;RAPIDO",          Lectura.medida(0,"RAPIDO")},
            {"INFO;Salida en falso",   Lectura.aviso("Salida en falso")},
            {"INFO;Muy lento",         Lectura.aviso("Muy lento")},
            {"REACCION:287:RAPIDO",    Lectura.medida(287,"RAPIDO")},
            {"REACCION:0:FALSO",       Lectura.aviso("Salida en falso")},
            {"REACCION:0:TIMEOUT",     Lectura.aviso("Muy lento")},
            {"REACCION:412:LENTO",     Lectura.medida(412,"LENTO")},
            {"dato;100;rapido",        Lectura.medida(100,"RAPIDO")},
            {"  DATO;120;PROMEDIO  ",  Lectura.medida(120,"PROMEDIO")},
            {"DATO;300;PROMEDIO\r",    Lectura.medida(300,"PROMEDIO")},
            {"DATO;abc;RAPIDO",        Lectura.ignorar()},
            {"DATO;120;TURBO",         Lectura.ignorar()},
            {"DATO;120",               Lectura.ignorar()},
            {"DATO;-5;RAPIDO",         Lectura.ignorar()},
            {"INFO;",                  Lectura.ignorar()},
            {"",                       Lectura.ignorar()},
            {"   ",                    Lectura.ignorar()},
            {"hola mundo",             Lectura.ignorar()},
            {"REACCION:abc:RAPIDO",    Lectura.ignorar()},
        };
        for(Object[] c: casos) check("parse:"+c[0], interpretar((String)c[0]), c[1]);

        // 2) Troceo end-to-end: convierte chunks de bytes en lineas y las interpreta
        // Escenario A: dos lineas completas en un chunk
        endToEnd("A: dos lineas", new String[]{"DATO;287;RAPIDO\r\nINFO;Muy lento\r\n"},
                 Arrays.asList(Lectura.medida(287,"RAPIDO"), Lectura.aviso("Muy lento")));
        // Escenario B: una linea partida entre dos chunks
        endToEnd("B: linea partida", new String[]{"DATO;3","50;PROMEDIO\r\n"},
                 Arrays.asList(Lectura.medida(350,"PROMEDIO")));
        // Escenario C: lineas vacias intercaladas se ignoran
        endToEnd("C: vacias", new String[]{"INFO;Salida en falso\r\n\r\n\n"},
                 Arrays.asList(Lectura.aviso("Salida en falso")));
        // Escenario D: sin newline final -> no emite todavia
        endToEnd("D: sin \\n final", new String[]{"DATO;200;RAPIDO"},
                 Collections.<Lectura>emptyList());
        // Escenario E: secuencia realista de una partida
        endToEnd("E: partida", new String[]{
                 "DATO;412;LENTO\r\n", "INFO;Salida en falso\r\n", "DATO;231;RAPIDO\r\n", "DATO;360;PROMEDIO\r\n"},
                 Arrays.asList(Lectura.medida(412,"LENTO"), Lectura.aviso("Salida en falso"),
                               Lectura.medida(231,"RAPIDO"), Lectura.medida(360,"PROMEDIO")));
        // Escenario F: byte-a-byte (worst case de fragmentacion)
        String flujo = "DATO;287;RAPIDO\r\nINFO;Muy lento\r\n";
        String[] unocada = new String[flujo.length()];
        for(int i=0;i<flujo.length();i++) unocada[i]=String.valueOf(flujo.charAt(i));
        endToEnd("F: byte-a-byte", unocada,
                 Arrays.asList(Lectura.medida(287,"RAPIDO"), Lectura.aviso("Muy lento")));

        System.out.println("\nRESULTADO: "+pass+" pasaron, "+fail+" fallaron.");
        if(fail>0) System.exit(1);
    }

    static void endToEnd(String nombre, String[] chunks, List<Lectura> esperadas){
        StringBuilder sb = new StringBuilder();
        List<String> lineas = new ArrayList<>();
        for(String ch: chunks){
            byte[] b = ch.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            procesarChunk(sb, b, b.length, lineas);
        }
        List<Lectura> got = new ArrayList<>();
        for(String ln: lineas){
            Lectura r = interpretar(ln);
            if(r.tipo != IGNORAR) got.add(r); // la app ignora las no reconocidas
        }
        check(nombre, got, esperadas);
    }
}
