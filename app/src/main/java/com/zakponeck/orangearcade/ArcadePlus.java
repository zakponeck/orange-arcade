package com.zakponeck.orangearcade;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Lógica pura v1.6: metadatos, compatibilidad, duplicados, respaldo y red. */
final class ArcadePlus {
    private ArcadePlus(){}

    static final class Meta {
        final String set,title,genre,year,maker,players,orientation,buttons,control;
        Meta(String[] p){set=p[0];title=p[1];genre=p[2];year=p[3];maker=p[4];players=p[5];orientation=p[6];buttons=p[7];control=p[8];}
        String line(){return title+" · "+genre+" · "+year+" · "+maker+" · "+players+"P · "+orientation+" · "+buttons+" botones · "+control;}
        String csv(){return set+","+title+","+genre+","+year+","+maker+","+players+","+orientation+","+buttons+","+control;}
    }
    private static final Map<String,Meta> BUILTIN=new LinkedHashMap<>();
    private static void m(String s){String[] p=s.split(",",-1);BUILTIN.put(p[0],new Meta(p));}
    static {
        // Tabla mínima propia de sets comunes; sin datos = no se inventa.
        m("pacman,Pac-Man,Laberinto,1980,Namco,2,Vertical,0,Palanca");
        m("mspacman,Ms. Pac-Man,Laberinto,1981,Namco,2,Vertical,0,Palanca");
        m("galaga,Galaga,Disparos,1981,Namco,2,Vertical,1,Palanca");
        m("dkong,Donkey Kong,Plataformas,1981,Nintendo,2,Vertical,1,Palanca");
        m("frogger,Frogger,Acción,1981,Konami,2,Vertical,0,Palanca");
        m("1942,1942,Disparos,1984,Capcom,2,Vertical,2,Palanca");
        m("1943,1943,Disparos,1987,Capcom,2,Vertical,2,Palanca");
        m("bublbobl,Bubble Bobble,Plataformas,1986,Taito,2,Horizontal,2,Palanca");
        m("rastan,Rastan,Acción,1987,Taito,2,Horizontal,2,Palanca");
        m("contra,Contra,Acción,1987,Konami,2,Horizontal,2,Palanca");
        m("gradius,Gradius,Disparos,1985,Konami,2,Horizontal,2,Palanca");
        m("r-type,R-Type,Disparos,1987,Irem,2,Horizontal,2,Palanca");
        m("rtype,R-Type,Disparos,1987,Irem,2,Horizontal,2,Palanca");
        m("outrun,Out Run,Carreras,1986,Sega,1,Horizontal,2,Volante");
        m("shinobi,Shinobi,Acción,1987,Sega,2,Horizontal,3,Palanca");
        m("goldnaxe,Golden Axe,Beat em up,1989,Sega,2,Horizontal,3,Palanca");
        m("tmnt,Teenage Mutant Ninja Turtles,Beat em up,1989,Konami,4,Horizontal,2,Palanca");
        m("simpsons,The Simpsons,Beat em up,1991,Konami,4,Horizontal,2,Palanca");
        m("xmen,X-Men,Beat em up,1992,Konami,4,Horizontal,3,Palanca");
        m("ddragon,Double Dragon,Beat em up,1987,Technos,2,Horizontal,3,Palanca");
        m("finalfgt,Final Fight,Beat em up,1989,Capcom,2,Horizontal,2,Palanca");
        m("sf2,Street Fighter II,Pelea,1991,Capcom,2,Horizontal,6,Palanca");
        m("sf2ce,Street Fighter II Champion Edition,Pelea,1992,Capcom,2,Horizontal,6,Palanca");
        m("ssf2,Super Street Fighter II,Pelea,1993,Capcom,2,Horizontal,6,Palanca");
        m("mk,Mortal Kombat,Pelea,1992,Midway,2,Horizontal,5,Palanca");
        m("mk2,Mortal Kombat II,Pelea,1993,Midway,2,Horizontal,5,Palanca");
        m("kof98,The King of Fighters 98,Pelea,1998,SNK,2,Horizontal,4,Palanca");
        m("kof2002,The King of Fighters 2002,Pelea,2002,SNK,2,Horizontal,4,Palanca");
        m("mslug,Metal Slug,Acción,1996,SNK,2,Horizontal,3,Palanca");
        m("mslug2,Metal Slug 2,Acción,1998,SNK,2,Horizontal,3,Palanca");
        m("mslugx,Metal Slug X,Acción,1999,SNK,2,Horizontal,3,Palanca");
        m("mslug3,Metal Slug 3,Acción,2000,SNK,2,Horizontal,3,Palanca");
        m("garou,Garou Mark of the Wolves,Pelea,1999,SNK,2,Horizontal,4,Palanca");
        m("samsho2,Samurai Shodown II,Pelea,1994,SNK,2,Horizontal,4,Palanca");
        m("aof,Art of Fighting,Pelea,1992,SNK,2,Horizontal,4,Palanca");
        m("fatfury1,Fatal Fury,Pelea,1991,SNK,2,Horizontal,3,Palanca");
        m("pbobblen,Puzzle Bobble,Puzzle,1994,Taito,2,Horizontal,2,Palanca");
        m("puzzloop,Puzz Loop,Puzzle,1998,Mitchell,2,Horizontal,2,Trackball");
        m("arkanoid,Arkanoid,Puzzle,1986,Taito,2,Vertical,1,Spinner");
        m("centiped,Centipede,Disparos,1980,Atari,2,Vertical,1,Trackball");
        m("missile,Missile Command,Disparos,1980,Atari,2,Horizontal,3,Trackball");
        m("tempest,Tempest,Disparos,1981,Atari,2,Horizontal,2,Spinner");
        m("robotron,Robotron 2084,Disparos,1982,Williams,2,Horizontal,0,Doble palanca");
        m("smash,Smash TV,Disparos,1990,Williams,2,Horizontal,0,Doble palanca");
        m("area51,Area 51,Disparos,1995,Atari,2,Horizontal,1,Pistola");
        m("lethalj,Lethal Enforcers,Disparos,1992,Konami,2,Horizontal,1,Pistola");
        m("opwolf,Operation Wolf,Disparos,1987,Taito,1,Horizontal,2,Pistola");
        m("polepos,Pole Position,Carreras,1982,Namco,1,Horizontal,2,Volante");
        m("spyhunt,Spy Hunter,Carreras,1983,Bally Midway,1,Vertical,4,Volante");
        m("galaxian,Galaxian,Disparos,1979,Namco,2,Vertical,1,Palanca");
        m("invaders,Space Invaders,Disparos,1978,Taito,2,Vertical,1,Palanca");
        m("asteroid,Asteroids,Disparos,1979,Atari,2,Horizontal,5,Botones");
        m("defender,Defender,Disparos,1981,Williams,2,Horizontal,5,Palanca");
        m("joust,Joust,Acción,1982,Williams,2,Horizontal,1,Palanca");
        m("gauntlet,Gauntlet,Acción,1985,Atari,4,Horizontal,2,Palanca");
        m("dino,Cadillacs and Dinosaurs,Beat em up,1993,Capcom,3,Horizontal,2,Palanca");
        m("punisher,The Punisher,Beat em up,1993,Capcom,2,Horizontal,2,Palanca");
        m("avsp,Alien vs Predator,Beat em up,1994,Capcom,3,Horizontal,3,Palanca");
        m("ddtod,Dungeons and Dragons Tower of Doom,Beat em up,1994,Capcom,4,Horizontal,4,Palanca");
        m("sfa3,Street Fighter Alpha 3,Pelea,1998,Capcom,2,Horizontal,6,Palanca");
        m("mvsc,Marvel vs Capcom,Pelea,1998,Capcom,2,Horizontal,6,Palanca");
        m("xmcota,X-Men Children of the Atom,Pelea,1994,Capcom,2,Horizontal,6,Palanca");
        m("snowbros,Snow Bros,Plataformas,1990,Toaplan,2,Horizontal,2,Palanca");
        m("toki,Toki,Plataformas,1989,TAD,2,Horizontal,2,Palanca");
        m("wonder3,Wonder 3,Variado,1991,Capcom,2,Horizontal,2,Palanca");
        m("cabal,Cabal,Disparos,1988,TAD,2,Horizontal,3,Trackball");
        m("bloodbro,Blood Bros,Disparos,1990,TAD,2,Horizontal,3,Palanca");
        m("gunbird,Gunbird,Disparos,1994,Psikyo,2,Vertical,2,Palanca");
        m("strikers,Strikers 1945,Disparos,1995,Psikyo,2,Vertical,2,Palanca");
        m("dodonpach,DoDonPachi,Disparos,1997,Cave,2,Vertical,3,Palanca");
        m("esprade,ESP Ra.De.,Disparos,1998,Cave,2,Vertical,3,Palanca");
        m("progear,Progear,Disparos,2001,Cave,2,Horizontal,3,Palanca");
        m("ibara,Ibara,Disparos,2005,Cave,2,Vertical,3,Palanca");
        m("neobombe,Neo Bomberman,Puzzle,1997,Hudson,2,Horizontal,2,Palanca");
        m("magdrop3,Magical Drop III,Puzzle,1997,Data East,2,Horizontal,2,Palanca");
        m("bustmove,Bust-A-Move,Puzzle,1994,Taito,2,Horizontal,2,Palanca");
        m("windjammers,Windjammers,Deportes,1994,Data East,2,Horizontal,3,Palanca");
        m("ssideki,Super Sidekicks,Deportes,1993,SNK,2,Horizontal,3,Palanca");
        m("nbashowt,NBA Showtime,Deportes,1999,Midway,4,Horizontal,3,Palanca");
        m("nbajam,NBA Jam,Deportes,1993,Midway,4,Horizontal,3,Palanca");
        m("wwfmania,WWF WrestleMania,Deportes,1995,Midway,2,Horizontal,5,Palanca");
    }
    static Meta meta(String set,String customCsv){
        String key=set==null?"":set.toLowerCase(Locale.ROOT).trim();
        Meta found=null;
        if(customCsv!=null) for(String line:customCsv.split("\\n")){
            Meta x=parseMeta(line); if(x!=null&&x.set.equals(key))found=x;
        }
        return found!=null?found:BUILTIN.get(key);
    }
    static Meta parseMeta(String line){
        if(line==null)return null; String[] p=line.trim().split(",",-1);
        if(p.length<9||p[0].trim().isEmpty()||p[0].trim().equalsIgnoreCase("set"))return null;
        for(int i=0;i<9;i++)p[i]=p[i].trim();
        p[0]=p[0].toLowerCase(Locale.ROOT);
        return new Meta(p);
    }
    static String mergeMeta(String old,String incoming){
        Map<String,Meta> map=new LinkedHashMap<>();
        if(old!=null)for(String l:old.split("\\n")){Meta x=parseMeta(l);if(x!=null)map.put(x.set,x);}
        int before=map.size();
        if(incoming!=null)for(String l:incoming.split("\\n")){Meta x=parseMeta(l);if(x!=null)map.put(x.set,x);}
        StringBuilder sb=new StringBuilder();
        for(Meta x:map.values()){if(sb.length()>0)sb.append('\n');sb.append(x.csv());}
        return sb.toString();
    }
    static int metaCount(String csv){int n=0;if(csv!=null)for(String l:csv.split("\\n"))if(parseMeta(l)!=null)n++;return n;}
    static boolean metaMatches(Meta x,String filter){
        if(filter==null||filter.equals("Todos")||filter.equals("★ Favoritos"))return true;
        if(x==null)return filter.equals("Sin datos");
        String[] p=filter.split(":",2); if(p.length<2)return true;
        String v=p[1].toLowerCase(Locale.ROOT);
        String field=p[0].equals("Género")?x.genre:p[0].equals("Año")?x.year:
            p[0].equals("Fabricante")?x.maker:p[0].equals("Jugadores")?x.players:
            p[0].equals("Orientación")?x.orientation:p[0].equals("Control")?x.control:p[0].equals("Sistema")?systemOf(x.set,x):"";
        return field.toLowerCase(Locale.ROOT).equals(v);
    }
    static List<String> metaValues(String field,String customCsv){
        TreeSet<String> out=new TreeSet<>();
        List<Meta> all=new ArrayList<>(BUILTIN.values());
        if(customCsv!=null)for(String l:customCsv.split("\\n")){Meta x=parseMeta(l);if(x!=null)all.add(x);}
        for(Meta x:all){
            String v=field.equals("Género")?x.genre:field.equals("Año")?x.year:
                field.equals("Fabricante")?x.maker:field.equals("Jugadores")?x.players:
                field.equals("Orientación")?x.orientation:field.equals("Sistema")?systemOf(x.set,x):x.control;
            if(!v.isEmpty())out.add(v);
        }
        return new ArrayList<>(out);
    }
    static String cleanTag(String s){
        return s==null?"":s.replace("\n"," ").replace("|"," ").replace(","," ").trim();
    }
    static List<String> tags(String raw){
        List<String> out=new ArrayList<>();
        if(raw!=null)for(String x:raw.split(",")){String t=cleanTag(x);if(!t.isEmpty()&&!out.contains(t))out.add(t);}
        return out;
    }
    static String joinTags(List<String> list){
        StringBuilder sb=new StringBuilder();for(String x:list){if(sb.length()>0)sb.append(", ");sb.append(cleanTag(x));}return sb.toString();
    }

