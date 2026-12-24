package com.zakponeck.orangearcade;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * Verificación de ROMsets y aviso de BIOS/sets padre faltantes.
 *
 * Sin humo: no hay base de datos completa de MAME en la app (sería enorme y
 * cambia por versión). Lo que sí hace, de verdad:
 *  - Abre el ZIP y comprueba que no esté corrupto ni vacío, cuenta archivos
 *    y suma tamaños/CRC (lee cada entrada: si el CRC no cuadra, avisa).
 *  - Detecta sets conocidos que necesitan BIOS o set padre (Neo Geo, PGM,
 *    CPS-2 QSound, etc.) y avisa si ese ZIP no está junto a los juegos.
 *  - Detecta clones conocidos cuyo padre falta (lista parcial de comunes).
 * La BIOS no se incluye ni se descarga: la importas tú desde tus placas.
 */
public class RomCheck {
    // Topes anti ZIP-bomba al verificar/rominfo: leer CRC de todo sin límite
    // colgaría la app con un set corrupto o malicioso.
    static final int MAX_ENTRIES = 20000;
    static final long MAX_UNCOMPRESSED = 2L * 1024 * 1024 * 1024;
    // set -> BIOS/padre requerido (nombres de set MAME 2003-Plus comunes)
    static final Map<String,String> NEEDS = new HashMap<>();
    static final Set<String> BIOS_SETS = new HashSet<>(Arrays.asList(
        "neogeo","pgm","qsound","cps2","skns","decocass","playch10","vspsx",
        "nss","megaplay","megatech","stvbios","hng64","coh1000","coh1001",
        "coh1002","coh1002c","coh1002e","coh1002m","coh1002t","coh1002v",
        "aristmk5","aristmk6","macsbios","maxaflex","iteagle","naomi","awbios"));
    static {
        String[] neogeo = {"mslug","mslug2","mslugx","mslug3","mslug4","mslug5","kof94","kof95",
            "kof96","kof97","kof98","kof99","kof2000","kof2001","kof2002","kof2003","samsho",
            "samsho2","samsho3","samsho4","samsho5","fatfury1","fatfury2","fatfury3","fatfursp",
            "rbff1","rbff2","rbffspec","garou","aof","aof2","aof3","lastblad","lastbld2",
            "pulstar","blazstar","magdrop2","magdrop3","puzzledp","bustamove","pbobbl2n",
            "shocktro","shocktr2","nam1975","cyberlip","toppyrap","eightman","sengoku",
            "sengoku2","sengoku3","wjammers","socbrawl","superspy","burningf","legendos",
            "roboarmy","mutnat","ghostlop","zupapa","ganryu","nitd","s1945p","preisl2",
            "twinspri","bangbead","jockeygp","vliner","popbounc","androdun","bstars2",
            "supersidekicks","ssideki","ssideki2","ssideki3","ssideki4","neocup98","turfmast",
            "viewpoin","lastsold","ironclad","crossed","crswd2bl","neobombe","panicbom",
            "spinmast","goalx3","neodrift","overtop","ridhero","thrashrally","mosyougi",
            "mahretsu","quizdais","quizkof","stakwin","stakwin2","flipshot","fightfev",
            "gowcaizr","karnovr","wakuwak7","wh1","wh2","wh2j","whp","aodk","kizuna",
            "matrim","svc","svcplus","samsh5sp","kof2002b","mslug5b","neogeo"};
        for (String s : neogeo) if (!s.equals("neogeo")) NEEDS.put(s, "neogeo");
        String[] pgm = {"kov","kov2","kovplus","kovsh","kovshp","orlegend","orlegnd2",
            "ddp2","ddp3","espgal","ket","ketb","killbld","svg","theglad","puzzli2",
            "puzzli2s","photoply","drgw2","drgw3","dwpc","cp_3in1","hm_3in1","qy_3in1",
            "kof98pgm","jkinghm","martmast","olds","oldsplus","spectral","svgpcb"};
        for (String s : pgm) NEEDS.put(s, "pgm");
        String[] qsound = {"sfa","sfa2","sfa3","sfz2al","xmcota","xmvsf","mvsc","msh",
            "mshvsf","dstlk","nwarr","vsav","vsav2","vhunt2","ddtod","ddsom","sfa3b",
            "armwar","avsp","batcir","csclub","cybots","dimahoo","ecofghtr","gigawing",
            "gigawing2","megaman2","mmancp2u","progear","pzloop2","ringdest","spf2t",
            "ssf2","ssf2t","19xx","1944","1944j","batcirj","csclubj","dimahooj"};
        // CPS-2: la QSound va dentro del set en MAME 2003-Plus; solo aviso suave
        for (String s : qsound) NEEDS.putIfAbsent(s, "qsound*");
        NEEDS.put("skns", null); NEEDS.put("playch10", null);
        // clones comunes -> padre
        String[][] clones = {{"mslug2t","mslug2"},{"kof98k","kof98"},{"kof99e","kof99"},
            {"sf2ce","sf2"},{"sf2hf","sf2"},{"sfa2u","sfa2"},{"xmen6p","xmen"},
            {"tmnt2","tmnt"},{"simpsons2p","simpsons"},{"ddragon2","ddragon"},
            {"galaga84","galaga"},{"pacmanf","pacman"},{"mspacmnf","mspacman"},
            {"dkongjr","dkong"},{"bublbobl1","bublbobl"},{"snowbro2","snowbros"},
            {"snowbroa","snowbros"},{"cabal2","cabal"},{"gngc","gng"},{"ghoulsu","ghouls"}};
        for (String[] c : clones) NEEDS.put(c[0], c[1]);
    }

