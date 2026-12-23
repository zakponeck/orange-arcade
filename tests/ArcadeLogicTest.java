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
        // Respaldo: rutas seguras al restaurar (nunca fuera de la app)
        ok("saves/mslug.sav".equals(Respaldo.rutaDestino("saves/mslug.sav")), "respaldo saves");
        ok("states/mslug/1.state".equals(Respaldo.rutaDestino("states/mslug/1.state")), "respaldo states");
        ok("system/samples/zip".equals(Respaldo.rutaDestino("system/samples/zip")), "respaldo system");
        ok(Respaldo.rutaDestino("../../etc/passwd") == null, "respaldo traversal fuera");
        ok(Respaldo.rutaDestino("roms/mslug.zip") == null, "respaldo roms no entra");
        ok(Respaldo.rutaDestino("states/../../x.state").startsWith("states/"), "respaldo states saneado");
        ok(!Respaldo.rutaDestino("saves/../../evil").contains(".."), "respaldo sin ..");
        ok(Respaldo.rutaDestino("covers/") == null && Respaldo.rutaDestino("") == null, "respaldo vacíos");
        ok(Respaldo.esDatosOrange("orange-data.txt") && !Respaldo.esDatosOrange("saves/x"), "respaldo datos");
        // CHD sin ZIP al lado
        File kin = new File(dir, "kinst.chd"), kinz = new File(dir, "kinst.zip"), solo = new File(dir, "area51.chd");
        for (File f : new File[]{kin, kinz, solo}) f.createNewFile();
        java.util.List<String> chd = RomCheck.chdSinZip(Arrays.asList(kin, kinz, solo, mslug));
        ok(chd.size() == 1 && chd.contains("area51.chd"), "chd sin zip");
        // Roundtrip ZIP de respaldo: escribir y restaurar solo rutas válidas
        File zipF = new File(dir, "backup.zip");
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zipF))) {
            for (String e : new String[]{"saves/mslug.sav", "states/mslug/auto.state", "orange-data.txt", "../evil.txt"}) {
                z.putNextEntry(new java.util.zip.ZipEntry(e)); z.write(7); z.closeEntry();
            }
        }
        int validas = 0;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.FileInputStream(zipF))) {
            java.util.zip.ZipEntry e;
            while ((e = z.getNextEntry()) != null)
                if (Respaldo.esDatosOrange(e.getName()) || Respaldo.rutaDestino(e.getName()) != null) validas++;
        }
        ok(validas == 3, "roundtrip respaldo filtra evil");
        // Salas con nombre y contraseña (protocolo 3)
        NetPlay.Host hostStub = new NetPlay.Host() {
            public int localMask() { return 0; }
            public void remoteMask(int p, int m) { }
            public byte[] snapshot() { return null; }
            public void applySnapshot(byte[] st) { }
            public void status(String t) { }
        };
        NetPlay sala = new NetPlay(hostStub, true, "123456", "mslug.zip", 4);
        sala.setRoom("Sala de Brandon", "secreto");
        ok(sala.locked() && sala.roomName.equals("Sala de Brandon"), "sala nombre/candado");
        String hashOk = NetPlay.hashPass("123456", "secreto");
        ok(!hashOk.equals("secreto") && hashOk.length() == 64, "hash contraseña");
        ok(NetPlay.hashPass("123456", "").isEmpty(), "sin contraseña sin hash");
        ok(sala.validate(new String[]{"123456","mslug.zip","3","1.5.0","abc",hashOk}) == null, "entra con contraseña");
        ok(sala.validate(new String[]{"123456","mslug.zip","3","1.5.0","abc","mal"}) != null, "contraseña mala fuera");
        ok(sala.validate(new String[]{"123456","mslug.zip","2","1.4.1","abc",hashOk}) != null, "protocolo viejo fuera");
        NetPlay abierta = new NetPlay(hostStub, true, "123456", "mslug.zip", 2);
        abierta.setRoom("Abierta|x", "");
        ok(!abierta.locked() && !abierta.roomName.contains("|"), "sala abierta nombre saneado");
        ok(abierta.validate(new String[]{"123456","mslug.zip","3","1.5.0","abc",""}) == null, "sala abierta entra");
        ok(sala.inviteText().contains("Sala de Brandon") && !sala.inviteText().contains("secreto"), "invitación sin contraseña");
        System.out.println((total - fallos) + "/" + total + " pruebas OK");
        System.exit(fallos == 0 ? 0 : 1);
    }
}