    // Compatibilidad: starts,ok,crashes,fpsSum,fpsSamples por núcleo.
    static int[] compat(String raw){
        int[] out=new int[5]; if(raw==null)return out; String[] p=raw.split(",");
        for(int i=0;i<Math.min(5,p.length);i++)try{out[i]=Integer.parseInt(p[i]);}catch(Exception ignored){}
        return out;
    }
    static String compatCsv(int[] x){return x[0]+","+x[1]+","+x[2]+","+x[3]+","+x[4];}
    static double compatScore(int[] x){
        if(x[0]==0)return -1;
        double ok=(double)x[1]/x[0], fps=x[4]>0?Math.min(60,x[3]/(double)x[4])/60:0.5;
        return ok*70+fps*30-Math.min(30,x[2]*10);
    }
    static String recommend(String mameRaw,String fbRaw,boolean hasFb){
        int[] m=compat(mameRaw),f=compat(fbRaw);
        if(m[0]==0&&f[0]==0)return "Sin historial todavía: prueba MAME primero"+(hasFb?" y FBNeo si falla":"");
        if(!hasFb)return "MAME 2003-Plus (FBNeo no viene en esta arquitectura)";
        if(f[0]==0)return "MAME 2003-Plus según tu historial; FBNeo aún sin probar";
        if(m[0]==0)return "FBNeo según tu historial; MAME aún sin probar";
        return compatScore(f)>compatScore(m)+3?"FBNeo te fue mejor en este juego":
            compatScore(m)>compatScore(f)+3?"MAME 2003-Plus te fue mejor en este juego":
            "Ambos núcleos te fueron parecidos";
    }
    static String compatLine(String name,String raw){
        int[] x=compat(raw); if(x[0]==0)return name+": sin probar";
        double fps=x[4]>0?x[3]/(double)x[4]:0;
        return name+": "+x[1]+"/"+x[0]+" arranques bien · cierres "+x[2]+
            (x[4]>0?String.format(Locale.ROOT," · FPS típico %.1f",fps):" · FPS sin medir");
    }

