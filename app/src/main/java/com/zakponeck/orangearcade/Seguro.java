package com.zakponeck.orangearcade;

import java.io.*;

/** Lógica pura (sin Android) para poder probarla en JVM. */
final class Seguro {
    private Seguro() { }

    /** Nombre de archivo seguro: sin separadores y nunca "." ni "..". */
    static String safe(String s) {
        String r = (s == null ? "" : s).replaceAll("[^A-Za-z0-9._ -]", "_");
        return r.matches("\\.*") ? "_" + r : r;
    }

    /** Nombre sin extensión (igual que MainActivity.base). */
    static String base(String nombre) {
        int i = nombre.lastIndexOf('.');
        return i > 0 ? nombre.substring(0, i) : nombre;
    }

    /** Copia con tope: si se pasa, lanza IOException sin escribir de más. */
    static long copyCapped(InputStream in, OutputStream out, long max) throws IOException {
        byte[] b = new byte[65536]; long total = 0; int n;
        while ((n = in.read(b)) > 0) {
            total += n;
            if (total > max) throw new IOException("archivo demasiado grande (tope "
                    + (max / 1048576) + " MB)");
            out.write(b, 0, n);
        }
        return total;
    }

    static byte[] readCapped(InputStream in, long max) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        copyCapped(in, bos, max);
        return bos.toByteArray();
    }

    /**
     * Escritura atómica: se escribe a un temporal en la misma carpeta y solo
     * al terminar se renombra sobre el destino. Si algo falla (tope, disco
     * lleno, corte), el archivo anterior queda intacto y el temporal se borra.
     */
    static long copyAtomic(InputStream in, File dest, long max) throws IOException {
        File parent = dest.getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, dest.getName() + ".tmp-" + System.nanoTime());
        try {
            long n;
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                n = copyCapped(in, o, max);
                o.flush();
                try { o.getFD().sync(); } catch (IOException ignored) { }
            }
            moveAtomic(tmp, dest);
            return n;
        } catch (IOException | RuntimeException e) {
            tmp.delete();
            throw e;
        }
    }

    static void writeAtomic(File dest, byte[] data) throws IOException {
        copyAtomic(new ByteArrayInputStream(data), dest, Math.max(1, data.length));
    }

    /** Renombra tmp sobre dest; si el sistema no deja pisar, aparta el viejo
     *  y lo restaura si el renombrado nuevo falla (nunca se pierde el bueno). */
    static void moveAtomic(File tmp, File dest) throws IOException {
        File parent = dest.getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
        if (tmp.renameTo(dest)) return;
        File bak = new File(parent, dest.getName() + ".bak-" + System.nanoTime());
        boolean apartado = dest.isFile() && dest.renameTo(bak);
        if (tmp.renameTo(dest)) { if (apartado) bak.delete(); return; }
        if (apartado) bak.renameTo(dest);
        throw new IOException("no se pudo guardar " + dest.getName());
    }

    /** Compara versiones tipo 1.6.1 (acepta v delante y sufijos). */
    static int compareVersion(String a, String b) {
        int[] x = versionParts(a), y = versionParts(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = (i < x.length ? x[i] : 0) - (i < y.length ? y[i] : 0);
            if (d != 0) return d < 0 ? -1 : 1;
        }
        return 0;
    }
    private static int[] versionParts(String v) {
        if (v == null) return new int[0];
        String s = v.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.startsWith("v")) s = s.substring(1);
        String[] p = s.split("[^0-9]+");
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (String q : p) if (!q.isEmpty()) {
            try { out.add(Integer.parseInt(q)); } catch (NumberFormatException ignored) { }
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }
}
