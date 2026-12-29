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
        // v1.6 ArcadePlus
        ok(ArcadePlus.meta("mslug","")!=null&&ArcadePlus.meta("mslug","").genre.equals("Acción"),"meta builtin");
        ok(ArcadePlus.meta("desconocido","")==null,"meta sin datos");
        String merged=ArcadePlus.mergeMeta("","juego1,Mi Juego,Pelea,2000,SNK,2,Horizontal,6,Palanca");
        ok(ArcadePlus.metaCount(merged)==1&&ArcadePlus.metaMatches(ArcadePlus.meta("juego1",merged),"Género:Pelea"),"meta csv");
        ok(ArcadePlus.tags("Pelea, 90s, Pelea").size()==2,"tags");
        ok(ArcadePlus.recommend("10,10,0,600,10","10,5,2,300,10",true).contains("MAME"),"compat recomienda");
        ok(ArcadePlus.compatLine("MAME","2,2,0,120,2").contains("FPS"),"compat fps");
        Map<String,String> prints=new HashMap<>();prints.put("a.zip","x");prints.put("b.zip","x");prints.put("c.zip","y");
        ok(ArcadePlus.duplicateGroups(prints).size()==1,"duplicados");
        File z1=new File(dir,"uno.zip"),z2=new File(dir,"otro.zip");
        for(File z:new File[]{z1,z2})try(java.util.zip.ZipOutputStream zo=new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(z))){
            zo.putNextEntry(new java.util.zip.ZipEntry("rom.bin"));zo.write(new byte[]{1,2,3});zo.closeEntry();}
        ok(ArcadePlus.fingerprint(z1).equals(ArcadePlus.fingerprint(z2)),"huella zip mismo contenido");
        ok(ArcadePlus.cheatMatches("Vidas:: ABC","vidas",false,new HashSet<>()),"cheat buscar");
        ok(ArcadePlus.classifyIp("192.168.1.5").contains("WiFi"),"ip wifi");
        ok(ArcadePlus.classifyIp("100.80.1.2").contains("VPN"),"ip vpn");
        ok(ArcadePlus.cleanChat(" hola\n mundo ").equals("hola  mundo"),"chat limpio");
        Map<String,String> oldM=ArcadePlus.manifest("a|1\nb|2"),newM=ArcadePlus.manifest("a|1\nb|3\nc|4");
        ok(ArcadePlus.changedPaths(oldM,newM).size()==2,"incremental cambios");
        ok(ArcadePlus.validBackupEntry("orange-manifest.txt")&&!ArcadePlus.validBackupEntry("../evil"),"backup valido");
        ok(ArcadePlus.systemOf("sf2",null).equals("CPS-1"),"sistema cps1");
        ok(ArcadePlus.systemOf("sfa3",null).equals("CPS-2"),"sistema cps2");
        ok(ArcadePlus.systemOf("mslug",null).equals("Neo Geo"),"sistema neogeo");
        ok(ArcadePlus.systemOf("kov",null).equals("PGM"),"sistema pgm");
        ok(ArcadePlus.likelyHack("kof2002b"),"hack probable");
        ok(RomCheck.isClone("sf2ce")&&"sf2".equals(RomCheck.parentOf("sf2ce")),"clon padre");
        ok(ArcadePlus.macroSteps("16:0;256:8;0:8")==3,"macro pasos");
        ok(ArcadePlus.macroClean("x;y:2;1:9999").equals("1:600"),"macro limpia");
        // v1.6.1: atómico con topes, versión, marcador de cuarentena
        File dest=new File(dir,"mslug.state");
        Seguro.writeAtomic(dest,new byte[]{1,2,3});
        ok(dest.length()==3,"atomico escribe");
        boolean tope=false;
        try{ Seguro.copyAtomic(new java.io.ByteArrayInputStream(new byte[100]),dest,10); }
        catch(java.io.IOException e){ tope=true; }
        ok(tope&&dest.length()==3,"tope no destruye el archivo bueno");
        ok(dir.list((d,n)->n.contains(".tmp-")).length==0,"sin temporales tras fallo");
        Seguro.writeAtomic(dest,new byte[]{9});
        ok(dest.length()==1&&Files.readAllBytes(dest.toPath())[0]==9,"atomico pisa al terminar bien");
        ok(Seguro.compareVersion("v1.6.1","1.6.0")>0,"version nueva");
        ok(Seguro.compareVersion("1.6.0","v1.6.0")==0,"version igual");
        ok(Seguro.compareVersion("1.5.9","1.6.0")<0,"version vieja");
        ok(Seguro.compareVersion("v1.10.0","1.9.9")>0,"version numerica no lexicografica");
        ok(Respaldo.rutaDestino("states/mslug/auto.loading")==null,"respaldo no restaura marcador");
        ok(Respaldo.rutaDestino("states/mslug/1.state.tmp-123")==null,"respaldo no restaura temporal");
        ok("states/mslug/auto.state".equals(Respaldo.rutaDestino("states/mslug/auto.state")),"respaldo auto.state si");
        // rominfo CHD claro y ZIP con duplicados
        File chd2=new File(dir,"kinst2.chd"); chd2.createNewFile();
        ok(RomCheck.romInfo(chd2,dir).contains("disco CHD"),"rominfo chd");
        File dupZip=new File(dir,"dup.zip");
        try(java.util.zip.ZipOutputStream zo=new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(dupZip))){
            zo.putNextEntry(new java.util.zip.ZipEntry("a.bin"));zo.write(1);zo.closeEntry();
        }
        ok(RomCheck.romInfo(dupZip,dir).contains("CRC interno"),"rominfo zip ok");
        // v1.6.3 estadísticas y azar
        ok(ArcadePlus.formatDuration(0).equals("0 min"),"duracion cero");
        ok(ArcadePlus.formatDuration(45*60000L).equals("45 min"),"duracion minutos");
        ok(ArcadePlus.formatDuration(125*60000L).equals("2 h 5 min"),"duracion horas");
        ok(ArcadePlus.formatBytes(512).equals("512 B"),"bytes B");
        ok(ArcadePlus.formatBytes(1536).equals("1.5 KB"),"bytes KB");
        ok(ArcadePlus.formatBytes(5*1048576L).equals("5.0 MB"),"bytes MB");
        ok(ArcadePlus.randomIndex(0,42)==-1,"azar vacio");
        int ri=ArcadePlus.randomIndex(10,42);
        ok(ri>=0&&ri<10&&ri==ArcadePlus.randomIndex(10,42),"azar en rango y determinista por semilla");
        // v1.6.4 ocultar/mostrar botón por botón
        ok(!PadHidden.hideable(-1),"menu nunca se oculta");
        ok(PadHidden.hideable(-2)&&PadHidden.hideable(-5)&&PadHidden.hideable(-6)&&PadHidden.hideable(-3)&&PadHidden.hideable(-4),"rewind/burst/p1p2/dpad/rstick ocultables");
        ok(PadHidden.hideable(0)&&PadHidden.hideable(8),"botones de juego ocultables");
        ok("v11_snes_2_h_COIN".equals(PadHidden.prefKey("v11_snes_2","COIN")),"clave oculto ambito");
        ok(!PadHidden.prefKey("k","A").contains("_x_")&&!PadHidden.prefKey("k","A").contains("_s_"),"oculto no pisa posicion/tamano");
        ok(PadHidden.hideableNames(true,false).length==12,"12 ocultables 6 botones");
        ok(PadHidden.hideableNames(true,true).length==13,"13 ocultables doble palanca");
        ok(PadHidden.hideableNames(false,false).length==8,"8 ocultables sin 6 botones");
        java.util.List<String> hn=java.util.Arrays.asList(PadHidden.hideableNames(true,true));
        ok(hn.contains("D-PAD")&&hn.contains("COIN")&&hn.contains("START")&&hn.contains("BURST")&&hn.contains("P1/P2")&&hn.contains("R-STICK")&&!hn.contains("☰"),"inventario ocultable sin menu");
        ok(new java.util.HashSet<>(hn).size()==hn.size(),"sin duplicados ocultables");
        // v1.6.5 despacho exacto del menú (antes por prefijo emoji)
        ok(ArcadePlus.menuAction("🎬 Macros / combos","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("macros"),"macros no cae en clips");
        ok(ArcadePlus.menuAction("🎬 Clips MP4/GIF","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("clips"),"clips sigue clips");
        ok(ArcadePlus.menuAction("📺 Tate 90°","🎮 Normal","📺 Tate 90°","🖼 Sin overlay").equals("tate"),"tate no cae en shader");
        ok(ArcadePlus.menuAction("📺 Shader: Suave (sin shader)","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("shader"),"shader sigue shader");
        ok(ArcadePlus.menuAction("🎮 Normal","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("mode"),"modo normal no cae en editar");
        ok(ArcadePlus.menuAction("🎮 Editar controles · 2 ocultos","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("edit"),"editar sigue editar");
        ok(ArcadePlus.menuAction("🕹 Analógico (arrastra)","🕹 Analógico (arrastra)","📺 Normal","🖼 Sin overlay").equals("mode"),"analogico no cae en dip");
        ok(ArcadePlus.menuAction("🕹 DIP switches y servicio","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("dip"),"dip sigue dip");
        ok(ArcadePlus.menuAction("↺ Reiniciar juego","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("restart"),"reiniciar visible");
        ok(ArcadePlus.menuAction("Salir","🎮 Normal","📺 Normal","🖼 Sin overlay").equals("exit"),"salir");
        ok(ArcadePlus.menuAction("inventada","🎮 Normal","📺 Normal","🖼 Sin overlay").isEmpty(),"desconocida sin accion muda");
        // v1.6.5 presentación honesta
        ok(ArcadePlus.presentCap(1280,960,480)[1]==480&&ArcadePlus.presentCap(1280,960,480)[0]==640,"480p suave topa alto");
        ok(ArcadePlus.presentCap(640,480,1080)[0]==640&&ArcadePlus.presentCap(640,480,1080)[1]==480,"1080 no agranda");
        ok(ArcadePlus.presentCap(1280,960,0)[1]==960,"original sin tope");
        ok(ArcadePlus.presentName(720).contains("720p suave"),"nombre presentacion");
        // v1.6.5 Liberar espacio: solo derivados/temporales
        ok(ArcadePlus.isFreeable("cache/7z.tmp-1"),"liberar cache");
        ok(ArcadePlus.isFreeable("roms/mslug.zip.tmp-9"),"liberar tmp");
        ok(ArcadePlus.isFreeable("roms/cheat.dat"),"liberar cheat derivado");
        ok(ArcadePlus.isFreeable("roms/samples/mslug.zip"),"liberar samples derivado");
        ok(ArcadePlus.isFreeable("roms/mame2003-plus/artwork/x.png"),"liberar artwork derivado");
        ok(!ArcadePlus.isFreeable("roms/mslug.zip"),"nunca juego");
        ok(!ArcadePlus.isFreeable("roms/neogeo.zip"),"nunca neogeo");
        ok(!ArcadePlus.isFreeable("roms/kinst.chd"),"nunca chd");
        ok(!ArcadePlus.isFreeable("states/mslug/1.state"),"nunca estados");
        ok(!ArcadePlus.isFreeable("saves/mslug.sav"),"nunca saves");
        ok(!ArcadePlus.isFreeable("covers/mslug.png"),"nunca caratulas");
        ok(!ArcadePlus.isFreeable("system/samples/mslug.zip"),"samples original se conserva");
        // v1.6.6 clampIndex: respaldo ajeno fuera de rango no cierra la app
        ok(ArcadePlus.clampIndex(0,6)==0,"clampIndex cero");
        ok(ArcadePlus.clampIndex(5,6)==5,"clampIndex ultimo");
        ok(ArcadePlus.clampIndex(99,6)==5,"clampIndex alto acota");
        ok(ArcadePlus.clampIndex(-3,6)==0,"clampIndex negativo acota");
        ok(ArcadePlus.clampIndex(3,0)==0,"clampIndex sin lista");
        ok(ArcadePlus.clampDelay(99)==12&&ArcadePlus.clampDelay(-1)==0,"clampDelay rango");
        System.out.println((total - fallos) + "/" + total + " pruebas OK");
        System.exit(fallos == 0 ? 0 : 1);
    }
}