    /** Huella de contenido: CRC de entradas ZIP (nombre+CRC+tamaño), no del nombre del archivo. */
    static String fingerprint(File f){
        try{
            if(f.getName().toLowerCase(Locale.ROOT).endsWith(".zip")){
                List<String> rows=new ArrayList<>();
                try(ZipFile z=new ZipFile(f)){
                    Enumeration<? extends ZipEntry> e=z.entries();
                    while(e.hasMoreElements()){ZipEntry x=e.nextElement();
                        if(!x.isDirectory())rows.add(x.getName().toLowerCase(Locale.ROOT)+"|"+x.getCrc()+"|"+x.getSize());}
                }
                Collections.sort(rows); CRC32 crc=new CRC32();
                for(String r:rows)crc.update(r.getBytes("UTF-8"));
                return "zip:"+rows.size()+":"+Long.toHexString(crc.getValue());
            }
            CRC32 crc=new CRC32(); byte[] b=new byte[8192];
            try(InputStream in=new FileInputStream(f)){int n;while((n=in.read(b))>0)crc.update(b,0,n);}
            return "file:"+f.length()+":"+Long.toHexString(crc.getValue());
        }catch(Exception e){return "";}
    }
    static Map<String,List<String>> duplicateGroups(Map<String,String> nameToPrint){
        Map<String,List<String>> by=new LinkedHashMap<>();
        for(Map.Entry<String,String> e:nameToPrint.entrySet())
            if(e.getValue()!=null&&!e.getValue().isEmpty()){
                List<String> l=by.get(e.getValue());if(l==null){l=new ArrayList<>();by.put(e.getValue(),l);}l.add(e.getKey());
            }
        Map<String,List<String>> out=new LinkedHashMap<>();
        for(Map.Entry<String,List<String>> e:by.entrySet())if(e.getValue().size()>1)out.put(e.getKey(),e.getValue());
        return out;
    }

