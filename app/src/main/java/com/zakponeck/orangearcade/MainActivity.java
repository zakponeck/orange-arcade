package com.zakponeck.orangearcade;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import android.provider.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    static final int REQ_IMPORT=1, REQ_SCAN=2, REQ_COVER=3, REQ_EXPORT=4, REQ_IMPORT_ZIP=5;
    static final String[] EXT={".zip"}; // sets arcade: el ZIP va intacto, su nombre es el set
    List<File> games=new ArrayList<>(), shown=new ArrayList<>();
    String filter="Todos"; File coverTarget;
    EditText search; ListView list; TextView status; SharedPreferences prefs;

    File romsDir(){ File f=new File(getFilesDir(),"roms"); f.mkdirs(); return f; }
    static boolean isSnes(File f){ return false; }
    static String base(File f){ String n=f.getName(); int i=n.lastIndexOf('.'); return i>0?n.substring(0,i):n; }
    static String system(File f){ return "ARCADE"; }


    static final int BG=Color.rgb(26,16,10), CARD=Color.rgb(46,28,16), ORANGE=Color.rgb(255,122,26),
        ORANGE2=Color.rgb(255,170,60), CREAM=Color.rgb(255,240,224), MUTED=Color.rgb(255,196,150);
    GradientDrawable round(int color,int radius,int stroke){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius);
        if(stroke!=0)g.setStroke(3,stroke); return g;
    }
    GradientDrawable grad(int a,int b,int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        g.setCornerRadius(radius); return g;
    }
    int dp(int v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b); prefs=getSharedPreferences("orange",MODE_PRIVATE);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(grad(Color.rgb(38,20,8),BG,0)); root.setPadding(dp(16),dp(20),dp(16),dp(12));
        TextView title=new TextView(this); title.setText("🍊 ORANGE ARCADE");
        title.setTextColor(Color.WHITE); title.setTextSize(28); title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView sub=new TextView(this);
        sub.setText("Tu sala arcade de bolsillo · MAME 2003-Plus · sin juegos ni BIOS incluidos");
        sub.setTextColor(MUTED); sub.setTextSize(14); root.addView(sub);
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(btn("＋ ROMs",v->pick(REQ_IMPORT,true)));
        row.addView(btn("🔎 Carpeta",v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE); startActivityForResult(i,REQ_SCAN); }));
        row.addView(btn("☁ Sync",v->syncDialog()));
        row.addView(btn("⚙ Ajustes",v->settings()));
        root.addView(row);
        LinearLayout chips=new LinearLayout(this); chips.setOrientation(LinearLayout.HORIZONTAL);
        for(String f:new String[]{"Todos","★ Favoritos"})
            chips.addView(btn(f,v->{filter=f; refresh();}));
        root.addView(chips);
        search=new EditText(this); search.setHint("Buscar juego…"); search.setTextColor(Color.WHITE);
        search.setHintTextColor(MUTED); search.setSingleLine(true); search.setBackground(round(CARD,dp(24),ORANGE)); search.setPadding(dp(18),dp(12),dp(18),dp(12));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){ refresh(); }
            public void afterTextChanged(Editable s){} });
        root.addView(search);
        status=new TextView(this); status.setTextColor(MUTED); status.setPadding(dp(4),dp(8),dp(4),dp(8)); root.addView(status);
        list=new ListView(this); list.setDividerHeight(10);
        list.setOnItemClickListener((p,v,i,id)->play(shown.get(i)));
        list.setOnItemLongClickListener((p,v,i,id)->{ gameMenu(shown.get(i)); return true; });
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root); refresh();
    }
    Button btn(String t,View.OnClickListener l){
        Button b=new Button(this); b.setText(t); b.setAllCaps(false); b.setMinHeight(dp(52));
        b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(grad(ORANGE,Color.rgb(230,81,0),dp(26))); b.setOnClickListener(l);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1); lp.setMargins(4,10,4,10);
        b.setLayoutParams(lp); return b;
    }
    void pick(int req,boolean multiple){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,multiple);
        startActivityForResult(i,req);
    }
    void refresh(){
        games.clear(); collect(romsDir());
        Collections.sort(games,(a,b)->a.getName().compareToIgnoreCase(b.getName()));
        String q=search==null?"":search.getText().toString().toLowerCase(Locale.ROOT).trim();
        shown.clear();
        for(File f:games){
            if(filter.equals("★ Favoritos")&&!prefs.getBoolean("fav_"+f.getName(),false)) continue;
            if(!q.isEmpty()&&!f.getName().toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(f);
        }
        status.setText(shown.isEmpty()?"Sin juegos todavía · toca ＋ ROMs e importa tus ZIP arcade":shown.size()+" juegos · "+filter+" · toca para jugar, mantén para opciones");
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View v,ViewGroup p){
                File f=shown.get(i);
                LinearLayout row=new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setPadding(12,12,12,12);
                row.setBackground(round(CARD,dp(20),Color.rgb(120,64,24)));
                ImageView img=new ImageView(MainActivity.this);
                img.setImageBitmap(cover(f)); img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                row.addView(img,new LinearLayout.LayoutParams(150,190));
                LinearLayout col=new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL); col.setPadding(24,6,6,6);
                TextView name=new TextView(MainActivity.this);
                name.setText((prefs.getBoolean("fav_"+f.getName(),false)?"★ ":"")+base(f));
                name.setTextColor(Color.WHITE); name.setTextSize(19); name.setMaxLines(2);
                col.addView(name);
                long mins=prefs.getLong("time_"+f.getName(),0)/60000;
                int states=0; File sd=new File(getFilesDir(),"states/"+base(f));
                if(sd.isDirectory()&&sd.list()!=null) for(String s:sd.list()) if(s.endsWith(".state")) states++;
                TextView meta=new TextView(MainActivity.this);
                meta.setText(system(f)+" · "+(f.length()/1024)+" KB · estados "+states+"/10 · jugado "+mins+" min");
                meta.setTextColor(MUTED); meta.setTextSize(14); col.addView(meta);
                Button play=new Button(MainActivity.this); play.setText("▶ Jugar"); play.setAllCaps(false);
                play.setTextColor(Color.WHITE); play.setTypeface(Typeface.DEFAULT_BOLD);
                play.setBackground(grad(ORANGE,Color.rgb(230,81,0),dp(22))); play.setMinHeight(dp(48));
                play.setOnClickListener(x->play(f)); col.addView(play);
                row.addView(col,new LinearLayout.LayoutParams(0,-2,1));
                return row;
            }
        });
    }
    void collect(File d){
        File[] fs=d.listFiles(); if(fs==null)return;
        for(File f:fs){ if(f.isDirectory()) collect(f);
            else { String n=f.getName().toLowerCase(Locale.ROOT);
                for(String e:EXT) if(n.endsWith(e)){ games.add(f); break; } } }
    }
    Bitmap cover(File f){
        File c=new File(getFilesDir(),"covers/"+base(f)+".png");
        if(c.isFile()){ Bitmap b=BitmapFactory.decodeFile(c.getAbsolutePath()); if(b!=null)return b; }
        Bitmap b=Bitmap.createBitmap(300,380,Bitmap.Config.ARGB_8888);
        Canvas cv=new Canvas(b);
        cv.drawColor(Color.rgb(230,101,10));
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(Color.WHITE);
        p.setTextSize(64); p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(system(f),150,110,p); p.setTextSize(42);
        String t=base(f); if(t.length()>14)t=t.substring(0,14)+"…";
        cv.drawText(t,150,220,p); cv.drawText("🍊",150,320,p);
        return b;
    }
    void play(File f){
        Intent i=new Intent(this,EmulatorActivity.class);
        i.putExtra("rom",f.getAbsolutePath()); i.putExtra("snes",true); // 6 botones arcade
        startActivity(i);
    }

    void sheet(String title,String msg,String[] items,java.util.function.IntConsumer pick){
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22),dp(22),dp(22),dp(22)); col.setBackground(grad(Color.rgb(58,30,12),BG,dp(28)));
        TextView t=new TextView(this); t.setText(title); t.setTextColor(Color.WHITE);
        t.setTextSize(24); t.setTypeface(Typeface.DEFAULT_BOLD); col.addView(t);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(CREAM);
            m.setTextSize(15); m.setPadding(0,dp(12),0,dp(12)); col.addView(m); }
        if(items!=null) for(int i=0;i<items.length;i++){ final int idx=i;
            Button b=new Button(this); b.setText(items[i]); b.setAllCaps(false);
            b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight(dp(54));
            b.setBackground(round(CARD,dp(18),ORANGE));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.setMargins(0,dp(6),0,dp(6));
            b.setLayoutParams(lp); b.setOnClickListener(v->{d.dismiss(); if(pick!=null)pick.accept(idx);});
            col.addView(b); }
        Button close=new Button(this); close.setText("Cerrar"); close.setAllCaps(false);
        close.setTextColor(Color.WHITE); close.setTypeface(Typeface.DEFAULT_BOLD); close.setMinHeight(dp(54));
        close.setBackground(grad(ORANGE,Color.rgb(230,81,0),dp(26)));
        close.setOnClickListener(v->d.dismiss()); col.addView(close);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        d.show();
    }
    void gameMenu(File f){
        boolean fav=prefs.getBoolean("fav_"+f.getName(),false);
        sheet(base(f),null,new String[]{"▶ Jugar",fav?"Quitar favorito":"★ Favorito","🖼 Poner carátula",
                "Exportar .sav","Borrar juego (conserva estados)","Créditos y licencias"},w->{
                if(w==0)play(f);
                else if(w==1){prefs.edit().putBoolean("fav_"+f.getName(),!fav).apply();refresh();}
                else if(w==2){coverTarget=f;pick(REQ_COVER,false);}
                else if(w==3)exportSav(f);
                else if(w==4)confirmDelete(f);
                else credits();
            });
    }
    void settings(){
        sheet("⚙ Ajustes","Orange Arcade v1.1\nCréditos: zakponeck\nvargvikernes05@gmail.com\n\n"+
            "Núcleo: MAME 2003-Plus (libretro), licencia MAME no comercial: esta app es gratis y no se vende.\n"+
            "Puente libretro propio. Licencia completa dentro del APK (assets).\n\n"+
            "APK universal: arm64-v8a, armeabi-v7a, x86_64 y x86. Android 7+.\n"+
            "ROMs: importa los ZIP tal cual (no los descomprimas); el nombre del ZIP es el set, ej. mslug.zip. "+
            "BIOS y sets padre (neogeo.zip, etc.) se importan igual y quedan junto a los juegos.\n"+
            "Cheats: importa tu cheat.dat de MAME con ＋ ROMs y actívalos en el menú del juego.\n"+
            "Controles: COIN mete moneda, START empieza; en el juego, ☰ → Editar controles (mover, pellizcar, tamaño y opacidad).\n\n"+
            "No incluye juegos, ROMs ni BIOS. Usa solo copias de tus propias placas.",null,null);
    }
    void credits(){
        sheet("Créditos","Orange Arcade de zakponeck\nvargvikernes05@gmail.com\n\n"+
            "Núcleo: MAME 2003-Plus (libretro), licencia MAME no comercial (app gratis).\nPuente libretro propio.\n\n"+
            "No incluye juegos, ROMs ni BIOS. Usa solo copias de tus propias placas.",null,null);
    }
    void confirmDelete(File f){
        sheet("Borrar "+base(f)+"?","Se borra la ROM importada. Estados y .sav se conservan.",
            new String[]{"Borrar"},w->{f.delete();refresh();});
    }
    void exportSav(File f){
        File sav=new File(getFilesDir(),"saves/"+base(f)+".sav");
        if(!sav.isFile()){toast("Este juego aún no tiene .sav");return;}
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream"); i.putExtra(Intent.EXTRA_TITLE,sav.getName());
        coverTarget=sav; startActivityForResult(i,REQ_EXPORT);
    }
    void syncDialog(){
        sheet("Sync y respaldo",null,new String[]{"Exportar respaldo ZIP (saves+estados+carátulas)",
                "Importar respaldo ZIP","WebDAV: subir respaldo","WebDAV: bajar respaldo",
                "Configurar WebDAV"},w->{
                if(w==0){ Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE,"orange-arcade-backup.zip");
                    startActivityForResult(i,REQ_EXPORT); }
                else if(w==1)pick(REQ_IMPORT_ZIP,false);
                else if(w==2)webdav(true);
                else if(w==3)webdav(false);
                else webdavConfig();
            });
    }
    void webdavConfig(){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setBackground(grad(Color.rgb(58,30,12),BG,dp(24))); col.setPadding(dp(20),dp(20),dp(20),dp(20));
        EditText url=new EditText(this); url.setHint("https://servidor/remote.php/dav/files/usuario/orange.zip");
        url.setText(prefs.getString("dav_url","")); col.addView(url);
        EditText user=new EditText(this); user.setHint("Usuario");
        user.setText(prefs.getString("dav_user","")); col.addView(user);
        EditText pass=new EditText(this); pass.setHint("Contraseña (solo en tu teléfono)");
        pass.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD); col.addView(pass);
        new AlertDialog.Builder(this).setTitle("WebDAV").setView(col)
            .setPositiveButton("Guardar",(d,w)->prefs.edit()
                .putString("dav_url",url.getText().toString().trim())
                .putString("dav_user",user.getText().toString().trim())
                .putString("dav_pass",pass.getText().toString()).apply())
            .setNegativeButton("Cancelar",null).show();
    }
    void webdav(boolean upload){
        String url=prefs.getString("dav_url",""), user=prefs.getString("dav_user",""),
               pass=prefs.getString("dav_pass","");
        if(url.isEmpty()){toast("Configura WebDAV primero");webdavConfig();return;}
        toast(upload?"Subiendo respaldo…":"Bajando respaldo…");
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
                    runOnUiThread(()->{toast("Sync listo ✓");refresh();});
                } else runOnUiThread(()->toast("WebDAV respondió "+code));
            }catch(Exception e){ runOnUiThread(()->toast("Sync falló: "+e.getMessage())); }
        }).start();
    }
    void writeBackup(OutputStream out) throws IOException {
        try(ZipOutputStream z=new ZipOutputStream(out)){
            for(String dir:new String[]{"saves","states","covers"})
                zipDir(z,new File(getFilesDir(),dir),dir);
        }
    }
    void zipDir(ZipOutputStream z,File f,String path) throws IOException {
        if(!f.exists())return;
        if(f.isDirectory()){ File[] fs=f.listFiles(); if(fs!=null)
            for(File c:fs) zipDir(z,c,path+"/"+c.getName()); return; }
        z.putNextEntry(new ZipEntry(path));
        try(InputStream in=new FileInputStream(f)){ copy(in,z); }
        z.closeEntry();
    }
    void readBackup(InputStream in) throws IOException {
        try(ZipInputStream z=new ZipInputStream(in)){
            ZipEntry e; byte[] buf=new byte[8192];
            while((e=z.getNextEntry())!=null){
                String name=new File(e.getName()).getName();
                String dir=e.getName().startsWith("states/")?"states":
                           e.getName().startsWith("covers/")?"covers":"saves";
                // estados viven en subcarpeta por juego: conservar solo un nivel seguro
                String[] parts=e.getName().split("/");
                File out;
                if(dir.equals("states")&&parts.length>=3)
                    out=new File(getFilesDir(),"states/"+safe(parts[1])+"/"+safe(name));
                else out=new File(getFilesDir(),dir+"/"+safe(name));
                out.getParentFile().mkdirs();
                try(OutputStream o=new FileOutputStream(out)){
                    int n; while((n=z.read(buf))>0)o.write(buf,0,n);
                }
            }
        }
    }
    static String safe(String s){ return s.replaceAll("[^A-Za-z0-9._ -]","_"); }
    static void copy(InputStream in,OutputStream out) throws IOException {
        byte[] b=new byte[8192]; int n; while((n=in.read(b))>0)out.write(b,0,n);
    }
    void toast(String s){ Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }

    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null)return;
        try{
            if(req==REQ_SCAN){ scanTree(data.getData()); refresh(); return; }
            if(req==REQ_EXPORT){
                try(OutputStream o=getContentResolver().openOutputStream(data.getData())){
                    if(coverTarget!=null&&coverTarget.getName().endsWith(".sav")){
                        try(InputStream in=new FileInputStream(coverTarget)){copy(in,o);}
                        coverTarget=null;
                    } else writeBackup(o);
                }
                toast("Exportado ✓"); return;
            }
            List<Uri> uris=new ArrayList<>();
            if(data.getClipData()!=null)
                for(int i=0;i<data.getClipData().getItemCount();i++)
                    uris.add(data.getClipData().getItemAt(i).getUri());
            else if(data.getData()!=null) uris.add(data.getData());
            int n=0;
            for(Uri u:uris){
                if(req==REQ_COVER){ importCover(u); n++; }
                else if(req==REQ_IMPORT_ZIP){
                    try(InputStream in=getContentResolver().openInputStream(u)){readBackup(in);} n++;
                } else n+=importUri(u);
            }
            toast("Importado: "+n); refresh();
        }catch(Exception e){ toast("Error: "+e.getMessage()); }
    }
    String displayName(Uri u){
        try(Cursor c=getContentResolver().query(u,null,null,null,null)){
            if(c!=null&&c.moveToFirst()){
                int i=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if(i>=0)return c.getString(i);
            }
        }catch(Exception ignored){}
        return "rom.zip";
    }
    int importUri(Uri u) throws IOException {
        String name=displayName(u);
        try(InputStream in=getContentResolver().openInputStream(u)){
            String low=name.toLowerCase(Locale.ROOT);
            if(low.equals("cheat.dat")||low.equals("hiscore.dat")){
                File dir=new File(getFilesDir(),"system"); dir.mkdirs();
                try(OutputStream o=new FileOutputStream(new File(dir,low))){copy(in,o);}
                return 1;
            }
            if(low.endsWith(".zip")){ saveRom(name,in); return 1; } // set intacto
            if(isRom(name)){ saveRom(name,in); return 1; }
            if(isImage(name)){ saveCover(name,in); return 1; }
        }
        return 0;
    }
    boolean isRom(String n){ n=n.toLowerCase(Locale.ROOT);
        for(String e:EXT) if(n.endsWith(e))return true; return false; }
    boolean isImage(String n){ n=n.toLowerCase(Locale.ROOT);
        return n.endsWith(".png")||n.endsWith(".jpg")||n.endsWith(".jpeg")||n.endsWith(".webp"); }
    void saveRom(String name,InputStream in) throws IOException {
        File dir=romsDir(); // juegos, BIOS y sets padre juntos para que MAME los encuentre
        File out=new File(dir,safe(name));
        try(OutputStream o=new FileOutputStream(out)){copy(in,o);}
    }
    void saveCover(String name,InputStream in) throws IOException {
        File dir=new File(getFilesDir(),"covers"); dir.mkdirs();
        String b=name.substring(0,name.lastIndexOf('.'));
        Bitmap bmp=BitmapFactory.decodeStream(in); if(bmp==null)return;
        try(OutputStream o=new FileOutputStream(new File(dir,safe(b)+".png"))){
            bmp.compress(Bitmap.CompressFormat.PNG,100,o);
        }
    }
    void importCover(Uri u) throws IOException {
        if(coverTarget==null)return;
        try(InputStream in=getContentResolver().openInputStream(u)){
            Bitmap bmp=BitmapFactory.decodeStream(in); if(bmp==null)return;
            File dir=new File(getFilesDir(),"covers"); dir.mkdirs();
            try(OutputStream o=new FileOutputStream(new File(dir,base(coverTarget)+".png"))){
                bmp.compress(Bitmap.CompressFormat.PNG,100,o);
            }
        }
        coverTarget=null;
    }
    void scanTree(Uri tree){
        String docId=DocumentsContract.getTreeDocumentId(tree);
        int n=scanDoc(tree,docId,0);
        toast("Escaneo: "+n+" ROMs importadas");
    }
    int scanDoc(Uri tree,String docId,int depth){
        if(depth>6)return 0; int n=0;
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,docId);
        try(Cursor c=getContentResolver().query(children,
            new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                         DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                         DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)){
            if(c==null)return 0;
            while(c.moveToNext()){
                String id=c.getString(0), name=c.getString(1), mime=c.getString(2);
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) n+=scanDoc(tree,id,depth+1);
                else if(name!=null&&(isRom(name)||name.toLowerCase(Locale.ROOT).endsWith(".zip")||isImage(name))){
                    Uri doc=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    try{ n+=importUri(doc); }catch(Exception ignored){}
                }
            }
        }catch(Exception ignored){}
        return n;
    }
    @Override protected void onResume(){ super.onResume(); if(list!=null)refresh(); }
}
