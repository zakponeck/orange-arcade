package com.zakponeck.orangearcade;

/** Lógica pura (sin Android) para poder probarla en JVM. */
final class Seguro {
    private Seguro() { }

    /** Nombre de archivo seguro: sin separadores y nunca "." ni "..". */
    static String safe(String s) {
        String r = s.replaceAll("[^A-Za-z0-9._ -]", "_");
        return r.matches("\\.*") ? "_" + r : r;
    }

    /** Nombre sin extensión (igual que MainActivity.base). */
    static String base(String nombre) {
        int i = nombre.lastIndexOf('.');
        return i > 0 ? nombre.substring(0, i) : nombre;
    }
}
