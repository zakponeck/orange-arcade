package com.zakponeck.orangearcade;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** Pruebas en JVM de la lógica pura (sin Android). Falla con código 1 si algo no cuadra. */
public class ArcadeLogicTest {
    static int fallos = 0, total = 0;
    static void ok(boolean c, String n) { total++; if (!c) { fallos++; System.out.println("FALLA: " + n); } }

    public static void main(String[] a) throws Exception {
        // safe(): nunca separadores ni . ni ..
        ok(Seguro.safe("..").equals("_.."), "safe ..");
        ok(Seguro.safe(".").equals("_."), "safe .");
        ok(Seguro.safe("").equals("_"), "safe vacío");
        ok(Seguro.safe("../../etc/passwd").equals(".._.._etc_passwd"), "safe ruta");
        ok(!Seguro.safe("a/b\\c").contains("/") && !Seguro.safe("a/b\\c").contains("\\"), "safe separadores");
        ok(Seguro.safe("mslug.zip").equals("mslug.zip"), "safe normal");
        ok(Seguro.safe("Año ñ.zip").equals("A_o _.zip"), "safe acentos");
        // base()
        ok(Seguro.base("mslug.zip").equals("mslug"), "base zip");
        ok(Seguro.base("sin").equals("sin"), "base sin extensión");
        ok(Seguro.base(".oculto").equals(".oculto"), "base oculto");
        // RomCheck
        ok(RomCheck.isBios("neogeo") && RomCheck.isBios("PGM") && !RomCheck.isBios("mslug"), "isBios");
        File dir = Files.createTempDirectory("arc").toFile();
        File mslug = new File(dir, "mslug.zip"), kov = new File(dir, "kov.zip"), pac = new File(dir, "pacman.zip");
        for (File f : new File[]{mslug, kov, pac}) f.createNewFile();
        ok("neogeo".equals(RomCheck.missingFor(mslug, dir)), "mslug pide neogeo");
        ok("pgm".equals(RomCheck.missingFor(kov, dir)), "kov pide pgm");
        ok(RomCheck.missingFor(pac, dir) == null, "pacman no pide nada");
        Map<String, List<String>> rep = RomCheck.missingReport(Arrays.asList(mslug, kov, pac), dir);
        ok(rep.size() == 2 && rep.get("neogeo").contains("mslug") && rep.get("pgm").contains("kov"), "reporte");
        new File(dir, "neogeo.zip").createNewFile();
        ok(RomCheck.missingFor(mslug, dir) == null, "con neogeo ya no falta");
        ok(RomCheck.missingReport(Arrays.asList(mslug, new File(dir, "neogeo.zip")), dir).isEmpty(), "BIOS no cuenta como juego");
        ok("mslug2".equals(RomCheck.NEEDS.get("mslug2t")), "clon -> padre");
        System.out.println((total - fallos) + "/" + total + " pruebas OK");
        System.exit(fallos == 0 ? 0 : 1);
    }
}