    static boolean cheatMatches(String cheat,String query,boolean onlyFav,Set<String> favs){
        String c=cheat==null?"":cheat.replaceFirst("^!","");
        if(onlyFav&&!favs.contains(c))return false;
        return query==null||query.trim().isEmpty()||c.toLowerCase(Locale.ROOT).contains(query.trim().toLowerCase(Locale.ROOT));
    }
    static String dipNote(String core){
        return "fbneo".equals(core)
            ?"FBNeo: dificultad se pasa como opción; vidas/monedas/free play pueden depender del set. Si no cambia, manda el menú de servicio de la placa."
            :"MAME 2003-Plus: dificultad/vidas/monedas se pasan como opciones solo si el set las expone; si no cambia, manda el menú de servicio de la placa.";
    }

    static String classifyIp(String ip){
        if(ip==null||ip.trim().isEmpty()||ip.equals("—"))return "Sin IP local detectada: revisa WiFi/VPN";
        String x=ip.trim();
        if(x.startsWith("192.168.")||x.startsWith("10."))return "WiFi/red local probable ("+x+"): salas cercanas deberían verse";
        if(x.startsWith("172.")){
            try{int b=Integer.parseInt(x.split("\\.")[1]);if(b>=16&&b<=31)return "Red privada/VPN probable ("+x+")";}catch(Exception ignored){}
        }
        if(x.startsWith("100.")){
            try{int b=Integer.parseInt(x.split("\\.")[1]);if(b>=64&&b<=127)return "VPN/Tailscale o CGNAT probable ("+x+"): usa la misma VPN en ambos";}catch(Exception ignored){}
        }
        return "IP no local ("+x+"): internet directo puede fallar por NAT/CGNAT; VPN es la ruta segura";
    }
    static String cleanChat(String s){
        if(s==null)return ""; String x=s.replace("\n"," ").replace("\r"," ").trim();
        return x.length()>120?x.substring(0,120):x;
    }
    static int clampDelay(int frames){return Math.max(0,Math.min(12,frames));}
    // v1.6.6: índice seguro para preferencias restauradas de un respaldo
    // ajeno o de otra versión (skin/shader/modo/orientación fuera de rango
    // cerraban la app al indexar el nombre). len<=0 -> 0.
    static int clampIndex(int v,int len){
        if(len<=0)return 0;
        return Math.max(0,Math.min(len-1,v));
    }