    public static boolean isBios(String set) { return BIOS_SETS.contains(set.toLowerCase(Locale.ROOT)); }

    /** BIOS/padre que falta para este set, o null si no falta nada conocido. */
    public static String missingFor(File rom, File romsDir) {
        String set = Seguro.base(rom.getName()).toLowerCase(Locale.ROOT);
        String need = NEEDS.get(set);
        if (need == null) return null;
        boolean soft = need.endsWith("*");
        String req = soft ? need.substring(0, need.length() - 1) : need;
        if (new File(romsDir, req + ".zip").isFile()) return null;
        // QSound: en MAME 2003-Plus suele ir dentro del propio set; no bloquear
        if (soft) return null;
        return req;
    }

    /** BIOS/padre que falta -> nombres de los juegos que lo necesitan. */
    public static Map<String, List<String>> missingReport(Collection<File> games, File romsDir) {
        Map<String, List<String>> out = new TreeMap<>();
        for (File g : games) {
            if (isBios(Seguro.base(g.getName()))) continue;
            String m = missingFor(g, romsDir);
            if (m == null) continue;
            List<String> l = out.get(m);
            if (l == null) { l = new ArrayList<>(); out.put(m, l); }
            l.add(Seguro.base(g.getName()));
        }
        return out;
    }

    /** CHD importados sin el ZIP del juego al lado (el CHD solo no abre). */
    public static List<String> chdSinZip(Collection<File> games) {
        Set<String> zips = new HashSet<>();
        for (File g : games) if (g.getName().toLowerCase(Locale.ROOT).endsWith(".zip"))
            zips.add(Seguro.base(g.getName()).toLowerCase(Locale.ROOT));
        List<String> out = new ArrayList<>();
        for (File g : games) if (g.getName().toLowerCase(Locale.ROOT).endsWith(".chd")
                && !zips.contains(Seguro.base(g.getName()).toLowerCase(Locale.ROOT)))
            out.add(g.getName());
        Collections.sort(out);
        return out;
    }

    public static class Report {
        public boolean ok; public int files; public long bytes;
        public String missing, detail;
    }

