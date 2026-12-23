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
                "Importar respaldo ZIP","WebDAV: subir respaldo","WebDAV: bajar respaldo",
                "Configurar WebDAV"},w->{
                if(w==0){ Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE,"orange-arcade-backup.zip");
                    a.startActivityForResult(i,MainActivity.REQ_EXPORT); }
                else if(w==1)a.pick(MainActivity.REQ_IMPORT_ZIP,false);
                else if(w==2)webdav(true);
                else if(w==3)webdav(false);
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
    void webdav(boolean upload){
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
                    ByteArrayOutputStream bos=new ByteArrayOutputStream(); writeBackup(bos);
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
        try(ZipOutputStream z=new ZipOutputStream(out)){
            for(String dir:new String[]{"saves","states","covers","system"})
                zipDir(z,new File(a.getFilesDir(),dir),dir);
            z.putNextEntry(new ZipEntry("orange-data.txt"));
            z.write(orangeData().getBytes(StandardCharsets.UTF_8)); z.closeEntry();
        }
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
        try(ZipInputStream z=new ZipInputStream(in)){
            ZipEntry e; byte[] buf=new byte[8192];
            while((e=z.getNextEntry())!=null){
                if(Respaldo.esDatosOrange(e.getName())){
                    ByteArrayOutputStream bos=new ByteArrayOutputStream(); MainActivity.copy(z,bos);
                    restoreOrangeData(new String(bos.toByteArray(),StandardCharsets.UTF_8)); continue;
                }
                String rel=Respaldo.rutaDestino(e.getName());
                if(rel==null)continue; // fuera de saves/states/covers/system: se descarta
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
                ||e.getKey().startsWith("pad_profile_")||e.getKey().equals("autosave"))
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
            else if(k.startsWith("scores_")||k.equals("tournaments")||k.startsWith("dip_")
                ||k.startsWith("mode_")||k.startsWith("core_")||k.startsWith("cheats_")
                ||k.startsWith("pad_profile_"))ed.putString(k,MainActivity.decF(v));
        }
        ed.apply();
    }

}