    // Respaldo incremental: manifiesto ruta|tamaño|mtime|crc
    static Map<String,String> manifest(String raw){
        Map<String,String> out=new LinkedHashMap<>();
        if(raw!=null)for(String l:raw.split("\\n")){int i=l.indexOf('|');if(i>0)out.put(l.substring(0,i),l.substring(i+1));}
        return out;
    }
    static String manifestText(Map<String,String> map){
        StringBuilder sb=new StringBuilder();
        for(Map.Entry<String,String> e:map.entrySet()){if(sb.length()>0)sb.append('\n');sb.append(e.getKey()).append('|').append(e.getValue());}
        return sb.toString();
    }
    static List<String> changedPaths(Map<String,String> oldMap,Map<String,String> newMap){
        List<String> out=new ArrayList<>();
        for(Map.Entry<String,String> e:newMap.entrySet())
            if(!e.getValue().equals(oldMap.get(e.getKey())))out.add(e.getKey());
        return out;
    }
    static String fileStamp(File f){
        CRC32 crc=new CRC32();byte[] b=new byte[8192];
        try(InputStream in=new FileInputStream(f)){int n;while((n=in.read(b))>0)crc.update(b,0,n);}catch(Exception ignored){}
        return f.length()+"|"+f.lastModified()+"|"+Long.toHexString(crc.getValue());
    }
    static boolean validBackupEntry(String name){
        return Respaldo.esDatosOrange(name)||Respaldo.rutaDestino(name)!=null||
            "orange-manifest.txt".equals(name);
    }

