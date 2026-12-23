package com.zakponeck.orangearcade;

import android.content.*;
import android.text.InputType;
import android.util.Base64;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/**
 * Sync y respaldo ZIP/WebDAV de Orange Arcade, separado de MainActivity.
 * La decisión de rutas al restaurar vive en Respaldo (lógica pura probada).
 */
class SyncRespaldo {
    final MainActivity a;
    SyncRespaldo(MainActivity a){ this.a=a; }

    void syncDialog(){
        a.sheet("Sync y respaldo",null,new String[]{"Exportar respaldo ZIP (saves+estados+carátulas)",
                "Exportar respaldo incremental (solo cambios)","Importar respaldo ZIP",
                "Verificar respaldo ZIP","Restaurar solo un juego",
                "WebDAV: subir respaldo","WebDAV: subir incremental","WebDAV: bajar respaldo",
                "Configurar WebDAV"},w->{
                if(w==0||w==1){ a.prefs.edit().putBoolean("backup_incremental_next",w==1).apply();
                    Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE,w==1?"orange-arcade-incremental.zip":"orange-arcade-backup.zip");
                    a.startActivityForResult(i,MainActivity.REQ_EXPORT); }
                else if(w==2)a.pick(MainActivity.REQ_IMPORT_ZIP,false);
                else if(w==3)a.pick(MainActivity.REQ_VERIFY_ZIP,false);
                else if(w==4)restoreOnePicker();
                else if(w==5)webdav(true,false);
                else if(w==6)webdav(true,true);
                else if(w==7)webdav(false,false);
                else webdavConfig();
            });
    }
    void webdavConfig(){
        LinearLayout col=new LinearLayout(a); col.setOrientation(LinearLayout.VERTICAL); col.setBackground(a.grad(MainActivity.CARD,MainActivity.BG,a.dp(22))); col.setPadding(a.dp(18),a.dp(18),a.dp(18),a.dp(18));
        EditText url=a.input("https://servidor/remote.php/dav/files/usuario/orange.zip");
        url.setText(a.prefs.getString("dav_url","")); col.addView(url);
        EditText user=a.input("Usuario");
        user.setText(a.prefs.getString("dav_user","")); col.addView(user);
        EditText pass=a.input("Contraseña (solo en tu teléfono)");
        pass.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD); col.addView(pass);
        a.dialogView("☁ WebDAV","Respaldo en tu servidor. La contraseña queda solo en tu teléfono.",
            col,"Guardar",()->a.prefs.edit()
                .putString("dav_url",url.getText().toString().trim())
                .putString("dav_user",user.getText().toString().trim())
                .putString("dav_pass",pass.getText().toString()).apply());
    }
    void webdav(boolean upload,boolean incremental){
        String url=a.prefs.getString("dav_url",""), user=a.prefs.getString("dav_user",""),
               pass=a.prefs.getString("dav_pass","");
        if(url.isEmpty()){a.toast("Configura WebDAV primero");webdavConfig();return;}
        a.toast(upload?"Subiendo respaldo…":"Bajando respaldo…");
        new Thread(()->{
            try{
                HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                if(!user.isEmpty()){
                    String auth=Base64.encodeToString((user+":"+pass).getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP);
                    c.setRequestProperty("Authorization","Basic "+auth);
                }
                if(upload){
                    c.setRequestMethod("PUT"); c.setDoOutput(true);
                    ByteArrayOutputStream bos=new ByteArrayOutputStream(); writeBackup(bos,incremental);
                    try(OutputStream o=c.getOutputStream()){o.write(bos.toByteArray());}
                } else c.setRequestMethod("GET");
                int code=c.getResponseCode();
                if(code>=200&&code<300){
                    if(!upload) readBackup(c.getInputStream());
                    a.runOnUiThread(()->{a.toast("Sync listo ✓");a.refresh();});
                } else a.runOnUiThread(()->a.toast("WebDAV respondió "+code));
            }catch(Exception e){ a.runOnUiThread(()->a.toast("Sync falló: "+e.getMessage())); }
        }).start();
    }
    void writeBackup(OutputStream out) throws IOException {
        boolean inc=a.prefs.getBoolean("backup_incremental_next",false);
        a.prefs.edit().putBoolean("backup_incremental_next",false).apply();
        writeBackup(out,inc);
    }
    Map<String,File> backupFiles(){
        Map<String,File> map=new LinkedHashMap<>();
        for(String dir:new String[]{"saves","states","covers","system"})
            collectBackup(new File(a.getFilesDir(),dir),dir,map);
        return map;
    }
    void collectBackup(File f,String path,Map<String,File> map){
        if(!f.exists())return;
        if(f.isDirectory()){File[] fs=f.listFiles();if(fs!=null)for(File c:fs)collectBackup(c,path+"/"+c.getName(),map);return;}
        String rel=Respaldo.rutaDestino(path); if(rel!=null)map.put(rel,f);
    }
    void writeBackup(OutputStream out,boolean incremental) throws IOException {
        Map<String,File> files=backupFiles();
        Map<String,String> stamps=new LinkedHashMap<>();
        for(Map.Entry<String,File> e:files.entrySet())stamps.put(e.getKey(),ArcadePlus.fileStamp(e.getValue()));
        Map<String,String> old=ArcadePlus.manifest(a.prefs.getString("backup_manifest",""));
        List<String> changed=incremental?ArcadePlus.changedPaths(old,stamps):new ArrayList<>(stamps.keySet());
        try(ZipOutputStream z=new ZipOutputStream(out)){
            for(String path:changed){
                z.putNextEntry(new ZipEntry(path));
                try(InputStream in=new FileInputStream(files.get(path))){MainActivity.copy(in,z);}
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry("orange-data.txt"));
            z.write(orangeData().getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            z.putNextEntry(new ZipEntry("orange-manifest.txt"));
            z.write(ArcadePlus.manifestText(stamps).getBytes(StandardCharsets.UTF_8)); z.closeEntry();
        }
        a.prefs.edit().putString("backup_manifest",ArcadePlus.manifestText(stamps))
            .putLong("backup_time",System.currentTimeMillis()).apply();
    }
    String verifyBackup(InputStream in) throws IOException {
        int valid=0,invalid=0; boolean data=false,manifest=false; long bytes=0;
        try(ZipInputStream z=new ZipInputStream(in)){
            ZipEntry e;byte[] buf=new byte[8192];
            while((e=z.getNextEntry())!=null){
                if(ArcadePlus.validBackupEntry(e.getName()))valid++;else invalid++;
                if(Respaldo.esDatosOrange(e.getName()))data=true;
                if(e.getName().equals("orange-manifest.txt"))manifest=true;
                int n;while((n=z.read(buf))>0)bytes+=n;
            }
        }
        return (valid>0?"✓ Respaldo legible":"⚠ Respaldo vacío o no válido")+
            "\nEntradas válidas: "+valid+" · descartadas: "+invalid+
            "\nDatos Orange: "+(data?"sí":"no")+" · manifiesto incremental: "+(manifest?"sí":"no")+
            "\nContenido descomprimido: "+(bytes/1024)+" KB"+
            "\nSolo se restauran saves/states/covers/system y datos Orange; rutas fuera se descartan.";
    }
    void restoreOnePicker(){
        if(a.games.isEmpty()){a.toast("Importa primero tus ZIP");return;}
        String[] names=new String[a.games.size()];
        for(int i=0;i<names.length;i++)names[i]=MainActivity.base(a.games.get(i));
        a.sheet("Restaurar solo un juego","Elige juego y luego el ZIP de respaldo. Solo entran su save, estados y carátula.",
            names,w->{a.prefs.edit().putString("restore_only_game",MainActivity.base(a.games.get(w))).apply();
                a.pick(MainActivity.REQ_IMPORT_ZIP,false);});
    }
    void zipDir(ZipOutputStream z,File f,String path) throws IOException {
        if(!f.exists())return;
        if(f.isDirectory()){ File[] fs=f.listFiles(); if(fs!=null)
            for(File c:fs) zipDir(z,c,path+"/"+c.getName()); return; }
        z.putNextEntry(new ZipEntry(path));
        try(InputStream in=new FileInputStream(f)){ MainActivity.copy(in,z); }
        z.closeEntry();
    }
    void readBackup(InputStream in) throws IOException {
        String only=a.prefs.getString("restore_only_game","");
        a.prefs.edit().remove("restore_only_game").apply();
        try(ZipInputStream z=new ZipInputStream(in)){
            ZipEntry e; byte[] buf=new byte[8192];
            while((e=z.getNextEntry())!=null){
                if(Respaldo.esDatosOrange(e.getName())){
                    ByteArrayOutputStream bos=new ByteArrayOutputStream(); MainActivity.copy(z,bos);
                    restoreOrangeData(new String(bos.toByteArray(),StandardCharsets.UTF_8)); continue;
                }
                if(e.getName().equals("orange-manifest.txt")){
                    ByteArrayOutputStream bos=new ByteArrayOutputStream();MainActivity.copy(z,bos);
                    a.prefs.edit().putString("backup_manifest",
                        new String(bos.toByteArray(),StandardCharsets.UTF_8)).apply();continue;
                }
                String rel=Respaldo.rutaDestino(e.getName());
                if(rel==null)continue;
                if(!only.isEmpty()&&!(rel.startsWith("states/"+only+"/")||
                    rel.equals("saves/"+only+".sav")||rel.equals("covers/"+only+".png")))continue;
                File out=new File(a.getFilesDir(),rel);
                out.getParentFile().mkdirs();
                try(OutputStream o=new FileOutputStream(out)){
                    int n; while((n=z.read(buf))>0)o.write(buf,0,n);
                }
            }
        }
    }
    // ---------- respaldo de datos Orange (hiscores/torneos/skin/shader) ----------
    String orangeData(){
        StringBuilder sb=new StringBuilder();
        sb.append("skin=").append(a.prefs.getInt("skin",0)).append("\n");
        sb.append("shader=").append(a.prefs.getInt("shader",0)).append("\n");
        for(Map.Entry<String,?> e:a.prefs.getAll().entrySet())
            if(e.getKey().startsWith("scores_")||e.getKey().equals("tournaments")
                ||e.getKey().startsWith("ach_")||e.getKey().startsWith("dip_")
                ||e.getKey().startsWith("mode_")||e.getKey().startsWith("core_")
                ||e.getKey().startsWith("fav_")||e.getKey().startsWith("cheats_")
                ||e.getKey().startsWith("pad_profile_")||e.getKey().equals("autosave")
                ||e.getKey().startsWith("tags_")||e.getKey().equals("meta_csv")
                ||e.getKey().startsWith("compat_")||e.getKey().startsWith("perf_")
                ||e.getKey().equals("lib_sort")||e.getKey().equals("net_delay")
                ||e.getKey().startsWith("cheat_fav_")||e.getKey().startsWith("autofire_")
                ||e.getKey().startsWith("preset_")||e.getKey().equals("control_sens")
                ||e.getKey().startsWith("vib_"))
                sb.append(e.getKey()).append("=")
                  .append(MainActivity.encF(String.valueOf(e.getValue()))).append("\n");
        return sb.toString();
    }
    void restoreOrangeData(String data){
        SharedPreferences.Editor ed=a.prefs.edit();
        for(String line:data.split("\n")){
            int i=line.indexOf('='); if(i<=0)continue;
            String k=line.substring(0,i), v=line.substring(i+1);
            if(k.equals("skin")||k.equals("shader"))ed.putInt(k,(int)MainActivity.parseLong(v));
            else if(k.startsWith("fav_")||k.startsWith("ach_")||k.equals("autosave"))ed.putBoolean(k,Boolean.parseBoolean(MainActivity.decF(v)));
            else if(k.equals("net_delay"))ed.putInt(k,(int)MainActivity.parseLong(MainActivity.decF(v)));
            else if(k.equals("control_sens")){try{ed.putFloat(k,Float.parseFloat(MainActivity.decF(v)));}catch(Exception ignored){}}
            else if(k.startsWith("vib_"))ed.putBoolean(k,Boolean.parseBoolean(MainActivity.decF(v)));
            else if(k.startsWith("scores_")||k.equals("tournaments")||k.startsWith("dip_")
                ||k.startsWith("mode_")||k.startsWith("core_")||k.startsWith("cheats_")
                ||k.startsWith("pad_profile_")||k.startsWith("tags_")||k.equals("meta_csv")
                ||k.startsWith("compat_")||k.startsWith("perf_")||k.equals("lib_sort")
                ||k.startsWith("cheat_fav_")||k.startsWith("autofire_")||k.startsWith("preset_"))
                ed.putString(k,MainActivity.decF(v));
        }
        ed.apply();
    }

}
