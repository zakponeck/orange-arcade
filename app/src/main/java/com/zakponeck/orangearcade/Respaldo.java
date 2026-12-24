package com.zakponeck.orangearcade;

/**
 * Lógica pura del respaldo ZIP (sin Android, probada en JVM):
 * decide a qué ruta segura va cada entrada al restaurar, para que un
 * ZIP ajeno nunca escriba fuera de las carpetas de la app.
 */
final class Respaldo {
    private Respaldo() { }

    static boolean esDatosOrange(String entrada) {
        return "orange-data.txt".equals(entrada);
    }

    /**
     * Ruta relativa destino de una entrada del respaldo, o null si se
     * descarta. Solo entran saves/states/covers/system; estados y system
     * conservan un nivel de subcarpeta (por juego), todo saneado.
     */
    static String rutaDestino(String entrada) {
        if (entrada == null || entrada.isEmpty() || entrada.endsWith("/")) return null;
        String[] parts = entrada.split("/");
        String name = Seguro.safe(parts[parts.length - 1]);
        // Nunca restaurar el marcador de cuarentena del autoguardado ni
        // temporales de escritura atómica: al abrir pondrían el auto.state
        // bueno en cuarentena o dejarían basura.
        if (name.equals("auto.loading") || name.contains(".tmp-") || name.contains(".bak-"))
            return null;
        String dir;
        if (entrada.startsWith("states/")) dir = "states";
        else if (entrada.startsWith("covers/")) dir = "covers";
        else if (entrada.startsWith("system/")) dir = "system";
        else if (entrada.startsWith("saves/")) dir = "saves";
        else return null;
        if ((dir.equals("states") || dir.equals("system")) && parts.length >= 3)
            return dir + "/" + Seguro.safe(parts[1]) + "/" + name;
        return dir + "/" + name;
    }
}