    static String systemOf(String set,Meta mt){
        String x=set==null?"":set.toLowerCase(Locale.ROOT);
        if(x.matches(".*(sf2|ffight|finalfgt|ghouls|strider|willow|1941|mercs|unsquad|dynwar|forgottn|knights|punisher|wof|dino|slammast|mbombrd|qad|qndream).*"))return "CPS-1";
        if(x.matches(".*(sfa|sfz|mvsc|msh|vsav|dstlk|ddtod|ddsom|avsp|progear|gigawing|dimahoo|19xx|1944|batcir|csclub|spf2|ssf2|armwar|cybots|megaman2|xmcota|xmvsf).*"))return "CPS-2";
        if(x.matches(".*(sfiii|sf3|jojo|redearth|warzard|cp3|chihiro).*"))return "CPS-3";
        if(RomCheck.NEEDS.containsKey(x)&&"neogeo".equals(RomCheck.NEEDS.get(x))||x.equals("neogeo"))return "Neo Geo";
        if(RomCheck.NEEDS.containsKey(x)&&"pgm".equals(RomCheck.NEEDS.get(x))||x.equals("pgm"))return "PGM";
        if(mt!=null&&mt.maker.equalsIgnoreCase("Irem"))return "Irem";
        if(mt!=null&&mt.maker.equalsIgnoreCase("Psikyo"))return "Psikyo";
        if(x.matches(".*(rtype|imagef|nspirit|hook|gunforce|loht|vigilante|kungfum|spartan).*"))return "Irem";
        if(x.matches(".*(gunbird|strikers|s1945|dragonbl|soldivide|tengai|samuraia|zerogun).*"))return "Psikyo";
        if(mt!=null&&!mt.maker.isEmpty())return mt.maker;
        return "Sin datos";
    }
    static boolean likelyHack(String set){
        String x=set==null?"":set.toLowerCase(Locale.ROOT);
        return x.contains("hack")||x.contains("boot")||x.contains("plus")||x.endsWith("b")&&x.length()>4&&
            (x.startsWith("kof")||x.startsWith("mslug")||x.startsWith("svc"));
    }
    static String macroClean(String s){
        if(s==null)return "";
        StringBuilder sb=new StringBuilder();
        for(String part:s.split(";")){
            String[] p=part.split(":");
            if(p.length!=2)continue;
            try{int mask=Integer.parseInt(p[0]),delay=Math.max(0,Math.min(600,Integer.parseInt(p[1])));
                if(sb.length()>0)sb.append(';');sb.append(mask).append(':').append(delay);}catch(Exception ignored){}
        }
        return sb.toString();
    }
    static int macroSteps(String s){String c=macroClean(s);return c.isEmpty()?0:c.split(";").length;}
    // v1.6.3: estadísticas y juego al azar (lógica pura, probada en JVM)
    static String formatDuration(long ms){
        if(ms<=0)return "0 min";
        long min=ms/60000;
        if(min<60)return min+" min";
        long h=min/60,m=min%60;
        return m==0?h+" h":h+" h "+m+" min";
    }
    static String formatBytes(long b){
        if(b<1024)return b+" B";
        if(b<1024*1024)return String.format(Locale.ROOT,"%.1f KB",b/1024.0);
        if(b<1024L*1024*1024)return String.format(Locale.ROOT,"%.1f MB",b/1048576.0);
        return String.format(Locale.ROOT,"%.2f GB",b/1073741824.0);
    }
    static int randomIndex(int size,long seed){
        if(size<=0)return -1;
        return new Random(seed).nextInt(size);
    }