    /** Verifica integridad del ZIP (CRC real leyendo cada entrada). */
    public static Report verify(File rom, File romsDir) {
        Report r = new Report();
        r.missing = missingFor(rom, romsDir);
        StringBuilder sb = new StringBuilder();
        try (ZipFile z = new ZipFile(rom)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            byte[] buf = new byte[16384]; long leidos = 0; boolean tope = false;
            while (en.hasMoreElements() && !tope) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                r.files++;
                if (r.files > MAX_ENTRIES) { tope = true; break; }
                if (e.getSize() > 0) r.bytes += e.getSize();
                try (InputStream in = z.getInputStream(e)) {
                    int n;
                    while ((n = in.read(buf)) > 0) { /* leer = comprobar CRC */
                        leidos += n;
                        if (leidos > MAX_UNCOMPRESSED) { tope = true; break; }
                    }
                } catch (ZipException ze) {
                    sb.append("CRC dañado en ").append(e.getName()).append("\n");
                }
            }
            if (tope) sb.append("ZIP demasiado grande para verificar entero (tope "
                    + MAX_ENTRIES + " entradas / 2 GB sin comprimir).\n");
            r.ok = r.files > 0 && sb.length() == 0;
            if (r.files == 0) sb.append("ZIP vacío: no trae archivos de ROM.\n");
        } catch (Exception e) {
            r.ok = false;
            sb.append("No se pudo abrir el ZIP: ").append(e.getMessage()).append("\n");
        }
        if (r.missing != null)
            sb.append("Falta ").append(r.missing).append(".zip (BIOS/set padre) junto a los juegos. ")
              .append("Impórtalo desde ☰ → Importar ROMs / ZIP; la app no incluye ni descarga BIOS.\n");
        r.detail = sb.toString();
        return r;
    }

    public static String summary(File rom, File romsDir) {
        Report r = verify(rom, romsDir);
        return (r.ok && r.missing == null ? "✓ ROMset íntegro" : "⚠ Revisa este ROMset")
            + "\nArchivos dentro: " + r.files
            + "\nTamaño sin comprimir: " + (r.bytes / 1024) + " KB"
            + (r.detail.isEmpty() ? "" : "\n" + r.detail)
            + "\nNota: verificación de integridad y BIOS/padre conocidos; "
            + "no es la auditoría completa de MAME (esa depende de la versión del set).";
    }

    public static String parentOf(String set){
        String need=NEEDS.get(set.toLowerCase(Locale.ROOT));
        if(need==null||need.equals("neogeo")||need.equals("pgm")||need.endsWith("*"))return null;
        return need;
    }
    public static boolean isClone(String set){return parentOf(set)!=null;}
    /** Rominfo técnico + diagnóstico viejo/nuevo/hack sin base completa de MAME. */
    public static String romInfo(File rom,File romsDir){
        String set=Seguro.base(rom.getName()).toLowerCase(Locale.ROOT);
        StringBuilder sb=new StringBuilder();
        sb.append("Set: ").append(set).append("\nArchivo: ").append(rom.getName())
          .append(" · ").append(rom.length()/1024).append(" KB");
        String parent=parentOf(set), need=NEEDS.get(set);
        sb.append("\nTipo: ").append(isBios(set)?"BIOS/set padre":parent!=null?"Clon de "+parent:"Padre o set independiente");
        if(need!=null)sb.append("\nNecesita: ").append(need.replace("*"," (suele ir dentro en MAME 2003-Plus)"));
        String miss=missingFor(rom,romsDir);
        sb.append("\nBIOS/padre: ").append(miss==null?"✓ presente o no requerido":"⚠ falta "+miss+".zip");
        if(ArcadePlus.likelyHack(set))sb.append("\n⚠ Nombre tipo hack/bootleg/plus: tolerancia recomendada, prueba FBNeo y MAME.");
        if(rom.getName().toLowerCase(Locale.ROOT).endsWith(".chd")){
            sb.append("\nEs un disco CHD: no se abre solo, va junto al ZIP del juego ("
                    +set+".zip). Su integridad la comprueba el núcleo al cargar.");
            sb.append("\n\nNota honesta: sin base completa de MAME/FBNeo en la app no se certifica versión exacta del romset.");
            return sb.toString();
        }
        try(ZipFile z=new ZipFile(rom)){
            int n=0;long bytes=0;List<String> names=new ArrayList<>();
            Enumeration<? extends ZipEntry> en=z.entries();byte[] buf=new byte[8192];int bad=0;
            Set<String> vistos=new HashSet<>();int dup=0;long leidos=0;boolean tope=false;
            while(en.hasMoreElements()&&!tope){ZipEntry e=en.nextElement();if(e.isDirectory())continue;
                n++;if(n>MAX_ENTRIES){tope=true;break;}
                if(e.getSize()>0)bytes+=e.getSize();
                if(!vistos.add(e.getName().toLowerCase(Locale.ROOT)))dup++;
                if(names.size()<24)names.add(e.getName()+" · "
                    +(e.getSize()<0?"tamaño desconocido":e.getSize()+" B")
                    +" · CRC "+(e.getCrc()<0?"desconocido":Long.toHexString(e.getCrc())));
                try(InputStream in=z.getInputStream(e)){int r;
                    while((r=in.read(buf))>0){leidos+=r;
                        if(leidos>MAX_UNCOMPRESSED){tope=true;break;}}
                }catch(ZipException ze){bad++;}
            }
            if(tope)sb.append("\n⚠ ZIP enorme: rominfo cortado al tope ("
                    +MAX_ENTRIES+" entradas / 2 GB); puede ser ZIP-bomba o set corrupto.");
            if(dup>0)sb.append("\n⚠ "+dup+" entrada(s) duplicada(s) dentro del ZIP.");
            sb.append("\nEntradas ROM: ").append(n).append(" · sin comprimir ").append(bytes/1024).append(" KB");
            sb.append("\nCRC interno: ").append(bad==0?"✓ íntegro":"⚠ "+bad+" entrada(s) dañada(s)");
            sb.append("\nDiagnóstico romset: ");
            if(n==0)sb.append("vacío, no abre.");
            else if(bad>0)sb.append("ZIP dañado o hack con CRC distinto; reimporta o prueba tolerancia.");
            else if(miss!=null)sb.append("incompleto para este núcleo: falta padre/BIOS, típico de set nuevo/clon sin padre.");
            else if(parent!=null)sb.append("clon con padre presente; si falla, puede ser romset de otra versión.");
            else sb.append("estructura íntegra; si el núcleo no abre, sospecha romset viejo/nuevo distinto a MAME 2003-Plus/FBNeo y prueba el otro núcleo.");
            sb.append("\n\nEntradas (primeras ").append(names.size()).append("):");
            for(String x:names)sb.append("\n• ").append(x);
        }catch(Exception e){
            sb.append("\nNo es ZIP legible: ").append(e.getMessage());
            if(rom.getName().toLowerCase(Locale.ROOT).endsWith(".7z"))
                sb.append("\nImporta el .7z desde ☰ y se convierte a ZIP de set.");
        }
        sb.append("\n\nNota honesta: sin base completa de MAME/FBNeo en la app no se certifica versión exacta del romset; esto diagnostica integridad, padre/BIOS, clon y hack probable.");
        return sb.toString();
    }
}