    // v1.6.5: despacho del menú del juego por acción exacta. Antes se
    // despachaba por prefijo emoji y varias opciones caían en otra:
    // Macros->Clips, Tate->Shader, Modo Normal->Editar controles y
    // Analógico->DIP. Las coincidencias exactas (modo/tate/overlay
    // actuales) van primero y el resto usa prefijos completos.
    static String menuAction(String it,String modeName,String tateName,String overlayName){
        if(it==null)return "";
        if(it.equals(modeName))return "mode";
        if(it.equals(tateName))return "tate";
        if(it.equals(overlayName))return "overlay";
        if(it.startsWith("💾 Guardar"))return "save";
        if(it.startsWith("💾 Autoguardado"))return "autosave";
        if(it.startsWith("🎮 Perfil"))return "profile";
        if(it.startsWith("📂"))return "load";
        if(it.startsWith("↺"))return "restart";
        if(it.startsWith("↶"))return "rewind";
        if(it.startsWith("🎮 Controles táctiles"))return "touchport";
        if(it.startsWith("🎮 Editar"))return "edit";
        if(it.startsWith("🧩"))return "cheats";
        if(it.startsWith("⏩"))return "speed";
        if(it.startsWith("🔊")||it.startsWith("🔇"))return "mute";
        if(it.startsWith("📺 Shader"))return "shader";
        if(it.startsWith("🎨"))return "skin";
        if(it.startsWith("🏅"))return "score";
        if(it.startsWith("📷"))return "shot";
        if(it.startsWith("🎬 Macros"))return "macros";
        if(it.startsWith("🎬 Clips"))return "clips";
        if(it.startsWith("🕹 DIP"))return "dip";
        if(it.startsWith("🧠"))return "core";
        if(it.startsWith("👥 4"))return "local4";
        if(it.startsWith("👥 Jugadores"))return "players";
        if(it.startsWith("📤"))return "invite";
        if(it.startsWith("👥 Resincronizar"))return "resync";
        if(it.startsWith("🥊"))return "preset";
        if(it.startsWith("🔥"))return "autofire";
        if(it.startsWith("⚡"))return "perf";
        if(it.startsWith("📐"))return "orientation";
        if(it.startsWith("💬"))return "chat";
        if(it.startsWith("⏱"))return "delay";
        if(it.startsWith("👁"))return "spectator";
        if(it.equals("Salir"))return "exit";
        return "";
    }
    // v1.6.5: presentación honesta. El núcleo dibuja a su resolución
    // nativa arcade (varía por juego); 480/720/1080 suave solo topa el
    // alto al presentar en pantalla (bilineal), no es render nativo.
    // capH<=0 = Original (llenar la pantalla como hasta ahora).
    static int[] presentCap(int dw,int dh,int capH){
        if(capH<=0||dh<=capH||dw<=0||dh<=0)return new int[]{dw,dh};
        return new int[]{Math.max(1,Math.round(dw*(float)capH/dh)),capH};
    }
    static String presentName(int capH){
        return capH<=0?"Original (llenar pantalla)":capH+"p suave (presentación)";
    }
    // v1.6.5: qué puede borrar «Liberar espacio». Solo temporales y
    // copias derivadas que la app recrea (cheat/samples/artwork junto a
    // los ZIP, donde el núcleo los busca). Nunca ZIP/CHD de juego ni
    // BIOS (neogeo.zip incluido), estados, saves ni carátulas.
    static boolean isFreeable(String rel){
        if(rel==null)return false;
        String r=rel.replace('\\','/');
        if(r.contains(".tmp-")||r.contains(".bak-"))return true;
        if(r.startsWith("cache/")||r.equals("cache"))return true;
        if(r.equals("roms/cheat.dat"))return true;
        if(r.startsWith("roms/mame2003-plus/"))return true;
        if(r.startsWith("roms/samples/")||r.startsWith("roms/artwork/"))return true;
        return false;
    }
}
