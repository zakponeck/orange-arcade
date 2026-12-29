package com.zakponeck.orangearcade;

import android.animation.*;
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
    static final int REQ_IMPORT=1, REQ_SCAN=2, REQ_COVER=3, REQ_EXPORT=4, REQ_IMPORT_ZIP=5, REQ_IMPORT_HI=6, REQ_VERIFY_ZIP=7;
    String exportText; File hiTarget;
    static final String[] EXT={".zip",".chd",".7z"}; // sets arcade: el ZIP va intacto, su nombre es el set; CHD = disco
    List<File> games=new ArrayList<>(), shown=new ArrayList<>();
    String filter="Todos"; File coverTarget;
    EditText search; GridView list; TextView status; SharedPreferences prefs;
    BaseAdapter adapter; GradientDrawable rowBg,rowBgHi,playBg; final Map<String,Bitmap> coverCache=new LinkedHashMap<String,Bitmap>(64,.75f,true){protected boolean removeEldestEntry(Map.Entry<String,Bitmap> e){return size()>48;}};
    FrameLayout frame; LinearLayout content, drawer, drawerCol;
    boolean drawerOpen; int drawerW; ValueAnimator drawerAnim; int drawerGen;
    String highlightName; final List<String> importedNames=new ArrayList<>();
    float touchX, touchY, drawerTxStart; boolean dragCandidate, dragging, edgeStart;
    final Map<String,Integer> stateCounts=new HashMap<>();
    final Map<String,Long> sizeCache=new HashMap<>();
    final Map<String,String> missingCache=new HashMap<>();
    int scanGen;
    final Handler ui=new Handler(Looper.getMainLooper()); Runnable pendingFilter; boolean created;
    // Puerta única de menús/diálogos (v1.6.5): un solo diálogo a la vez,
    // doble toque no apila dos aperturas y la acción elegida se encadena
    // tras el cierre (170 ms) en vez de abrir el siguiente menú encima.
    Dialog gateDialog; boolean gateClosing; Runnable gatePending;
    long lastLaunchAt,lastDrawerAt;
    boolean gateTry(Dialog d){
        if(gateDialog!=null&&gateDialog.isShowing())return false;
        if(gateClosing)return false;
        gateDialog=d; return true;
    }
    void gateQueue(Runnable r){ if(gatePending==null)gatePending=r; }
    void gateRelease(){
        gateClosing=false;
        Runnable r=gatePending; gatePending=null;
        if(r!=null)r.run();
    }
    void gateDismiss(Dialog d,boolean[] acted,Runnable after){
        if(acted[0])return; acted[0]=true; gateClosing=true;
        if(gateDialog==d)gateDialog=null;
        d.dismiss();
        ui.postDelayed(()->{ gateClosing=false;
            if(after!=null)after.run();
            Runnable r=gatePending; gatePending=null;
            if(r!=null)r.run(); },170);
    }
    void gateWatch(Dialog d,boolean[] acted){
        d.setOnDismissListener(x->{
            if(gateDialog==d)gateDialog=null;
            if(!acted[0]){ acted[0]=true; gateClosing=true;
                ui.postDelayed(this::gateRelease,170); }
        });
    }

    File romsDir(){ File f=new File(getFilesDir(),"roms"); f.mkdirs(); return f; }
    static boolean isSnes(File f){ return false; }
    static String base(File f){ String n=f.getName(); int i=n.lastIndexOf('.'); return i>0?n.substring(0,i):n; }
    static String system(File f){ return "ARCADE"; }


    static int BG, CARD, ORANGE, ORANGE2, CREAM, MUTED;
    void applySkin(){ int[] c=Cabinet.skin(prefs.getInt("skin",0));
        BG=c[0]; CARD=c[1]; ORANGE=c[2]; ORANGE2=c[3]; CREAM=c[4]; MUTED=c[5]; }
    GradientDrawable round(int color,int radius,int stroke){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius);
        if(stroke!=0)g.setStroke(3,stroke); return g;
    }
    GradientDrawable grad(int a,int b,int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        g.setCornerRadius(radius); return g;
    }
    int dp(int v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    String versionName(){ try{ return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch(Exception e){ return "1.6.6"; } }
    // Premium compacto: superficies oscuras neutras, el acento solo en texto/borde fino
    static int mix(int a,int b,float t){
        return Color.rgb(Math.round(Color.red(a)+(Color.red(b)-Color.red(a))*t),
            Math.round(Color.green(a)+(Color.green(b)-Color.green(a))*t),
            Math.round(Color.blue(a)+(Color.blue(b)-Color.blue(a))*t)); }
    int surface(){ return mix(BG,CARD,.72f); }
    int surfaceHi(){ return mix(CARD,Color.WHITE,.07f); }
    int border(){ return Color.argb(64,Color.red(MUTED),Color.green(MUTED),Color.blue(MUTED)); }
    int accentSoft(){ return Color.argb(130,Color.red(ORANGE),Color.green(ORANGE),Color.blue(ORANGE)); }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b); prefs=getSharedPreferences("orange",MODE_PRIVATE); applySkin();
        frame=new FrameLayout(this); frame.setBackground(grad(CARD,BG,0));
        // Biblioteca arriba: barra compacta + buscador + lista ocupan la pantalla;
        // todo lo demás vive en la barra lateral deslizable (☰ o deslizar desde el borde).
        content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12),dp(8),dp(12),dp(8));
        LinearLayout bar=new LinearLayout(this); bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        Button menu=new Button(this); menu.setText("☰"); menu.setAllCaps(false);
        menu.setTextColor(CREAM); menu.setTextSize(18); menu.setContentDescription("Abrir menú lateral");
        menu.setBackground(round(surface(),dp(14),border())); menu.setPadding(0,0,0,0);
        menu.setOnClickListener(v->setDrawer(!drawerOpen,true));
        bar.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout titles=new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10),0,dp(6),0);
        TextView title=new TextView(this); title.setText("Orange Arcade");
        title.setTextColor(Color.WHITE); title.setTextSize(19); title.setSingleLine(true);
        title.setTypeface(Typeface.DEFAULT_BOLD); titles.addView(title);
        TextView sub=new TextView(this); sub.setText("Biblioteca · MAME 2003-Plus");
        sub.setTextColor(MUTED); sub.setTextSize(11); sub.setSingleLine(true); titles.addView(sub);
        bar.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        content.addView(bar);
        LinearLayout searchRow=new LinearLayout(this); searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp=new LinearLayout.LayoutParams(-1,-2);
        srLp.setMargins(0,dp(10),0,0); searchRow.setLayoutParams(srLp);
        search=new EditText(this); search.setHint("Buscar juego…"); search.setTextColor(Color.WHITE);
        search.setHintTextColor(MUTED); search.setSingleLine(true);
        search.setTextSize(15); search.setContentDescription("Buscar juego");
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(round(surface(),dp(22),border()));
        search.setPadding(dp(16),dp(6),dp(16),dp(6));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){
                if(s.length()>0)highlightName=null;
                if(pendingFilter!=null)ui.removeCallbacks(pendingFilter);
                pendingFilter=MainActivity.this::applyFilter; ui.postDelayed(pendingFilter,180); }
            public void afterTextChanged(Editable s){} });
        searchRow.addView(search,new LinearLayout.LayoutParams(0,dp(48),1));
        Button clearSearch=new Button(this); clearSearch.setText("✕"); clearSearch.setAllCaps(false);
        clearSearch.setTextColor(MUTED); clearSearch.setTextSize(15);
        clearSearch.setContentDescription("Limpiar búsqueda y filtro");
        clearSearch.setBackground(round(surface(),dp(14),border())); clearSearch.setPadding(0,0,0,0);
        clearSearch.setOnClickListener(v->{ search.setText(""); filter="Todos"; highlightName=null; refresh(); });
        LinearLayout.LayoutParams csLp=new LinearLayout.LayoutParams(dp(48),dp(48)); csLp.setMargins(dp(8),0,0,0);
        searchRow.addView(clearSearch,csLp);
        content.addView(searchRow);
        status=new TextView(this); status.setTextColor(MUTED); status.setTextSize(12);
        status.setPadding(dp(4),dp(7),dp(4),dp(5)); content.addView(status);
        list=new GridView(this); list.setFocusable(true); list.setFocusableInTouchMode(false);
        list.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        int cols=prefs.getBoolean("simple_folder",false)?1:
            getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ?(getResources().getDisplayMetrics().widthPixels>dp(900)?3:2):1;
        list.setNumColumns(cols); list.setHorizontalSpacing(dp(6)); list.setVerticalSpacing(dp(6));
        list.setSelector(round(surfaceHi(),dp(16),accentSoft()));
        list.setFastScrollEnabled(true); list.setClipToPadding(false); list.setPadding(0,0,0,dp(6));
        list.setOnItemClickListener((p,v,i,id)->play(shown.get(i)));
        list.setOnItemLongClickListener((p,v,i,id)->{ gameMenu(shown.get(i)); return true; });
        content.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        adapter=makeAdapter(); list.setAdapter(adapter);
        frame.addView(content,new FrameLayout.LayoutParams(-1,-1));
        // Barra lateral deslizable que EMPUJA la biblioteca: al abrirse, la lista
        // se encoge a la derecha y las portadas siguen visibles, nada queda tapado.
        drawerW=Math.min(dp(264),Math.round(getResources().getDisplayMetrics().widthPixels*.78f));
        drawer=new LinearLayout(this); drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setBackgroundColor(mix(BG,CARD,.55f)); drawer.setElevation(dp(16));
        ScrollView dsv=new ScrollView(this); dsv.setFillViewport(true);
        drawerCol=new LinearLayout(this); drawerCol.setOrientation(LinearLayout.VERTICAL);
        drawerCol.setPadding(dp(16),dp(18),dp(16),dp(16));
        LinearLayout dHead=new LinearLayout(this); dHead.setOrientation(LinearLayout.HORIZONTAL);
        dHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView dTitle=new TextView(this); dTitle.setText("🍊 Orange Arcade");
        dTitle.setTextColor(Color.WHITE); dTitle.setTextSize(17);
        dTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dHead.addView(dTitle,new LinearLayout.LayoutParams(0,-2,1));
        Button dClose=new Button(this); dClose.setText("✕"); dClose.setAllCaps(false);
        dClose.setTextColor(MUTED); dClose.setTextSize(15);
        dClose.setContentDescription("Cerrar menú lateral");
        dClose.setBackground(round(surface(),dp(12),border())); dClose.setPadding(0,0,0,0);
        dClose.setOnClickListener(v->setDrawer(false,true));
        dHead.addView(dClose,new LinearLayout.LayoutParams(dp(48),dp(48)));
        drawerCol.addView(dHead);
        TextView dSub=new TextView(this); dSub.setText("zakponeck · v"+versionName());
        dSub.setTextColor(MUTED); dSub.setTextSize(12); dSub.setPadding(0,dp(2),0,dp(6));
        drawerCol.addView(dSub);
        drawerSection("BIBLIOTECA");
        continueBtn=drawerItem("↻  Continuar",v->continuar());
        drawerItem("＋  Importar ROMs / ZIP",v->pick(REQ_IMPORT,true));
        drawerItem("🔎  Escanear carpeta",v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(i,REQ_SCAN); });
        drawerItem("🕹  Todos los juegos",v->{filter="Todos"; refresh();});
        drawerItem("★  Favoritos",v->{filter="★ Favoritos"; refresh();});
        drawerItem("🧭  Filtros y colecciones",v->libraryFilters());
        drawerItem("🎲  Juego al azar",v->randomGame());
        drawerItem("📊  Estadísticas de biblioteca",v->libraryStats());
        drawerItem("🧠  Compatibilidad por juego",v->compatList());
        drawerItem("♻  Duplicados por contenido",v->duplicates());
        drawerItem("📡  Diagnóstico de red",v->netDiagnostic());
        drawerItem("📁  Carpeta simple / cuadrícula",v->simpleFolderToggle());
        drawerItem("👥  Ocultar clones",v->hideClonesToggle());
        drawerItem("🎮  Mapeo de mando / navegación",v->keymapMenu());
        drawerItem("🧩  BIOS y sets que faltan",v->faltantes());
        drawerItem("☁  Sync y respaldo",v->syncDialog());
        drawerItem("🧹  Liberar espacio",v->freeSpace());
        drawerSection("JUGAR");
        drawerItem("👥  Multijugador WiFi",v->multiMenu(null));
        drawerItem("🏆  Torneos",v->tournaments(null));
        drawerItem("🏅  Hiscores",v->hiscores(null));
        drawerItem("🏆  Logros locales",v->achievements());
        drawerItem("🏅  RA local (progreso)",v->raLocal(null));
        drawerSection("APARIENCIA");
        drawerItem("🎨  Cabina: skin y shader",v->cabinetMenu());
        drawerSection("APP");
        drawerItem("⚙  Ajustes",v->settings());
        drawerItem("⬆  Buscar actualización",v->checkUpdate());
        drawerItem("Créditos y licencias",v->credits());
        TextView foot=new TextView(this);
        foot.setText("\nSin juegos, ROMs ni BIOS incluidos.\nMAME 2003-Plus, licencia no comercial: app gratis.");
        foot.setTextColor(MUTED); foot.setTextSize(11); drawerCol.addView(foot);
        dsv.addView(drawerCol); drawer.addView(dsv,new LinearLayout.LayoutParams(-1,-1));
        FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(drawerW,-1);
        dlp.gravity=Gravity.START; frame.addView(drawer,dlp);
        drawer.setTranslationX(-drawerW); drawer.setVisibility(View.GONE);
        // Insets reales: notch, barra de estado y navegación no tapan biblioteca ni menú
        frame.setOnApplyWindowInsetsListener((v,ins)->{
            content.setPadding(dp(12)+ins.getSystemWindowInsetLeft(),dp(8)+ins.getSystemWindowInsetTop(),
                dp(12)+ins.getSystemWindowInsetRight(),dp(8)+ins.getSystemWindowInsetBottom());
            drawerCol.setPadding(dp(16)+ins.getSystemWindowInsetLeft(),dp(18)+ins.getSystemWindowInsetTop(),
                dp(16)+ins.getSystemWindowInsetRight(),dp(16)+ins.getSystemWindowInsetBottom());
            return ins; });
        frame.addOnLayoutChangeListener((v,l,t,r,bb,ol,ot,orr,ob)->{
            if(r-l!=orr-ol)applyDrawerTx(drawer.getTranslationX()); });
        updateContinue();
        setContentView(frame); frame.requestApplyInsets(); status.setText("Cargando biblioteca…"); refreshAsync();
    }
    void drawerSection(String t){
        TextView tv=new TextView(this); tv.setText(t); tv.setTextColor(MUTED);
        tv.setTextSize(11); tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(6),dp(14),0,dp(4)); drawerCol.addView(tv);
    }
    Button continueBtn;
    Button drawerItem(String t,View.OnClickListener l){
        Button b=new Button(this); b.setText(t); b.setAllCaps(false);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        b.setTextColor(CREAM); b.setTextSize(14); b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END); b.setContentDescription(t.trim());
        b.setBackground(round(Color.TRANSPARENT,dp(12),0));
        b.setPadding(dp(10),0,dp(10),0); b.setMinHeight(dp(48));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));
        lp.setMargins(0,dp(1),0,dp(1)); b.setLayoutParams(lp);
        b.setFocusable(true); b.setOnClickListener(v->{
            long now=System.currentTimeMillis();
            if(now-lastDrawerAt<600)return; lastDrawerAt=now;
            setDrawer(false,true); l.onClick(v); });
        drawerCol.addView(b); return b;
    }
    // tx=-drawerW cerrado, tx=0 abierto; el contenido se desplaza y encoge igual.
    void applyDrawerTx(float tx){
        drawer.setTranslationX(tx);
        float open=Math.max(0,drawerW+tx);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)content.getLayoutParams();
        int fw=frame.getWidth();
        lp.leftMargin=Math.round(open);
        lp.width=fw>0?Math.round(fw-open):-1;
        content.setLayoutParams(lp);
    }
    void setDrawer(boolean open,boolean animate){
        drawerOpen=open;
        if(open)drawer.setVisibility(View.VISIBLE);
        float from=drawer.getTranslationX(), tx=open?0:-drawerW;
        final int gen=++drawerGen;
        if(drawerAnim!=null)drawerAnim.cancel();
        if(animate){
            drawerAnim=ValueAnimator.ofFloat(from,tx);
            drawerAnim.setDuration(220);
            drawerAnim.addUpdateListener(a->{ if(gen==drawerGen)
                applyDrawerTx((Float)a.getAnimatedValue()); });
            drawerAnim.addListener(new AnimatorListenerAdapter(){
                public void onAnimationEnd(Animator a){
                    // solo la animación vigente puede ocultar: cancelar la
                    // anterior disparaba su End y escondía el menú a mitad
                    if(gen==drawerGen&&!drawerOpen)drawer.setVisibility(View.GONE); } });
            drawerAnim.start();
        } else {
            applyDrawerTx(tx);
            if(!open)drawer.setVisibility(View.GONE);
        }
    }
    @Override public void onBackPressed(){
        if(drawerOpen){ setDrawer(false,true); return; }
        long now=System.currentTimeMillis();
        if(now-lastBack<2000)super.onBackPressed();
        else{lastBack=now;toast("Pulsa atrás otra vez para salir");}
    }
    // Deslizar desde el borde izquierdo abre; deslizar a la izquierda cierra.
    @Override public boolean dispatchTouchEvent(MotionEvent e){
        if(drawer!=null) switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                touchX=e.getX(); touchY=e.getY(); drawerTxStart=drawer.getTranslationX();
                edgeStart=!drawerOpen&&touchX<=dp(24);
                dragCandidate=edgeStart||drawerOpen; dragging=false;
                if(edgeStart)return true;
                break;
            case MotionEvent.ACTION_MOVE:
                if(dragCandidate){
                    float dx=e.getX()-touchX, dy=e.getY()-touchY;
                    if(!dragging&&Math.abs(dx)>dp(14)&&Math.abs(dx)>Math.abs(dy)*1.4f
                            &&(edgeStart?dx>0:dx<0)){
                        dragging=true; drawer.setVisibility(View.VISIBLE);
                        MotionEvent c=MotionEvent.obtain(e);
                        c.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(c); c.recycle();
                    }
                    if(dragging){
                        float tx=Math.max(-drawerW,Math.min(0,drawerTxStart+dx));
                        applyDrawerTx(tx);
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if(dragging){
                    dragging=false; dragCandidate=false;
                    setDrawer(drawer.getTranslationX()>-drawerW/2f,true);
                    return true;
                }
                dragCandidate=false;
                if(edgeStart){ edgeStart=false; return true; }
                break;
        }
        return super.dispatchTouchEvent(e);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c){
        super.onConfigurationChanged(c);
        // configChanges evita recrear: sin esto el ancho del menú y las
        // columnas quedaban con el tamaño de la orientación anterior
        drawerW=Math.min(dp(264),Math.round(getResources().getDisplayMetrics().widthPixels*.78f));
        FrameLayout.LayoutParams dlp=(FrameLayout.LayoutParams)drawer.getLayoutParams();
        dlp.width=drawerW; drawer.setLayoutParams(dlp);
        if(drawerAnim!=null)drawerAnim.cancel();
        applyDrawerTx(drawerOpen?0:-drawerW);
        drawer.setVisibility(drawerOpen?View.VISIBLE:View.GONE);
        int cols=prefs.getBoolean("simple_folder",false)?1:
            c.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ?(getResources().getDisplayMetrics().widthPixels>dp(900)?3:2):1;
        if(list!=null)list.setNumColumns(cols);
        if(frame!=null)frame.requestApplyInsets();
    }
    /** Actualización manual (nada se descarga solo): pregunta a GitHub
        Releases y, si hay versión nueva, ofrece abrir el APK oficial. */
    void checkUpdate(){
        toast("Buscando actualización…");
        new Thread(()->{
            String msg; String apk=null, tag=null;
            try{
                HttpURLConnection c=(HttpURLConnection)new URL(
                    "https://api.github.com/repos/zakponeck/orange-arcade/releases/latest")
                    .openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent","OrangeArcade/"+versionName()+" (zakponeck)");
                c.setRequestProperty("Accept","application/vnd.github+json");
                if(c.getResponseCode()!=200)throw new IOException("GitHub respondió "+c.getResponseCode());
                String json;
                try(InputStream in=c.getInputStream()){
                    json=new String(Seguro.readCapped(in,512*1024),StandardCharsets.UTF_8); }
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                if(m.find())tag=m.group(1);
                java.util.regex.Matcher a=java.util.regex.Pattern
                    .compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(json);
                while(a.find()){ String u=a.group(1);
                    if(u.startsWith("https://github.com/zakponeck/orange-arcade/releases/download/"))
                        apk=u; }
                if(tag==null)throw new IOException("respuesta sin versión");
                msg=Seguro.compareVersion(tag,versionName())>0
                    ?"Hay una versión nueva: "+tag+" (tienes v"+versionName()+"). "
                     +"Se instala encima, misma firma; tus juegos y estados se conservan."
                    :"Ya tienes la última versión (v"+versionName()+").";
            }catch(Exception e){ msg="No se pudo comprobar: "+e.getMessage(); }
            final String fmsg=msg, fapk=apk, ftag=tag;
            runOnUiThread(()->{
                if(fapk!=null&&ftag!=null&&Seguro.compareVersion(ftag,versionName())>0)
                    sheet("⬆ Actualización",fmsg,new String[]{"⬇ Descargar "+ftag+" (GitHub)"},
                        w->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(fapk))));
                else toast(fmsg);
            });
        }).start();
    }
    void pick(int req,boolean multiple){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,multiple);
        startActivityForResult(i,req);
    }
    // Escaneo completo (disco): lista, estados, tamaño y BIOS faltante en caché,
    // para que getView no toque disco al desplazar la biblioteca.
    Object[] scanLibrary(){
        List<File> found=new ArrayList<>(); collectInto(romsDir(),found);
        Collections.sort(found,(a,b)->a.getName().compareToIgnoreCase(b.getName()));
        Map<String,Integer> counts=new HashMap<>();
        Map<String,Long> sizes=new HashMap<>(); Map<String,String> missing=new HashMap<>();
        File rd=romsDir();
        for(File f:found){
            int states=0; File sd=new File(getFilesDir(),"states/"+base(f));
            String[] names=sd.isDirectory()?sd.list():null;
            if(names!=null) for(String s:names) if(s.endsWith(".state")) states++;
            counts.put(f.getName(),states); sizes.put(f.getName(),f.length());
            String miss=RomCheck.missingFor(f,rd);
            if(miss!=null)missing.put(f.getName(),miss);
        }
        return new Object[]{found,counts,sizes,missing};
    }
    @SuppressWarnings("unchecked")
    void applyScan(Object[] r){
        games=(List<File>)r[0];
        stateCounts.clear(); stateCounts.putAll((Map<String,Integer>)r[1]);
        sizeCache.clear(); sizeCache.putAll((Map<String,Long>)r[2]);
        missingCache.clear(); missingCache.putAll((Map<String,String>)r[3]);
        applyFilter();
    }
    void refresh(){ scanGen++; applyScan(scanLibrary()); }
    // Arranque y vuelta del juego: escanear fuera del hilo UI (sin tirón ni
    // pantalla congelada con muchos ZIP); si otro refresco gana, este se descarta.
    void refreshAsync(){
        final int gen=++scanGen;
        new Thread(()->{ Object[] r=scanLibrary();
            runOnUiThread(()->{ if(gen==scanGen)applyScan(r); }); }).start();
    }
    ArcadePlus.Meta meta(File f){ return ArcadePlus.meta(base(f),prefs.getString("meta_csv","")); }
    String tags(File f){ return prefs.getString("tags_"+f.getName(),""); }
    void applyFilter(){
        String q=search==null?"":search.getText().toString().toLowerCase(Locale.ROOT).trim();
        shown.clear();
        for(File f:games){
            if(prefs.getBoolean("hide_clones",false)&&RomCheck.isClone(base(f))) continue;
            if(filter.equals("★ Favoritos")&&!prefs.getBoolean("fav_"+f.getName(),false)) continue;
            if(filter.startsWith("Colección:")&&!ArcadePlus.tags(tags(f)).contains(filter.substring(10))) continue;
            if(!filter.equals("Todos")&&!filter.equals("★ Favoritos")&&!filter.startsWith("Colección:")
                &&!ArcadePlus.metaMatches(meta(f),filter)) continue;
            ArcadePlus.Meta mt=meta(f);
            String hay=(f.getName()+" "+(mt==null?"":mt.line())+" "+tags(f)).toLowerCase(Locale.ROOT);
            if(!q.isEmpty()&&!hay.contains(q)) continue;
            shown.add(f);
        }
        String sort=prefs.getString("lib_sort","nombre");
        if(sort.equals("tiempo"))shown.sort((a,b)->Long.compare(prefs.getLong("time_"+b.getName(),0),prefs.getLong("time_"+a.getName(),0)));
        else if(sort.equals("recientes"))shown.sort((a,b)->Long.compare(b.lastModified(),a.lastModified()));
        else if(sort.equals("nunca"))shown.sort((a,b)->{
            long ta=prefs.getLong("time_"+a.getName(),0),tb=prefs.getLong("time_"+b.getName(),0);
            int c=Long.compare(ta,tb);return c!=0?c:a.getName().compareToIgnoreCase(b.getName());});
        else shown.sort((a,b)->a.getName().compareToIgnoreCase(b.getName()));
        boolean hiVisible=false;
        if(highlightName!=null) for(File f:shown)
            if(f.getName().equalsIgnoreCase(highlightName))hiVisible=true;
        Intent bi=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int bat=bi==null?-1:Math.round(100f*bi.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)/Math.max(1,bi.getIntExtra(BatteryManager.EXTRA_SCALE,100)));
        String batTxt=bat<0?"":(" · 🔋 "+bat+"%"+(bat<=15?" (batería baja)":""));
        status.setText(shown.isEmpty()
            ?(games.isEmpty()?"Sin juegos todavía · abre ☰ → Importar ROMs / ZIP"
                             :"Ningún juego coincide con la búsqueda o el filtro")
            :(hiVisible?"✓ Recién importado: "+highlightName+" · ":"")
             +shown.size()+" juegos · "+filter+batTxt+" · toca para jugar, mantén para opciones");
        if(adapter!=null)adapter.notifyDataSetChanged();
    }
    BaseAdapter makeAdapter(){
        return new BaseAdapter(){
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return shown.get(i).getAbsolutePath().hashCode();}
            public boolean hasStableIds(){return true;}
            public View getView(int i,View v,ViewGroup p){
                File f=shown.get(i);
                LinearLayout row; ImageView img; TextView name,meta; Button play;
                if(v==null){
                    row=new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10),dp(8),dp(10),dp(8));
                    img=new ImageView(MainActivity.this);
                    img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    row.addView(img,new LinearLayout.LayoutParams(dp(46),dp(62)));
                    LinearLayout col=new LinearLayout(MainActivity.this);
                    col.setOrientation(LinearLayout.VERTICAL); col.setPadding(dp(12),0,dp(8),0);
                    name=new TextView(MainActivity.this);
                    name.setTextColor(Color.WHITE); name.setTextSize(16); name.setMaxLines(1);
                    name.setEllipsize(TextUtils.TruncateAt.END); col.addView(name);
                    meta=new TextView(MainActivity.this);
                    meta.setTextColor(MUTED); meta.setTextSize(12); meta.setMaxLines(2);
                    meta.setPadding(0,dp(3),0,0); col.addView(meta);
                    row.addView(col,new LinearLayout.LayoutParams(0,-2,1));
                    play=new Button(MainActivity.this); play.setText("▶ Jugar"); play.setAllCaps(false);
                    play.setTextColor(ORANGE); play.setTypeface(Typeface.DEFAULT_BOLD);
                    play.setTextSize(13); play.setPadding(dp(12),0,dp(12),0);
                    if(playBg==null)playBg=round(surfaceHi(),dp(19),border()); play.setBackground(playBg);
                    row.addView(play,new LinearLayout.LayoutParams(-2,dp(48)));
                    row.setTag(new Object[]{img,name,meta,play});
                    v=row;
                } else {
                    row=(LinearLayout)v;
                    Object[] h=(Object[])v.getTag();
                    img=(ImageView)h[0]; name=(TextView)h[1]; meta=(TextView)h[2]; play=(Button)h[3];
                }
                boolean hi=highlightName!=null&&f.getName().equalsIgnoreCase(highlightName);
                if(rowBg==null){rowBg=round(surface(),dp(16),border());rowBgHi=round(surfaceHi(),dp(16),accentSoft());} row.setBackground(hi?rowBgHi:rowBg);
                img.setImageBitmap(cover(f)); img.setContentDescription("Carátula de "+base(f));
                name.setText((prefs.getBoolean("fav_"+f.getName(),false)?"★ ":"")+base(f));
                long mins=prefs.getLong("time_"+f.getName(),0)/60000;
                int states=stateCounts.containsKey(f.getName())?stateCounts.get(f.getName()):0;
                String badge=f.getName().toLowerCase(Locale.ROOT).endsWith(".chd")?"💿 CHD (disco)"
                    :RomCheck.isBios(base(f))?"🧩 BIOS/padre":"ARCADE";
                String miss=missingCache.get(f.getName());
                Long sz=sizeCache.get(f.getName());
                ArcadePlus.Meta mt=meta(f);
                meta.setText((hi?"✓ recién importado · ":"")+badge+" · "+((sz==null?0:sz)/1024)
                    +" KB · estados "+states+"/10 · "+mins+" min"
                    +(miss!=null?" · ⚠ falta "+miss+".zip":"")
                    +(prefs.getBoolean("simple_folder",false)?"":
                    "\n"+ArcadePlus.systemOf(base(f),mt)+" · "+(mt==null?"Sin datos de metadatos":mt.line()))
                    +(tags(f).isEmpty()?"":" · 🏷 "+tags(f)));
                play.setFocusable(true); play.setContentDescription("Jugar "+base(f));
                play.setOnClickListener(x->play(f));
                return v;
            }
        };
    }
    void collect(File d){ collectInto(d,games); }
    void collectInto(File d,List<File> out){
        File[] fs=d.listFiles(); if(fs==null)return;
        for(File f:fs){ if(f.isDirectory()) collectInto(f,out);
            else { String n=f.getName().toLowerCase(Locale.ROOT);
                for(String e:EXT) if(n.endsWith(e)){ out.add(f); break; } } }
    }
    Bitmap cover(File f){
        Bitmap cached=coverCache.get(base(f));
        if(cached!=null)return cached;
        File c=new File(getFilesDir(),"covers/"+base(f)+".png");
        if(c.isFile()){
            BitmapFactory.Options o=new BitmapFactory.Options(); o.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(c.getAbsolutePath(),o);
            o.inJustDecodeBounds=false; o.inSampleSize=1;
            while(o.outWidth/(o.inSampleSize*2)>=184&&o.outHeight/(o.inSampleSize*2)>=248)
                o.inSampleSize*=2;
            Bitmap b=BitmapFactory.decodeFile(c.getAbsolutePath(),o);
            if(b!=null){ coverCache.put(base(f),b); return b; } }
        Bitmap b=Bitmap.createBitmap(120,160,Bitmap.Config.ARGB_8888);
        Canvas cv=new Canvas(b);
        cv.drawColor(surfaceHi());
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); p.setTextAlign(Paint.Align.CENTER);
        p.setColor(ORANGE); p.setTextSize(13); p.setTypeface(Typeface.DEFAULT_BOLD);
        cv.drawText(system(f),60,26,p);
        p.setColor(CREAM); p.setTextSize(60);
        String t=base(f);
        cv.drawText(t.isEmpty()?"?":t.substring(0,1).toUpperCase(Locale.ROOT),60,95,p);
        p.setColor(MUTED); p.setTextSize(15); p.setTypeface(Typeface.DEFAULT);
        if(t.length()>12)t=t.substring(0,12)+"…";
        cv.drawText(t,60,131,p);
        coverCache.put(base(f),b);
        return b;
    }
    void play(File f){
        String low=f.getName().toLowerCase(Locale.ROOT);
        if(low.endsWith(".chd")){
            sheet("💿 "+f.getName(),"Es un disco CHD: no se abre solo. Importa también el ZIP del juego "
                +"y déjalo junto al CHD; MAME lo encuentra al abrir el juego. La app no incluye CHD ni juegos.",
                new String[]{"🔍 Verificar CHD","＋ Importar ZIP del juego"},w->{
                if(w==0)verifyRom(f); else pick(REQ_IMPORT,true); });
            return;
        }
        if(RomCheck.isBios(base(f))){
            sheet("🧩 "+base(f)+" es BIOS/set padre","No es un juego: es el archivo que otros juegos necesitan "
                +"junto a ellos (ej. neogeo.zip para Metal Slug/KOF). Ya está en su sitio si lo importaste.",
                new String[]{"🔍 Verificar","▶ Intentar abrir de todos modos"},w->{
                if(w==0)verifyRom(f); else playNet(f,null,null,null); });
            return;
        }
        String miss=RomCheck.missingFor(f,romsDir());
        if(miss!=null&&prefs.getBoolean("hack_tolerant",false)){
            toast("⚠ Tolerancia hack: abro aunque falte "+miss+".zip");playNet(f,null,null,null);return;
        }
        if(miss!=null){
            sheet("⚠ Falta "+miss+".zip","Este juego necesita "+miss+".zip (BIOS/set padre) junto a los juegos "
                +"y no lo tienes importado. Sin eso MAME no abre. La app no incluye ni descarga BIOS: impórtala tú desde ☰ → Importar ROMs / ZIP.",
                new String[]{"＋ Importar "+miss+".zip ahora","🔍 Verificar ROMset","▶ Jugar de todos modos"},w->{
                if(w==0)pick(REQ_IMPORT,true); else if(w==1)verifyRom(f);
                else playNet(f,null,null,null); });
            return;
        }
        playNet(f,null,null,null);
    }
    void randomGame(){
        List<File> pool=new ArrayList<>();
        for(File f:shown){
            String low=f.getName().toLowerCase(Locale.ROOT);
            if(low.endsWith(".chd")||RomCheck.isBios(base(f)))continue;
            pool.add(f);
        }
        if(pool.isEmpty()){ toast("No hay juegos jugables en la vista actual; importa ROMs o limpia el filtro con ✕"); return; }
        File f=pool.get(ArcadePlus.randomIndex(pool.size(),System.nanoTime()));
        toast("🎲 Al azar: "+base(f));
        play(f);
    }
    void libraryStats(){
        int favs=0,never=0,states=0,noCover=0,playable=0;
        long totalTime=0,totalBytes=0; File most=null; long mostTime=0;
        for(File f:games){
            String low=f.getName().toLowerCase(Locale.ROOT);
            if(!low.endsWith(".chd")&&!RomCheck.isBios(base(f)))playable++;
            if(prefs.getBoolean("fav_"+f.getName(),false))favs++;
            long t=prefs.getLong("time_"+f.getName(),0); totalTime+=t;
            if(t<=0)never++;
            if(t>mostTime){mostTime=t;most=f;}
            states+=stateCounts.containsKey(f.getName())?stateCounts.get(f.getName()):0;
            Long sz=sizeCache.get(f.getName()); totalBytes+=sz==null?f.length():sz;
            if(!new File(getFilesDir(),"covers/"+base(f)+".png").isFile())noCover++;
        }
        String msg="Juegos en biblioteca: "+games.size()+" ("+playable+" jugables, sin contar BIOS/CHD sueltos)"
            +"\nFavoritos: "+favs
            +"\nTiempo total jugado: "+ArcadePlus.formatDuration(totalTime)
            +"\nMás jugado: "+(most==null?"ninguno todavía":base(most)+" · "+ArcadePlus.formatDuration(mostTime))
            +"\nNunca jugados: "+never
            +"\nEstados guardados: "+states
            +"\nTamaño de ROMs importadas: "+ArcadePlus.formatBytes(totalBytes)
            +"\nSin portada propia: "+noCover+" (☰ → Ajustes → portadas en lote)"
            +"\n\nEl tiempo se cuenta desde que la app lo registra; no incluye partidas de otros emuladores.";
        sheet("📊 Estadísticas de biblioteca",msg,null,null);
    }
    void verifyRom(File f){
        toast("Verificando "+f.getName()+"…");
        new Thread(()->{ String msg=RomCheck.romInfo(f,romsDir())+"\n\nSistema: "+ArcadePlus.systemOf(base(f),meta(f))+"\n"+compatText(f);
            prefs.edit().putBoolean("ach_verify",true).apply();
            runOnUiThread(()->sheet("🔍 "+f.getName(),msg,null,null)); }).start();
    }
    // ---------- ↻ Continuar (autoguardado) ----------
    void updateContinue(){
        if(continueBtn==null)return;
        String g=prefs.getString("auto_game","");
        boolean hay=!g.isEmpty()&&new File(getFilesDir(),
            "states/"+base(new File(g))+"/auto.state").isFile();
        continueBtn.setText(hay?"↻  Continuar: "+base(new File(g))
                               :"↻  Continuar (sin autoguardado)");
    }
    void continuar(){
        String g=prefs.getString("auto_game","");
        File f=g.isEmpty()?null:findGame(g);
        if(f==null){ toast("Aún no hay autoguardado: juega algo y al salir se guarda solo "
            +"(se apaga en ☰ del juego → Autoguardado)"); return; }
        play(f); // al abrir, el autoguardado continúa donde lo dejaste
    }
    // ---------- 🧩 BIOS/sets/CHD/samples que faltan ----------
    void faltantes(){
        Map<String,List<String>> rep=RomCheck.missingReport(games,romsDir());
        List<String> chd=RomCheck.chdSinZip(games);
        int samples=countFiles(new File(getFilesDir(),"system/samples"));
        int artwork=countFiles(new File(getFilesDir(),"system/artwork"));
        List<String> items=new ArrayList<>(); StringBuilder sb=new StringBuilder();
        for(Map.Entry<String,List<String>> e:rep.entrySet()){
            items.add("＋ Importar "+e.getKey()+".zip (BIOS/padre)");
            sb.append("🧩 Falta ").append(e.getKey()).append(".zip → ");
            List<String> g=e.getValue();
            for(int j=0;j<g.size()&&j<6;j++)sb.append(j>0?", ":"").append(g.get(j));
            if(g.size()>6)sb.append("… +").append(g.size()-6);
            sb.append("\n");
        }
        for(String c:chd){ items.add("＋ Importar el ZIP de "+c);
            sb.append("💿 ").append(c).append(" sin su ZIP al lado (el CHD solo no abre)\n"); }
        if(samples==0){ items.add("＋ Importar samples (opcional)");
            sb.append("🔊 Samples: ninguno importado (opcional; sin ellos algunos juegos "
                +"suenan sin efectos). Importa un ZIP con 'sample' en el nombre.\n"); }
        else sb.append("🔊 Samples importados: ").append(samples).append(" archivo(s)\n");
        if(artwork==0){ items.add("＋ Importar artwork/marco (opcional)");
            sb.append("🖼 Artwork: ninguno (opcional, marco/bezel). Importa PNG/ZIP con "
                +"'artwork' en el nombre.\n"); }
        else sb.append("🖼 Artwork importado: ").append(artwork).append(" archivo(s)\n");
        if(rep.isEmpty()&&chd.isEmpty())
            sb.insert(0,"✓ No falta ninguna BIOS, set padre ni ZIP de CHD para tus "
                +games.size()+" juegos.\n");
        items.add("＋ Importar ROMs / ZIP");
        sheet("🧩 BIOS y sets que faltan",
            sb+"\nToca una línea para importar ahí mismo. La app no incluye ni descarga "
            +"BIOS/ROMs: impórtalas tú desde tus placas.",
            items.toArray(new String[0]),w->pick(REQ_IMPORT,true));
    }
    int countFiles(File d){ String[] n=d.isDirectory()?d.list():null; return n==null?0:n.length; }
    // ---------- 🏅 RA local (progreso en tu teléfono, no oficial) ----------
    Object[][] raMilestones(File f){
        long mins=prefs.getLong("time_"+f.getName(),0)/60000;
        boolean score=!prefs.getString("scores_"+f.getName(),"").isEmpty();
        int states=stateCounts.containsKey(f.getName())?stateCounts.get(f.getName()):0;
        boolean auto=f.getName().equals(prefs.getString("auto_game",""))
            &&new File(getFilesDir(),"states/"+base(f)+"/auto.state").isFile();
        boolean tour=false; for(Tour t:tourList()) if(t.game.equalsIgnoreCase(base(f)))tour=true;
        return new Object[][]{
            {"Importado en tu biblioteca",true},
            {"Jugar 10 minutos ("+mins+" min)",mins>=10},
            {"Jugar 60 minutos",mins>=60},
            {"Registrar un hiscore",score},
            {"Guardar un estado",states>0||auto},
            {"Autoguardado listo para continuar",auto},
            {"Marcar favorito",prefs.getBoolean("fav_"+f.getName(),false)},
            {"Crear un torneo con este juego",tour},
        };
    }
    int raPercent(File f){ Object[][] m=raMilestones(f); int done=0;
        for(Object[] x:m)if((Boolean)x[1])done++; return done*100/m.length; }
    void raLocal(File f){
        if(f==null){
            if(games.isEmpty()){ toast("Importa primero tus ZIP desde ☰"); return; }
            String[] names=new String[games.size()];
            for(int i=0;i<games.size();i++)
                names[i]="🏅 "+base(games.get(i))+" · "+raPercent(games.get(i))+"%";
            sheet("🏅 RA local · progreso",
                "Progreso local en tu teléfono, estilo RetroAchievements pero NO oficial: "
                +"sin cuenta, sin servidor y sin enviar nada. Toca un juego para ver sus hitos.",
                names,w->raLocal(games.get(w)));
            return;
        }
        Object[][] m=raMilestones(f); int done=0; StringBuilder sb=new StringBuilder();
        for(Object[] x:m){ boolean ok=(Boolean)x[1]; if(ok)done++;
            sb.append(ok?"✅ ":"🔒 ").append(x[0]).append("\n"); }
        int pct=done*100/m.length;
        String bar=""; for(int i=0;i<10;i++)bar+=i<pct/10?"▓":"░";
        String texto="🏅 Orange Arcade · RA local\n"+base(f)+": "+pct+"% ("+done+"/"+m.length
            +" hitos)\n"+sb+"Progreso local de zakponeck (vargvikernes05@gmail.com), no oficial.";
        sheet("🏅 RA local · "+base(f),bar+" "+pct+"%\n\n"+sb
            +"\nProgreso solo en tu teléfono: no es RetroAchievements oficial, "
            +"no hay cuenta ni servidor.",
            new String[]{"📤 Compartir progreso (texto)"},w->{
                Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT,"RA local · "+base(f)+" · "+pct+"%");
                i.putExtra(Intent.EXTRA_TEXT,texto);
                startActivity(Intent.createChooser(i,"Compartir progreso")); });
    }
    void achievements(){
        long totalTime=0; int scores=0;
        for(Map.Entry<String,?> e:prefs.getAll().entrySet()){
            if(e.getKey().startsWith("time_")&&e.getValue() instanceof Long)totalTime+=(Long)e.getValue();
            if(e.getKey().startsWith("scores_"))scores++;
        }
        boolean hasChd=false,hasBios=false;
        for(File g:games){ if(g.getName().toLowerCase(Locale.ROOT).endsWith(".chd"))hasChd=true;
            if(RomCheck.isBios(base(g)))hasBios=true; }
        Object[][] ach={
            {"🕹 Primera moneda",games.size()>0,"Importa tu primer ZIP arcade"},
            {"📚 Coleccionista",games.size()>=10,"Ten 10 juegos en la biblioteca"},
            {"⏰ Una hora de sala",totalTime>=3600000,"Juega 60 minutos en total"},
            {"👥 Duelo WiFi",prefs.getBoolean("ach_multi",false),"Juega multijugador WiFi"},
            {"🏅 Récord anotado",scores>0,"Registra un hiscore"},
            {"🏆 Organizador",!tourList().isEmpty(),"Crea un torneo local"},
            {"🔍 Inspector",prefs.getBoolean("ach_verify",false),"Verifica un ROMset"},
            {"🎬 Director",prefs.getBoolean("ach_mp4",false),"Graba un MP4 en el juego"},
            {"💿 Disco listo",hasChd,"Importa un CHD"},
            {"🧩 BIOS en su sitio",hasBios,"Importa una BIOS/set padre"},
        };
        StringBuilder sb=new StringBuilder(); int done=0;
        for(Object[] a:ach){ boolean ok=(Boolean)a[1]; if(ok)done++;
            sb.append(ok?"✅ ":"🔒 ").append(a[0]).append(" — ").append(a[2]).append("\n"); }
        sheet("🏆 Logros locales · "+done+"/"+ach.length,
            sb+"\nLogros de la app en tu teléfono; no se envían a ningún servidor.",null,null);
    }
    void playNet(File f,String mode,String code,String ip){playNet(f,mode,code,ip,4);}
    void playNet(File f,String mode,String code,String ip,int players){
        playNet(f,mode,code,ip,players,null,null); }
    void playNet(File f,String mode,String code,String ip,int players,String room,String pass){
        long now=System.currentTimeMillis();
        if(now-lastLaunchAt<1200)return; lastLaunchAt=now; // doble toque no abre dos partidas
        Intent i=new Intent(this,EmulatorActivity.class);
        i.putExtra("rom",f.getAbsolutePath()); i.putExtra("snes",true); // 6 botones arcade
        i.putExtra("core",prefs.getString("core_"+base(f),"mame"));
        i.putExtra("spectator",prefs.getBoolean("net_spectator_next",false));
        prefs.edit().putBoolean("net_spectator_next",false).apply();
        if(mode!=null){ prefs.edit().putBoolean("ach_multi",true).apply(); i.putExtra("net_mode",mode); i.putExtra("net_code",code); i.putExtra("net_players",players);
            if(ip!=null)i.putExtra("net_ip",ip);
            if(room!=null)i.putExtra("net_room",room);
            if(pass!=null)i.putExtra("net_pass",pass); }
        startActivity(i);
    }
    File findGame(String name){
        for(File f:games) if(f.getName().equalsIgnoreCase(name)) return f;
        collect(romsDir());
        for(File f:games) if(f.getName().equalsIgnoreCase(name)) return f;
        return null;
    }

    void sheet(String title,String msg,String[] items,java.util.function.IntConsumer pick){
        if(gateDialog!=null&&gateDialog.isShowing())return; // doble apertura: se descarta
        if(gateClosing){ gateQueue(()->sheet(title,msg,items,pick)); return; }
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final boolean[] acted={false};
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18),dp(18),dp(18),dp(18)); col.setBackground(grad(CARD,BG,dp(22)));
        TextView t=new TextView(this); t.setText(title); t.setTextColor(Color.WHITE);
        t.setTextSize(19); t.setTypeface(Typeface.DEFAULT_BOLD); col.addView(t);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(CREAM);
            m.setTextSize(14); m.setPadding(0,dp(10),0,dp(10)); col.addView(m); }
        if(items!=null) for(int i=0;i<items.length;i++){ final int idx=i;
            Button b=new Button(this); b.setText(items[i]); b.setAllCaps(false);
            b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            b.setTextColor(CREAM); b.setMinHeight(dp(48));
            b.setTextSize(14); b.setSingleLine(false); b.setPadding(dp(14),dp(8),dp(14),dp(8));
            b.setBackground(round(surface(),dp(14),border()));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.setMargins(0,dp(4),0,dp(4));
            b.setLayoutParams(lp); b.setOnClickListener(v->gateDismiss(d,acted,()->{ if(pick!=null)pick.accept(idx); }));
            col.addView(b); }
        Button close=new Button(this); close.setText("Cerrar"); close.setAllCaps(false);
        close.setTextColor(ORANGE); close.setTypeface(Typeface.DEFAULT_BOLD); close.setMinHeight(dp(48));
        close.setBackground(round(surfaceHi(),dp(14),border()));
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);
        clp.setMargins(0,dp(8),0,0); close.setLayoutParams(clp);
        close.setOnClickListener(v->gateDismiss(d,acted,null)); col.addView(close);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        if(!gateTry(d))return;
        gateWatch(d,acted);
        d.show();
    }
    void gameMenu(File f){
        boolean fav=prefs.getBoolean("fav_"+f.getName(),false);
        sheet(base(f),null,new String[]{"▶ Jugar","👥 Multijugador WiFi (2-4P)",
                fav?"Quitar favorito":"★ Favorito","🖼 Poner carátula",
                "🌐 Buscar carátula online (solo al tocar)","🏅 Hiscores de este juego",
                "🏆 Torneo con este juego","🔍 Verificar ROMset/BIOS","Exportar .sav",
                "🎮 Perfil de controles: "+("juego".equals(prefs.getString("pad_profile_"+base(f),"global"))
                    ?"solo este juego":"global"),
                "🏅 RA local de este juego","🧠 Ficha de compatibilidad","🏷 Colección / etiquetas",
                "⚡ Perfil de rendimiento","🧾 Metadatos de este juego","🔎 Rominfo / diagnóstico","🖼 Vista previa",
                "Borrar juego (conserva estados)","Créditos y licencias"},w->{
                if(w==0)play(f);
                else if(w==1)multiMenu(f);
                else if(w==2){prefs.edit().putBoolean("fav_"+f.getName(),!fav).apply();refresh();}
                else if(w==3){coverTarget=f;pick(REQ_COVER,false);}
                else if(w==4)coverOnline(f);
                else if(w==5)hiscores(f);
                else if(w==6)tournaments(f);
                else if(w==7)verifyRom(f);
                else if(w==8)exportSav(f);
                else if(w==9){ boolean aJuego=!"juego".equals(prefs.getString("pad_profile_"+base(f),"global"));
                    prefs.edit().putString("pad_profile_"+base(f),aJuego?"juego":"global").apply();
                    toast(aJuego?"🎮 Perfil solo para "+base(f)+": edítalo dentro del juego (☰ → Editar controles)"
                                :"🎮 Perfil global para todos los juegos"); }
                else if(w==10)raLocal(f);
                else if(w==11)compatSheet(f);
                else if(w==12)tagEditor(f);
                else if(w==13)perfProfile(f);
                else if(w==14)metaEditor(f);
                else if(w==15)romInfo(f);
                else if(w==16)preview(f);
                else if(w==17)confirmDelete(f);
                else credits();
            });
    }
    // ---------- 🧹 Liberar espacio (v1.6.5) ----------
    // El ZIP del set se lee intacto, sin descomprimir: una sola copia
    // importada junto a su BIOS/CHD, porque MAME/FBNeo buscan los
    // archivos hermanos por nombre en la misma carpeta (una referencia
    // SAF suelta no les sirve). Reimportar el mismo nombre pisa esa
    // única copia. Liberar solo borra temporales y copias derivadas
    // (ArcadePlus.isFreeable); nunca juegos, BIOS, estados ni saves.
    List<File> freeableFiles(){
        List<File> out=new ArrayList<>();
        collectFreeable(getCacheDir(),"cache",out);
        collectFreeable(getFilesDir(),"",out);
        return out;
    }
    void collectFreeable(File f,String rel,List<File> out){
        if(f==null||!f.exists())return;
        if(f.isDirectory()){
            if(rel.equals("states")||rel.equals("saves")||rel.equals("covers")
                    ||rel.equals("system"))return;
            if(rel.isEmpty()){
                collectFreeable(new File(f,"roms"),"roms",out);
                File[] fs=f.listFiles(); if(fs!=null)for(File c:fs)
                    if(c.isFile()&&ArcadePlus.isFreeable(c.getName()))out.add(c);
                return;
            }
            File[] fs=f.listFiles(); if(fs!=null)for(File c:fs)
                collectFreeable(c,rel+"/"+c.getName(),out);
            return;
        }
        if(ArcadePlus.isFreeable(rel))out.add(f);
    }
    void freeSpace(){
        List<File> files=freeableFiles();
        long bytes=0; for(File f:files)bytes+=f.length();
        long romBytes=0; for(File f:games)romBytes+=f.length();
        String msg="ZIP sin duplicar: cada set se lee intacto, sin descomprimir, en una sola copia "
            +"importada junto a su BIOS/CHD (ej. neogeo.zip, que importas tú: no viene en la app). "
            +"MAME/FBNeo buscan esos hermanos por nombre en la misma carpeta, por eso no se juega "
            +"desde una referencia suelta del selector. Reimportar el mismo nombre pisa la única copia.\n\n"
            +"Biblioteca importada: "+games.size()+" archivos · "+ArcadePlus.formatBytes(romBytes)
            +" (no se toca).\n"
            +"Liberable ahora: "+files.size()+" temporales/copias derivadas · "
            +ArcadePlus.formatBytes(bytes)
            +" (caché, .tmp/.bak y copias de cheat/samples/artwork junto a los ZIP; "
            +"se recrean al jugar si el núcleo las pide).\n\n"
            +"No se borran juegos, BIOS, CHD, estados, saves ni carátulas.";
        if(files.isEmpty()||bytes==0){
            sheet("🧹 Liberar espacio",msg+"\n\n✓ Ya está limpio: nada que liberar.",null,null);
            return;
        }
        sheet("🧹 Liberar espacio",msg,
            new String[]{"🧹 Liberar "+ArcadePlus.formatBytes(bytes)+" ahora"},w->{
                int n=0; long freed=0;
                for(File f:freeableFiles()){ long len=f.length();
                    if(f.delete()){ n++; freed+=len; } }
                toast("🧹 Liberados "+ArcadePlus.formatBytes(freed)+" ("+n+" archivos) · juegos y BIOS intactos");
                refresh();
            });
    }
    void settings(){
        sheet("⚙ Ajustes","Orange Arcade v"+versionName()+"\nCréditos: zakponeck\nvargvikernes05@gmail.com\n\n"+
            "Núcleos: MAME 2003-Plus y FBNeo (libretro, FBNeo en arm64/ARM), licencias no comerciales: esta app es gratis, no se vende y no va a tiendas.\n"+
            "Puente libretro propio. Licencia completa dentro del APK (assets).\n\n"+
            "APK universal: arm64-v8a, armeabi-v7a, x86_64 y x86. Android 7+.\n"+
            "ROMs: importa los ZIP tal cual (no los descomprimas); el nombre del ZIP es el set, ej. mslug.zip. Se lee intacto en una sola copia junto a su BIOS/CHD (☰ → Liberar espacio borra temporales y copias derivadas, nunca juegos ni BIOS). Resolución: el núcleo dibuja a su resolución nativa arcade (varía por juego); en el juego ☰ → Orientación y aspecto puedes topar la presentación a Original/480p/720p/1080p suave (bilineal, no render nativo). "+
            "BIOS y sets padre (neogeo.zip, etc.) se importan igual y quedan junto a los juegos.\n"+
            "Cheats: importa tu cheat.dat de MAME desde ☰ → Importar y actívalos en el menú del juego.\n"+
            "Controles: COIN mete moneda, START empieza; en el juego, ☰ → Editar controles (mover, pellizcar, tamaño, opacidad y ocultar/mostrar botón por botón; el ☰ siempre queda visible).\n\n"+
            "No incluye juegos, ROMs ni BIOS. Usa solo copias de tus propias placas.\n\n"+
            "✨ v1.6.6 (pulido): preferencias restauradas fuera de rango ya no cierran la app (skin/shader/modo/tate/overlay/orientación/aspecto/preset se acotan a su lista), la invitación WiFi dice la versión real y aquí queda qué probar. 🧪 Prueba en tu teléfono: abrir un Neo Geo con tu neogeo.zip, ☰ → Reiniciar juego (confirmación), COIN/START, Editar controles (ocultar un botón) y Liberar espacio. ⚠️ Fuera de tiendas (MAME/FBNeo no comercial), sin juegos ni BIOS; presentación suave no es render nativo. Misma firma: instala encima.\n\n"+
            "v1.6.5: pulido — menús con puerta única (doble toque no apila aperturas y la siguiente pantalla se encadena tras cerrar), botones que caían en otra opción corregidos (Macros, Tate, Modo de control), 🧹 Liberar espacio en ☰ (temporales y copias derivadas; ZIP intacto sin descomprimir en una sola copia), presentación Original/480p/720p/1080p suave honesta en Orientación y aspecto, controles por defecto sin solapes en vertical, juego dentro de los insets (notch/navegación) y aviso claro si un ZIP no abre en vez de pantalla negra. v1.6.4: 👁 ocultar/mostrar botón por botón en Editar controles (lista con conteo, mostrar todos, fantasma ✕ al mover, ☰ siempre visible; se guarda por perfil/orientación y restaurar conserva posición y tamaño). v1.6.3: 🎲 Juego al azar y 📊 Estadísticas de biblioteca en la barra lateral (☰), y botón ✕ junto al buscador para limpiar búsqueda y filtro de un toque. v1.6.2: cierre seguro al salir (hilos parados antes de descargar el núcleo, sin cierre por carrera) y Burst 4x ya no se queda pegado al abrir el menú o salir de la app. v1.6.1: pulido — COIN/START ya no se pegan (multitáctil por puntero y soltar botones al abrir menú/rotar/salir), juego y audio en pausa al abrir el menú o salir de la app, ritmo de frames sin deriva, estados/saves/importación/respaldo atómicos con topes anti ZIP-bomba (un corte ya no destruye el archivo bueno), rominfo con topes y CHD claro, menú lateral correcto al rotar y buscador manual de actualización en GitHub (☰). v1.6.0: compatibilidad por núcleo con historial/FPS y cuarentena de autoguardado, biblioteca con metadatos/filtros/colecciones/duplicados, controles especiales y autofire, MP4 con audio 10/30/60 s y GIF, cheats con buscador/favoritos y DIP honesto por núcleo, multijugador con diagnóstico/espectador/chat/retardo, rendimiento por juego, respaldo incremental verificado y TV/mando. v1.5.0: autoguardado con Continuar, perfiles de controles por juego, lista de BIOS/sets/CHD/samples que faltan con importar ahí, FBNeo incluido de verdad (arm64/ARM; en x86 se usa MAME), filtros curvatura/fósforo/neón y marcos nuevos, RA local con compartir texto (no oficial), salas multijugador con nombre y contraseña, y pulido (arranque fluido, blancos táctiles 48dp, insets, sin opciones muertas). v1.4.1: Android 7 corregido. v1.4.0: multijugador 2-4P con salas cercanas, invitación compartible, lista de jugadores/ping y reconexión automática. v1.3.2: pulido — biblioteca fluida, COIN/START visibles, batería con aviso. Diseño compacto premium, biblioteca arriba y barra lateral deslizable (☰ o borde izquierdo), "+
            "botones pequeños sin cuadros naranjas y el ZIP importado se muestra resaltado en la biblioteca. "+
            "v1.3: aviso de BIOS faltante (neogeo.zip y otros), verificar ROMset (CRC/BIOS/padre), "+
            "CHD, samples y artwork importables, lightgun, volante, Tate, overlays, DIP/servicio, "+
            "4 jugadores local con mandos, MP4 10 s, logros locales, sync ampliado y rollback WiFi. "+
            "v1.2.1: pulido de fluidez, "+
            "controles táctiles de al menos 48dp, textos completos e insets de notch/navegación.\n"+
            "v1.2: multijugador WiFi 2P (código de sala o IP, misma red y mismo ZIP), "+
            "carátulas online solo al pedirlas, hiscores locales con exportar, torneos locales, "+
            "skins de cabina y shaders CRT/LCD/scanlines.",
            new String[]{"🎨 Skin de cabina","📺 Shader de pantalla","👥 Multijugador WiFi",
                "🌐 Descargar carátulas faltantes (solo ahora)","🏅 Hiscores","🏆 Torneos","🏆 Logros locales","☁ Sync y respaldo","🧹 Liberar espacio"},w->{
                if(w==0)skinPicker(); else if(w==1)shaderPicker();
                else if(w==2)multiMenu(null); else if(w==3)coverBulk();
                else if(w==4)hiscores(null); else if(w==5)tournaments(null);
                else if(w==6)achievements(); else if(w==7)syncDialog(); else freeSpace();
            });
    }
    void credits(){
        sheet("Créditos","Orange Arcade de zakponeck\nvargvikernes05@gmail.com\n\n"+
            "Núcleos: MAME 2003-Plus y FBNeo (libretro), licencias no comerciales (app gratis, fuera de tiendas). Licencias completas dentro del APK (assets).\nPuente libretro propio.\n\n"+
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
    final SyncRespaldo sync=new SyncRespaldo(this);
    void syncDialog(){ sync.syncDialog(); }
    /** Nombre seguro: sin separadores y nunca "." ni ".." (evita salirse de la carpeta). */
    static String safe(String s){ return Seguro.safe(s); }
    /** Copia de archivo compatible con Android 7 (java.nio.file es API 26). */
    static void copyFile(File from,File to) throws IOException {
        try(InputStream in=new FileInputStream(from)){
            Seguro.copyAtomic(in,to,Math.max(1,from.length())); }
    }
    static void copy(InputStream in,OutputStream out) throws IOException {
        byte[] b=new byte[8192]; int n; while((n=in.read(b))>0)out.write(b,0,n);
    }
    // Topes de importación: un archivo corrupto o gigante no debe llenar el
    // teléfono ni tumbar la app por memoria. CHD puede ser de varios GB.
    static final long MAX_ROM=2L*1024*1024*1024, MAX_CHD=8L*1024*1024*1024,
        MAX_EXTRA=256L*1024*1024, MAX_CSV=8L*1024*1024, MAX_COVER=32L*1024*1024;
    /** Carátula con tope y reducción: decodificar una imagen enorme tal cual
        era OOM seguro en teléfonos modestos. */
    Bitmap decodeCover(InputStream in) throws IOException {
        byte[] data=Seguro.readCapped(in,MAX_COVER);
        BitmapFactory.Options o=new BitmapFactory.Options(); o.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(data,0,data.length,o);
        if(o.outWidth<=0||o.outHeight<=0)return null;
        int sample=1;
        while(o.outWidth/sample>1024||o.outHeight/sample>1024)sample*=2;
        BitmapFactory.Options o2=new BitmapFactory.Options(); o2.inSampleSize=sample;
        return BitmapFactory.decodeByteArray(data,0,data.length,o2);
    }
    void writeCoverPng(File dest,Bitmap bmp) throws IOException {
        ByteArrayOutputStream bos=new ByteArrayOutputStream();
        if(!bmp.compress(Bitmap.CompressFormat.PNG,100,bos))
            throw new IOException("no se pudo guardar la carátula");
        Seguro.writeAtomic(dest,bos.toByteArray());
    }
    void toast(String s){ Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }

    // Tras importar: limpia búsqueda/filtro, resalta el ZIP y desplaza la lista hasta él.
    void showImported(int n){
        if(importedNames.isEmpty()){
            toast(n>0?"Importado ✓ (samples/artwork/cheat no van a la biblioteca)"
                     :"No se importó nada: elige un ZIP/CHD de ROM o BIOS");
            refresh(); return;
        }
        filter="Todos";
        if(search!=null&&search.getText().length()>0)search.setText("");
        highlightName=importedNames.get(0);
        refresh();
        int idx=-1;
        for(int i=0;i<shown.size();i++)
            if(shown.get(i).getName().equalsIgnoreCase(highlightName))idx=i;
        if(idx>=0){ final int at=idx; list.post(()->list.setSelection(at)); }
        StringBuilder names=new StringBuilder(); boolean bios=false;
        for(int i=0;i<Math.min(3,importedNames.size());i++){
            if(i>0)names.append(", ");
            names.append(importedNames.get(i));
            if(RomCheck.isBios(base(new File(importedNames.get(i)))))bios=true;
        }
        if(importedNames.size()>3)names.append(" y ").append(importedNames.size()-3).append(" más");
        toast("✓ En tu biblioteca: "+names
            +(bios?" · BIOS/padre junto a los juegos":""));
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null)return;
        try{
            if(req==REQ_SCAN){
                Uri tree=data.getData(); toast("Escaneando carpeta…");
                new Thread(()->{
                    importedNames.clear();
                    int n=scanTree(tree);
                    runOnUiThread(()->showImported(n));
                }).start();
                return;
            }
            if(req==REQ_EXPORT){
                try(OutputStream o=getContentResolver().openOutputStream(data.getData())){
                    if(exportText!=null){ o.write(exportText.getBytes(StandardCharsets.UTF_8));
                        exportText=null;
                    } else if(coverTarget!=null&&(coverTarget.getName().endsWith(".sav")||coverTarget.getName().endsWith(".hi")||coverTarget.getName().endsWith(".nv"))){
                        try(InputStream in=new FileInputStream(coverTarget)){copy(in,o);}
                        coverTarget=null;
                    } else sync.writeBackup(o);
                }
                toast("Exportado ✓"); return;
            }
            List<Uri> uris=new ArrayList<>();
            if(data.getClipData()!=null)
                for(int i=0;i<data.getClipData().getItemCount();i++)
                    uris.add(data.getClipData().getItemAt(i).getUri());
            else if(data.getData()!=null) uris.add(data.getData());
            if(req==REQ_IMPORT)toast("Importando…");
            new Thread(()->{
                int n=0; String err=null; importedNames.clear();
                try{
                    for(Uri u:uris){
                        if(req==REQ_IMPORT_HI){ importHi(u); n++; }
                        else if(req==REQ_COVER){ importCover(u); n++; }
                        else if(req==REQ_IMPORT_ZIP){
                            try(InputStream in=getContentResolver().openInputStream(u)){sync.readBackup(in);} n++;
                        } else if(req==REQ_VERIFY_ZIP){
                            String msg; try(InputStream in=getContentResolver().openInputStream(u)){msg=sync.verifyBackup(in);}
                            runOnUiThread(()->sheet("✓ Verificar respaldo",msg,null,null)); n++;
                        } else n+=importUri(u);
                    }
                }catch(Exception e){ err=e.getMessage(); }
                final int fn=n; final String ferr=err;
                runOnUiThread(()->{
                    if(ferr!=null){ toast("Error: "+ferr); refresh(); }
                    else if(req==REQ_IMPORT)showImported(fn);
                    else { toast("Importado: "+fn); refresh(); }
                });
            }).start();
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
            if(low.endsWith(".csv")&&(low.contains("meta")||low.contains("arcade"))){
                byte[] data=Seguro.readCapped(in,MAX_CSV);
                String merged=ArcadePlus.mergeMeta(prefs.getString("meta_csv",""),
                    new String(data,StandardCharsets.UTF_8));
                prefs.edit().putString("meta_csv",merged).apply(); return 1;
            }
            if(low.equals("cheat.dat")||low.equals("hiscore.dat")){
                File dir=new File(getFilesDir(),"system"); dir.mkdirs();
                Seguro.copyAtomic(in,new File(dir,low),MAX_EXTRA);
                return 1;
            }
            if(low.contains("sample")&&low.endsWith(".zip")){
                File dir=new File(getFilesDir(),"system/samples"); dir.mkdirs();
                Seguro.copyAtomic(in,new File(dir,safe(name)),MAX_EXTRA); return 1; }
            if(low.contains("artwork")&&(low.endsWith(".zip")||isImage(name))){
                File dir=new File(getFilesDir(),"system/artwork"); dir.mkdirs();
                Seguro.copyAtomic(in,new File(dir,safe(name)),MAX_EXTRA); return 1; }
            if(low.endsWith(".7z")){ return import7z(name,in); }
            if(low.endsWith(".chd")){ saveRom(name,in); return 1; }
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
        // Atómico: si la copia se corta, el ZIP bueno anterior no se destruye
        long max=name.toLowerCase(Locale.ROOT).endsWith(".chd")?MAX_CHD:MAX_ROM;
        long n=Seguro.copyAtomic(in,out,max);
        if(n==0){ out.delete(); throw new IOException("archivo vacío: "+name); }
        importedNames.add(out.getName());
    }
    void saveCover(String name,InputStream in) throws IOException {
        File dir=new File(getFilesDir(),"covers"); dir.mkdirs();
        String b=name.substring(0,name.lastIndexOf('.'));
        Bitmap bmp=decodeCover(in); if(bmp==null)return;
        writeCoverPng(new File(dir,safe(b)+".png"),bmp);
    }
    void importCover(Uri u) throws IOException {
        if(coverTarget==null)return;
        try(InputStream in=getContentResolver().openInputStream(u)){
            Bitmap bmp=decodeCover(in); if(bmp==null)return;
            File dir=new File(getFilesDir(),"covers"); dir.mkdirs();
            writeCoverPng(new File(dir,base(coverTarget)+".png"),bmp);
            coverCache.remove(base(coverTarget));
        }
        coverTarget=null;
    }
    int scanCount;
    int scanTree(Uri tree){
        scanCount=0;
        String docId=DocumentsContract.getTreeDocumentId(tree);
        return scanDoc(tree,docId,0);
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
                if(scanCount>=2000)break; // tope: carpeta gigante no cuelga la app
                String id=c.getString(0), name=c.getString(1), mime=c.getString(2);
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) n+=scanDoc(tree,id,depth+1);
                else if(name!=null&&(isRom(name)||name.toLowerCase(Locale.ROOT).endsWith(".zip")||name.toLowerCase(Locale.ROOT).endsWith(".7z")||isImage(name))){
                    Uri doc=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    scanCount++;
                    try{ n+=importUri(doc); }catch(Exception ignored){}
                }
            }
        }catch(Exception ignored){}
        return n;
    }

    // ---------- v1.6 biblioteca/compatibilidad/red ----------
    void libraryFilters(){
        List<String> items=new ArrayList<>(Arrays.asList("🕹 Todos","★ Favoritos","Sin datos",
            "↕ Orden: "+prefs.getString("lib_sort","nombre"),"🧾 Importar metadatos CSV"));
        for(String field:new String[]{"Sistema","Género","Año","Fabricante","Jugadores","Orientación","Control"})
            items.add("Filtro · "+field);
        TreeSet<String> cols=new TreeSet<>();
        for(File f:games)cols.addAll(ArcadePlus.tags(tags(f)));
        for(String c:cols)items.add("🏷 Colección: "+c);
        sheet("🧭 Filtros y colecciones","Filtro actual: "+filter+
            "\nMetadatos propios importados: "+ArcadePlus.metaCount(prefs.getString("meta_csv",""))+
            " sets. CSV: set,título,género,año,fabricante,jugadores,orientación,botones,control. "+
            "Sin datos no se inventa: sale como Sin datos.",
            items.toArray(new String[0]),w->{
                String it=items.get(w);
                if(it.equals("🕹 Todos")){filter="Todos";refresh();}
                else if(it.equals("★ Favoritos")){filter="★ Favoritos";refresh();}
                else if(it.equals("Sin datos")){filter="Sin datos";refresh();}
                else if(it.startsWith("↕ Orden"))sortPicker();
                else if(it.startsWith("🧾"))pick(REQ_IMPORT,false);
                else if(it.startsWith("Filtro · "))metaValuePicker(it.substring(9));
                else if(it.startsWith("🏷 Colección: ")){filter="Colección:"+it.substring(14);refresh();}
            });
    }
    void sortPicker(){
        sheet("↕ Orden de biblioteca",null,new String[]{"Nombre","Más tiempo jugado","Recientes","Nunca jugados primero"},
            w->{prefs.edit().putString("lib_sort",new String[]{"nombre","tiempo","recientes","nunca"}[w]).apply();refresh();});
    }
    void metaValuePicker(String field){
        List<String> vals=ArcadePlus.metaValues(field,prefs.getString("meta_csv",""));
        String[] items=new String[vals.size()];
        for(int i=0;i<vals.size();i++)items[i]=field+": "+vals.get(i);
        sheet("🧭 "+field,null,items,w->{filter=items[w];refresh();});
    }
    boolean hasFbneoMain(){return new File(getApplicationInfo().nativeLibraryDir,"libfbneo.so").isFile();}
    String compatText(File f){
        String b=base(f);
        return ArcadePlus.compatLine("MAME",prefs.getString("compat_"+b+"_mame",""))+"\n"+
            ArcadePlus.compatLine("FBNeo",prefs.getString("compat_"+b+"_fbneo",""))+"\n\n"+
            "Recomendación: "+ArcadePlus.recommend(prefs.getString("compat_"+b+"_mame",""),
                prefs.getString("compat_"+b+"_fbneo",""),hasFbneoMain())+
            "\nNúcleo elegido: "+prefs.getString("core_"+b,"mame")+
            "\nEl historial se mide en tu teléfono: arranques, cierres al cargar autoguardado y FPS típico.";
    }
    void compatSheet(File f){
        sheet("🧠 Compatibilidad · "+base(f),compatText(f),
            new String[]{"▶ Jugar con MAME","▶ Jugar con FBNeo","↺ Borrar historial de este juego"},w->{
                if(w==2){prefs.edit().remove("compat_"+base(f)+"_mame").remove("compat_"+base(f)+"_fbneo").apply();toast("Historial borrado");}
                else {prefs.edit().putString("core_"+base(f),w==1?"fbneo":"mame").apply();play(f);}
            });
    }
    void compatList(){
        if(games.isEmpty()){toast("Importa primero tus ZIP");return;}
        String[] names=new String[games.size()];
        for(int i=0;i<games.size();i++){File f=games.get(i);
            names[i]="🧠 "+base(f)+" · "+ArcadePlus.recommend(
                prefs.getString("compat_"+base(f)+"_mame",""),
                prefs.getString("compat_"+base(f)+"_fbneo",""),hasFbneoMain());}
        sheet("🧠 Compatibilidad por juego","Historial real en tu teléfono, no publicidad de núcleos.",
            names,w->compatSheet(games.get(w)));
    }
    void duplicates(){
        toast("Calculando huellas de contenido…");
        new Thread(()->{
            Map<String,String> prints=new LinkedHashMap<>();
            for(File f:games)prints.put(f.getName(),ArcadePlus.fingerprint(f));
            Map<String,List<String>> groups=ArcadePlus.duplicateGroups(prints);
            StringBuilder sb=new StringBuilder();
            if(groups.isEmpty())sb.append("✓ Sin duplicados por contenido entre ").append(games.size()).append(" archivos.");
            else for(List<String> g:groups.values()){
                sb.append("♻ Mismo contenido:\n");
                for(String n:g)sb.append("• ").append(n).append("\n");
                sb.append("\n");
            }
            runOnUiThread(()->sheet("♻ Duplicados por contenido",
                sb+"\nHuella por CRC de entradas del ZIP: detecta el mismo set aunque cambie el nombre del archivo. No borro nada sin que lo pidas en el menú del juego.",
                null,null));
        }).start();
    }
    void tagEditor(File f){
        EditText e=input("Colecciones separadas por coma, ej. Pelea, Favoritos 90s");
        e.setText(tags(f));
        dialog("🏷 Colección / etiquetas · "+base(f),
            "Se guarda en tu teléfono y aparece en ☰ → Filtros y colecciones.",e,"Guardar",()->{
                prefs.edit().putString("tags_"+f.getName(),
                    ArcadePlus.joinTags(ArcadePlus.tags(e.getText().toString()))).apply();refresh();});
    }
    void metaEditor(File f){
        ArcadePlus.Meta mt=meta(f);
        EditText e=input("título,género,año,fabricante,jugadores,orientación,botones,control");
        if(mt!=null)e.setText(mt.title+","+mt.genre+","+mt.year+","+mt.maker+","+mt.players+","+mt.orientation+","+mt.buttons+","+mt.control);
        dialog("🧾 Metadatos · "+base(f),
            mt==null?"Sin datos todavía. Escribe los datos o importa un CSV de metadatos.":
            "Actual: "+mt.line(),e,"Guardar",()->{
                String line=base(f)+","+e.getText().toString().trim();
                if(ArcadePlus.parseMeta(line)==null){toast("Formato: título,género,año,fabricante,jugadores,orientación,botones,control");return;}
                prefs.edit().putString("meta_csv",ArcadePlus.mergeMeta(
                    prefs.getString("meta_csv",""),line)).apply();refresh();});
    }
    void perfProfile(File f){
        String cur=prefs.getString("perf_"+base(f),"auto,auto,1");
        sheet("⚡ Rendimiento · "+base(f),"Actual: "+cur+
            "\nPerfil por juego: frameskip, filtro y velocidad se guardan y aplican al abrir. "+
            "Si FPS cae, la app sugiere núcleo/filtro ligero según tu historial.",
            new String[]{"Auto (recomendado)","Fluido: frameskip 1 + filtro ligero","Calidad: sin frameskip + shader guardado",
                "Ahorro: frameskip 2 + sin shader","Velocidad 0.5x","Velocidad 1x","Velocidad 2x"},w->{
                String[] p=cur.split(","); if(p.length<3)p=new String[]{"auto","auto","1"};
                if(w==0)p=new String[]{"auto","auto",p[2]};
                else if(w==1)p=new String[]{"1","3",p[2]};
                else if(w==2)p=new String[]{"0","auto",p[2]};
                else if(w==3)p=new String[]{"2","0",p[2]};
                else p[2]=new String[]{"0.5","1","2"}[w-4];
                prefs.edit().putString("perf_"+base(f),p[0]+","+p[1]+","+p[2]).apply();
                toast("⚡ Perfil guardado para "+base(f));
            });
    }
    void simpleFolderToggle(){
        boolean on=!prefs.getBoolean("simple_folder",false);
        prefs.edit().putBoolean("simple_folder",on).apply();
        toast(on?"📁 Carpeta simple: lista de 1 columna, sin metadatos en fila":"📁 Cuadrícula normal con metadatos");
        recreate();
    }
    void hideClonesToggle(){
        boolean on=!prefs.getBoolean("hide_clones",false);
        prefs.edit().putBoolean("hide_clones",on).apply();
        toast(on?"👥 Clones ocultos (solo padres)":"👥 Clones visibles");
        refresh();
    }
    void romInfo(File f){
        toast("Leyendo rominfo…");
        new Thread(()->{
            String msg=RomCheck.romInfo(f,romsDir())+"\n\nSistema: "+ArcadePlus.systemOf(base(f),meta(f))+
                "\nMetadatos: "+(meta(f)==null?"Sin datos":meta(f).line())+"\n\n"+compatText(f);
            runOnUiThread(()->sheet("🔎 Rominfo · "+base(f),msg,
                new String[]{"▶ Jugar","▶ Jugar con el otro núcleo",
                    (prefs.getBoolean("hack_tolerant",false)?"○ ":"● ")+"Tolerancia hack/romset distinto"},w->{
                    if(w==0)play(f);
                    else if(w==1){String cur=prefs.getString("core_"+base(f),"mame");
                        prefs.edit().putString("core_"+base(f),cur.equals("fbneo")?"mame":"fbneo").apply();play(f);}
                    else {boolean on=!prefs.getBoolean("hack_tolerant",false);
                        prefs.edit().putBoolean("hack_tolerant",on).apply();
                        toast(on?"⚠ Tolerancia hack activada: abre aunque falte padre/BIOS o CRC distinto":"Tolerancia hack apagada");
                        romInfo(f);}
                }));
        }).start();
    }
    void preview(File f){
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);
        ImageView img=new ImageView(this);img.setImageBitmap(cover(f));
        img.setAdjustViewBounds(true);col.addView(img,new LinearLayout.LayoutParams(-1,dp(260)));
        File states=new File(getFilesDir(),"states/"+base(f));
        File[] thumbs=states.listFiles((d,n)->n.endsWith(".png"));
        if(thumbs!=null)for(File t:thumbs){
            Bitmap b=BitmapFactory.decodeFile(t.getAbsolutePath());if(b==null)continue;
            TextView tv=new TextView(this);tv.setText("Estado "+t.getName());tv.setTextColor(CREAM);col.addView(tv);
            ImageView iv=new ImageView(this);iv.setImageBitmap(b);iv.setAdjustViewBounds(true);
            col.addView(iv,new LinearLayout.LayoutParams(-1,dp(180)));
        }
        TextView info=new TextView(this);info.setTextColor(CREAM);
        info.setText(ArcadePlus.systemOf(base(f),meta(f))+" · "+(meta(f)==null?"Sin datos":meta(f).line())+
            "\n"+compatText(f));
        col.addView(info);
        dialogView("🖼 Vista previa · "+base(f),null,col,"▶ Jugar",()->play(f));
    }
    int import7z(String name,InputStream in) throws IOException {
        File tmp=new File(getCacheDir(),safe(name)+".tmp-"+System.nanoTime());
        String set=base(new File(name));
        File out=new File(romsDir(),safe(set)+".zip");
        File outTmp=new File(romsDir(),safe(set)+".zip.tmp-"+System.nanoTime());
        int imported=0, entries=0; long total=0;
        java.util.Set<String> leaves=new HashSet<>();
        try{
            Seguro.copyAtomic(in,tmp,MAX_ROM);
            try(org.apache.commons.compress.archivers.sevenz.SevenZFile seven=
                    new org.apache.commons.compress.archivers.sevenz.SevenZFile(tmp);
                ZipOutputStream z=new ZipOutputStream(new FileOutputStream(outTmp))){
                org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry e;
                byte[] buf=new byte[65536];
                while((e=seven.getNextEntry())!=null){
                    if(e.isDirectory())continue;
                    if(++entries>20000)throw new IOException("7z con demasiadas entradas");
                    String entry=e.getName().replace("\\","/");
                    String leaf=entry.substring(entry.lastIndexOf('/')+1);
                    if(leaf.isEmpty()||!leaves.add(leaf.toLowerCase(Locale.ROOT))){
                        // duplicado: se drena y se salta (antes ZipException
                        // a mitad dejaba el set anterior destruido)
                        int n; while((n=seven.read(buf))>0){ total+=n;
                            if(total>MAX_ROM)throw new IOException("7z demasiado grande"); }
                        continue;
                    }
                    if(leaf.toLowerCase(Locale.ROOT).endsWith(".zip")){
                        File nested=new File(romsDir(),safe(leaf));
                        File nestedTmp=new File(romsDir(),safe(leaf)+".tmp-"+System.nanoTime());
                        try{
                            long written=0;
                            try(OutputStream o=new FileOutputStream(nestedTmp)){
                                int n; while((n=seven.read(buf))>0){ o.write(buf,0,n);
                                    written+=n; total+=n;
                                    if(total>MAX_ROM)throw new IOException("7z demasiado grande"); }
                            }
                            if(written>0){ Seguro.moveAtomic(nestedTmp,nested);
                                importedNames.add(nested.getName()); imported++; }
                        }finally{ nestedTmp.delete(); }
                        continue;
                    }
                    z.putNextEntry(new ZipEntry(leaf));
                    int n; while((n=seven.read(buf))>0){ z.write(buf,0,n); total+=n;
                        if(total>MAX_ROM)throw new IOException("7z demasiado grande (tope 2 GB)"); }
                    z.closeEntry();
                }
            }
            if(outTmp.length()>22){ Seguro.moveAtomic(outTmp,out);
                importedNames.add(out.getName()); imported++; }
            return imported;
        }finally{ tmp.delete(); outTmp.delete(); }
    }
    void keymapMenu(){
        sheet("🎮 Mapeo de mando / navegación",
            "Biblioteca/TV: D-pad mueve foco, A entra, L1/R1 página, Y buscar, X filtros, atrás dos veces sale.\n"+
            "En juego: elige un botón arcade y pulsa la tecla/botón físico que quieres asignarle.",
            new String[]{"Asignar A","Asignar B","Asignar X","Asignar Y","Asignar L","Asignar R",
                "Asignar COIN","Asignar START","↺ Borrar mapeo personalizado"},w->{
                int[] ids={8,0,9,1,10,11,2,3};
                if(w<ids.length){keymapCapture=ids[w];toast("Pulsa ahora el botón físico para asignarlo");}
                else{SharedPreferences.Editor e=prefs.edit();
                    for(String k:new ArrayList<>(prefs.getAll().keySet()))if(k.startsWith("keymap_"))e.remove(k);
                    e.apply();toast("Mapeo restablecido");}
            });
    }
    void netDiagnostic(){
        String ip=NetPlay.localIp();
        sheet("📡 Diagnóstico de red",ArcadePlus.classifyIp(ip)+
            "\n\nPuertos sala: UDP "+NetPlay.UDP_PORT+" y TCP "+NetPlay.TCP_PORT+
            "; descubrimiento UDP "+NetPlay.DISCOVERY_PORT+
            ".\nMisma WiFi: buscar salas cercanas. Otra casa: misma VPN en ambos y entrar por IP virtual. "+
            "Internet directo solo con puertos reenviados; CGNAT puede bloquearlo aunque el código sea correcto."+
            "\n\nRetardo de entrada actual: "+ArcadePlus.clampDelay(prefs.getInt("net_delay",2))+" frames (se cambia dentro del juego ☰ → Multijugador).",
            new String[]{"👥 Multijugador WiFi"},w->multiMenu(null));
    }
    // ---------- 🎨 Cabina: skins y shaders ----------
    void cabinetMenu(){
        sheet("🎨 Cabina","Skin actual: "+Cabinet.SKIN_NAMES[ArcadePlus.clampIndex(prefs.getInt("skin",0),Cabinet.SKIN_NAMES.length)]
            +"\nShader actual: "+Cabinet.SHADER_NAMES[ArcadePlus.clampIndex(prefs.getInt("shader",0),Cabinet.SHADER_NAMES.length)],
            new String[]{"🎨 Cambiar skin de cabina","📺 Cambiar shader de pantalla"},w->{
            if(w==0)skinPicker(); else shaderPicker(); });
    }
    void skinPicker(){
        String[] items=new String[Cabinet.SKIN_NAMES.length];
        for(int i=0;i<items.length;i++)
            items[i]=(prefs.getInt("skin",0)==i?"● ":"○ ")+Cabinet.SKIN_NAMES[i];
        sheet("🎨 Skin de cabina","Se aplica a la biblioteca, menús y al marco del juego.",
            items,w->{ prefs.edit().putInt("skin",w).apply(); recreate(); });
    }
    void shaderPicker(){
        String[] items=new String[Cabinet.SHADER_NAMES.length];
        for(int i=0;i<items.length;i++)
            items[i]=(prefs.getInt("shader",0)==i?"● ":"○ ")+Cabinet.SHADER_NAMES[i];
        sheet("📺 Shader de pantalla","También puedes cambiarlo dentro del juego (☰).",
            items,w->{ prefs.edit().putInt("shader",w).apply(); toast(Cabinet.SHADER_NAMES[w]); });
    }

    // ---------- 👥 Multijugador WiFi ----------
    void multiMenu(File f){
        sheet("👥 Multijugador WiFi"+(f==null?"":" · "+base(f)),
            "2 a 4 jugadores, sin servidor central. El anfitrión es P1 y reparte P2-P4; "
            +"cada teléfono simula el mismo juego con su propio ZIP y la misma versión. "
            +"Entradas con frame, predicción y re-simulación local (rollback propio, no GGPO); "
            +"el anfitrión resincroniza estados al entrar, al reconectar, cada 20 s y al pedirlo.\n\n"
            +"Misma WiFi o misma VPN. Por internet directo haría falta reenviar UDP 47777 y TCP 47779 "
            +"en el router, y con CGNAT puede no funcionar: la ruta segura es VPN (ej. Tailscale) en ambos.",
            new String[]{"🏠 Crear sala (soy P1)","📡 Buscar salas cercanas",
                "🔑 Unirme con código de sala","🌐 Unirme por IP / VPN",
                "👁 Unirme como espectador","📡 Diagnóstico de red",
                "❓ Ayuda: internet, VPN y CGNAT"},w->{
                if(w==0){ if(f!=null)createRoom(f); else pickGame(g->createRoom(g)); }
                else if(w==1)joinNearby(f);
                else if(w==2)joinByCode(f);
                else if(f!=null&&w==3)joinByIp(f);
                else if(w==3)pickGame(g->joinByIp(g));
                else if(w==4){ prefs.edit().putBoolean("net_spectator_next",true).apply();
                    toast("👁 Espectador: elige sala cercana; miras sin jugar");
                    joinNearby(f); }
                else if(w==5)netDiagnostic();
                else sheet("❓ Internet, VPN y CGNAT",
                    "Sin servidor central, los teléfonos deben alcanzarse entre sí.\n\n"
                    +"• Misma casa/WiFi: crea sala y el otro toca Buscar salas cercanas.\n"
                    +"• Distinta casa: instala la misma VPN en ambos (ej. Tailscale), entra con la IP "
                    +"virtual del anfitrión (suele empezar 100.) y el mismo código.\n"
                    +"• IP pública directa: solo si el router del anfitrión reenvía UDP 47777 y TCP 47779. "
                    +"Si la compañía usa CGNAT, ese reenvío no llega y la conexión fallará aunque el código sea correcto.\n"
                    +"• Todos necesitan el mismo ZIP (mismo nombre) y Orange Arcade v"+versionName()+". "
                    +"Si alguien se cae, su puesto queda guardado y al volver se resincroniza solo.",
                    null,null);
            });
    }
    void pickGame(java.util.function.Consumer<File> cb){
        if(games.isEmpty()){ toast("Importa primero tus ZIP desde ☰ → Importar ROMs / ZIP"); return; }
        String[] names=new String[games.size()];
        for(int i=0;i<games.size();i++)names[i]=base(games.get(i));
        sheet("Elige el juego",null,names,w->cb.accept(games.get(w)));
    }
    void createRoom(File f){
        sheet("🏠 Crear sala · "+base(f),
            "¿Cuántos jugadores en total? El juego debe soportarlos (ej. TMNT, Simpsons, X-Men para 4). "
            +"Tú eres P1; los demás entran como P2, P3 y P4 en orden.",
            new String[]{"👥 2 jugadores","👥 3 jugadores","👥 4 jugadores"},
            w->roomNamePass(f,w+2));
    }
    void roomNamePass(File f,int players){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText name=input("Nombre de la sala (opcional), ej. Sala de Brandon"); col.addView(name);
        EditText pass=input("Contraseña de la sala (opcional)"); col.addView(pass);
        pass.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialogView("🏠 Tu sala · "+base(f),
            "El nombre se ve al buscar salas cercanas. Con contraseña, solo entra quien "
            +"la sepa (🔒 en la lista). Déjalo vacío para sala abierta.",
            col,"Crear sala",()->roomSheet(f,players,
                name.getText().toString().trim(),pass.getText().toString()));
    }
    void roomSheet(File f,int players,String room,String pass){
        String code=String.format(Locale.ROOT,"%06d",new Random().nextInt(1000000));
        String invite="👥 Orange Arcade · Multijugador"
            +(room.isEmpty()?"":"\nSala: "+room+(pass.isEmpty()?"":" 🔒 (pide la contraseña al anfitrión)"))
            +"\nJuego: "+f.getName()
            +"\nCódigo de sala: "+code+"\nIP del anfitrión: "+NetPlay.localIp()
            +"\nJugadores: hasta "+players
            +"\nEn Orange Arcade: ☰ → Multijugador WiFi → Buscar salas cercanas o Unirme con código."
            +"\nMisma WiFi o misma VPN, mismo ZIP y misma versión ("+versionName()+"). Sin servidor central.";
        sheet("🏠 Sala creada · "+base(f),
            (room.isEmpty()?"":"Sala: "+room+"\n")
            +(pass.isEmpty()?"Sala abierta (sin contraseña)\n":"🔒 Con contraseña (dísela solo a quien invites)\n")
            +"Código de sala: "+code+"\nTu IP: "+NetPlay.localIp()
            +"\nJugadores: hasta "+players+" (tú P1)\n\n"
            +"Comparte la invitación o dicta el código. En el otro teléfono: "
            +"👥 Multijugador WiFi → Buscar salas cercanas. Tú entras ya como P1 y esperas dentro del juego; "
            +"la píldora superior muestra quién entró y su ping.",
            new String[]{"▶ Entrar como P1","📤 Compartir invitación","📋 Copiar invitación"},w->{
                if(w==0)playNet(f,"host",code,null,players,room,pass);
                else if(w==1){
                    Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT,"Orange Arcade · sala "+code);
                    i.putExtra(Intent.EXTRA_TEXT,invite);
                    startActivity(Intent.createChooser(i,"Compartir invitación"));
                }else{
                    android.content.ClipboardManager cm=(android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                    if(cm!=null)cm.setPrimaryClip(android.content.ClipData.newPlainText("Orange Arcade",invite));
                    toast("Invitación copiada");
                }
            });
    }
    void joinNearby(File f){
        toast("Buscando salas cercanas…");
        acquireMulticast();
        new Thread(()->{
            java.util.List<String[]> rooms=NetPlay.discoverRooms(6000);
            runOnUiThread(()->{
                if(rooms.isEmpty()){
                    sheet("📡 Salas cercanas",
                        "No encontré salas en esta WiFi. Revisa que el anfitrión ya entró como P1, "
                        +"que ambos estén en la misma WiFi/VPN y que la red no bloquee el descubrimiento. "
                        +"También puedes unirte con código o por IP.",null,null);
                    return;
                }
                String[] names=new String[rooms.size()];
                for(int i=0;i<rooms.size();i++){
                    String[] r=rooms.get(i);
                    names[i]="👥 "+(r.length>6&&!r[6].isEmpty()?r[6]+" · ":"")+r[2]
                        +" · sala "+r[1]+" · "+r[4]+"/"+r[3]+" jugadores"
                        +(r.length>7&&r[7].equals("1")?" · 🔒":"")+" · "+r[0];
                }
                sheet("📡 Salas cercanas","Toca una sala para entrar. Necesitas el mismo ZIP.",
                    names,w->{
                        String[] r=rooms.get(w);
                        File g=f!=null&&f.getName().equalsIgnoreCase(r[2])?f:findGame(r[2]);
                        if(g==null){toast("El anfitrión juega "+r[2]+" y no tienes ese ZIP. Impórtalo primero.");return;}
                        int cap=4; try{cap=Integer.parseInt(r[3]);}catch(Exception ignored){}
                        String room=r.length>6?r[6]:"";
                        if(r.length>7&&r[7].equals("1"))askRoomPass(g,r[1],r[0],cap,room);
                        else playNet(g,"guest",r[1],r[0],cap,room,null);
                    });
            });
        }).start();
    }
    void joinByCode(File f){
        EditText e=input("Código de 6 dígitos");
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        dialog("🔑 Unirme con código","Misma WiFi que el anfitrión. Busco la sala unos segundos…",e,
            "Buscar sala",()->{
                String code=e.getText().toString().trim();
                if(code.isEmpty()){toast("Escribe el código");return;}
                toast("Buscando sala "+code+"…");
                acquireMulticast();
                new Thread(()->{
                    String[] found=NetPlay.discover(code,9000);
                    runOnUiThread(()->{
                        if(found==null){ toast("No encontré esa sala. Revisa código y WiFi/VPN, o únete por IP."); return; }
                        File g=f!=null&&f.getName().equalsIgnoreCase(found[2])?f:findGame(found[2]);
                        if(g==null){ toast("El anfitrión juega "+found[2]
                            +" y no tienes ese ZIP. Impórtalo primero."); return; }
                        int cap=4; try{cap=Integer.parseInt(found[3]);}catch(Exception ignored){}
                        String room=found.length>6?found[6]:"";
                        if(found.length>7&&found[7].equals("1"))askRoomPass(g,code,found[0],cap,room);
                        else playNet(g,"guest",code,found[0],cap,room,null);
                    });
                }).start();
            });
    }
    void askRoomPass(File g,String code,String ip,int cap,String room){
        EditText e=input("Contraseña de la sala 🔒");
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialog("🔒 Sala con contraseña"+(room.isEmpty()?"":" · "+room),
            "El anfitrión puso contraseña a esta sala. Escríbela para entrar.",
            e,"Entrar",()->playNet(g,"guest",code,ip,cap,room,e.getText().toString()));
    }
    void joinByIp(File f){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText ip=input("IP del anfitrión, ej. 192.168.1.50 o 100.x.x.x (VPN)"); col.addView(ip);
        EditText code=input("Código de sala (si te lo dieron)"); col.addView(code);
        code.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText pass=input("Contraseña de la sala (si tiene 🔒)"); col.addView(pass);
        pass.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialogView("🌐 Unirme por IP / VPN · "+base(f),
            "El anfitrión ve su IP al crear la sala. Misma WiFi o misma VPN. "
            +"Por internet directo necesita UDP 47777 y TCP 47779 reenviados; con CGNAT puede fallar.",col,"Entrar",()->{
                String v=ip.getText().toString().trim();
                if(v.isEmpty()){toast("Escribe la IP");return;}
                playNet(f,"guest",code.getText().toString().trim(),v,4,null,pass.getText().toString());
            });
    }
    android.net.wifi.WifiManager.MulticastLock mlock;
    void acquireMulticast(){
        try{ android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)
                getApplicationContext().getSystemService(WIFI_SERVICE);
            if(wm!=null){ mlock=wm.createMulticastLock("orange-arcade");
                mlock.setReferenceCounted(false); mlock.acquire(); }
        }catch(Exception ignored){}
    }
    EditText input(String hint){
        EditText e=new EditText(this); e.setHint(hint); e.setSingleLine(true);
        e.setMinHeight(dp(48)); e.setTextSize(15);
        e.setTextColor(Color.WHITE); e.setHintTextColor(MUTED);
        e.setBackground(round(surface(),dp(14),border())); e.setPadding(dp(14),dp(8),dp(14),dp(8));
        return e;
    }
    void dialog(String title,String msg,EditText e,String ok,Runnable run){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(CREAM);
            m.setPadding(0,0,0,dp(10)); col.addView(m); }
        if(e!=null)col.addView(e);
        dialogView(title,null,col,ok,run);
    }
    void dialogView(String title,String msg,View body,String ok,Runnable run){
        if(gateDialog!=null&&gateDialog.isShowing())return;
        if(gateClosing){ gateQueue(()->dialogView(title,msg,body,ok,run)); return; }
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final boolean[] acted={false};
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18),dp(18),dp(18),dp(18)); col.setBackground(grad(CARD,BG,dp(22)));
        TextView t=new TextView(this); t.setText(title); t.setTextColor(Color.WHITE);
        t.setTextSize(19); t.setTypeface(Typeface.DEFAULT_BOLD); col.addView(t);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(CREAM);
            m.setPadding(0,dp(10),0,dp(10)); col.addView(m); }
        if(body!=null)col.addView(body);
        Button b=new Button(this); b.setText(ok); b.setAllCaps(false);
        b.setTextColor(ORANGE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight(dp(48));
        b.setBackground(round(surfaceHi(),dp(14),border()));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.setMargins(0,dp(14),0,dp(6));
        b.setLayoutParams(lp); b.setOnClickListener(v->gateDismiss(d,acted,run)); col.addView(b);
        Button c=new Button(this); c.setText("Cancelar"); c.setAllCaps(false);
        c.setTextColor(CREAM); c.setTypeface(Typeface.DEFAULT_BOLD); c.setMinHeight(dp(48));
        c.setBackground(round(surface(),dp(14),border())); c.setOnClickListener(v->gateDismiss(d,acted,null)); col.addView(c);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        if(!gateTry(d))return;
        gateWatch(d,acted);
        d.show();
    }

    // ---------- 🌐 Carátulas online (solo al pedirlas) ----------
    void coverOnline(File f){
        EditText e=input("Nombre exacto (opcional)"); e.setText(base(f));
        dialog("🌐 Carátula online · "+base(f),
            "Solo ahora, con tu permiso, busco en libretro-thumbnails (MAME). "
            +"Si el set no aparece, escribe el título exacto del juego, ej. Metal Slug - Super Vehicle-001.",
            e,"Buscar y descargar",()->{
                String name=e.getText().toString().trim();
                toast("Buscando carátula…");
                new Thread(()->{
                    boolean ok=fetchCover(f,name);
                    runOnUiThread(()->{ toast(ok?"Carátula lista ✓"
                        :"No apareció. Prueba el título exacto o ponla manual 🖼"); refresh(); });
                }).start();
            });
    }
    boolean fetchCover(File f,String name){
        List<String> urls=new ArrayList<>();
        String[] systems={"MAME","MAME 2003-Plus"};
        String[] types={"Named_Boxarts","Named_Snaps","Named_Titles"};
        String[] names={name,base(f)};
        for(String nm:names) for(String sys:systems) for(String ty:types)
            urls.add("https://thumbnails.libretro.com/"+enc(sys)+"/"+ty+"/"+enc(nm)+".png");
        urls.add("https://www.arcadeitalia.net/media/mame.current/flyers/"+enc(base(f))+".png");
        urls.add("https://www.arcadeitalia.net/media/mame.current/snap/"+enc(base(f))+".png");
        for(String u:new LinkedHashSet<>(urls)){
            try{
                HttpURLConnection c=(HttpURLConnection)new URL(u).openConnection();
                c.setConnectTimeout(6000); c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent","OrangeArcade/"+versionName()+" (zakponeck)");
                if(c.getResponseCode()!=200)continue;
                Bitmap bmp;
                try(InputStream cin=c.getInputStream()){ bmp=decodeCover(cin); }
                if(bmp==null)continue;
                File dir=new File(getFilesDir(),"covers"); dir.mkdirs();
                writeCoverPng(new File(dir,base(f)+".png"),bmp);
                coverCache.remove(base(f));
                return true;
            }catch(Exception ignored){}
        }
        return false;
    }
    static String enc(String s){
        try{ return URLEncoder.encode(s,"UTF-8").replace("+","%20"); }
        catch(Exception e){ return s; }
    }
    void coverBulk(){
        List<File> missing=new ArrayList<>();
        for(File f:games) if(!new File(getFilesDir(),"covers/"+base(f)+".png").isFile())missing.add(f);
        if(missing.isEmpty()){ toast("Todos tus juegos ya tienen carátula ✓"); return; }
        sheet("🌐 Carátulas faltantes","Faltan "+missing.size()+" carátulas. "
            +"Las descargo ahora, una por una, de libretro-thumbnails. Nada se descarga solo.",
            new String[]{"Descargar "+missing.size()+" ahora"},w->{
                toast("Descargando carátulas…");
                new Thread(()->{ int ok=0;
                    for(File f:missing) if(fetchCover(f,base(f)))ok++;
                    final int n=ok;
                    runOnUiThread(()->{ toast("Carátulas: "+n+"/"+missing.size()+" ✓"); refresh(); });
                }).start();
            });
    }

    // ---------- 🏅 Hiscores locales ----------
    // Entradas manuales: nombre|puntaje|fecha en prefs scores_<juego>.
    // Archivos del núcleo: saves/<juego>.hi / .nv / .sav (según el juego).
    List<String[]> scoreList(String game){
        List<String[]> out=new ArrayList<>();
        String raw=prefs.getString("scores_"+game,"");
        if(!raw.isEmpty()) for(String line:raw.split("\n")){
            String[] p=line.split("\\|",3); if(p.length>=2)out.add(p); }
        out.sort((a,b)->Long.compare(parseLong(b[1]),parseLong(a[1])));
        return out;
    }
    static long parseLong(String s){ try{return Long.parseLong(s.trim());}catch(Exception e){return 0;} }
    void saveScores(String game,List<String[]> list){
        StringBuilder sb=new StringBuilder();
        for(String[] p:list){ if(sb.length()>0)sb.append("\n");
            sb.append(p[0]).append("|").append(p[1]).append("|").append(p.length>2?p[2]:""); }
        prefs.edit().putString("scores_"+game,sb.toString()).apply();
    }
    void hiscores(File f){
        if(f==null){
            if(games.isEmpty()){ toast("Importa primero tus ZIP"); return; }
            String[] names=new String[games.size()];
            for(int i=0;i<games.size();i++){
                File g=games.get(i);
                names[i]="🏅 "+base(g)+" · "+scoreList(base(g)).size()+" puntajes"
                    +(coreHiFile(g)!=null?" · hiscore del núcleo ✓":"");
            }
            sheet("🏅 Hiscores locales","Puntajes guardados en tu teléfono, por juego. "
                +"El hiscore automático del núcleo (.hi/.nv) se conserva en saves y entra en el respaldo.",
                names,w->hiscores(games.get(w)));
            return;
        }
        String game=base(f); List<String[]> list=scoreList(game);
        StringBuilder msg=new StringBuilder();
        if(list.isEmpty())msg.append("Sin puntajes registrados todavía.\n");
        for(int i=0;i<list.size();i++)
            msg.append(i+1).append(". ").append(list.get(i)[0]).append(" — ")
               .append(list.get(i)[1]).append(list.get(i).length>2&&!list.get(i)[2].isEmpty()
               ?" · "+list.get(i)[2]:"").append("\n");
        File hi=coreHiFile(f);
        msg.append("\nHiscore del núcleo: ").append(hi==null
            ?"este juego aún no genera .hi/.nv (importa hiscore.dat desde ☰ → Importar si tu set lo usa)"
            :hi.getName()+" · "+hi.length()+" bytes · "+new Date(hi.lastModified()));
        sheet("🏅 Hiscores · "+game,msg.toString(),new String[]{
            "＋ Registrar puntaje","📤 Exportar puntajes (CSV)",
            hi==null?"📥 Importar hiscore (.hi/.nv)":"📤 Exportar hiscore del núcleo",
            "📥 Importar hiscore (.hi/.nv)","🗑 Borrar un puntaje","🧹 Borrar todos los puntajes"},w->{
            if(w==0)addScore(f);
            else if(w==1)exportScores(f);
            else if(w==2&&hi!=null)exportFile(hi);
            else if(w==2||w==3){ hiTarget=f; pick(REQ_IMPORT_HI,false); }
            else if(w==4)deleteScore(f);
            else sheet("Borrar puntajes de "+game+"?","Solo la tabla local; el hiscore del núcleo se conserva.",
                new String[]{"Borrar todos"},x->{ saveScores(game,new ArrayList<>()); hiscores(f); });
        });
    }
    File coreHiFile(File f){
        for(String ext:new String[]{".hi",".nv"}){
            File h=new File(getFilesDir(),"saves/"+base(f)+ext);
            if(h.isFile())return h;
        }
        return null;
    }
    void addScore(File f){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText name=input("Nombre / iniciales"); col.addView(name);
        EditText score=input("Puntaje"); score.setInputType(InputType.TYPE_CLASS_NUMBER);
        col.addView(score);
        dialogView("＋ Puntaje · "+base(f),null,col,"Guardar",()->{
            String n=name.getText().toString().trim(), sc=score.getText().toString().trim();
            if(n.isEmpty()||sc.isEmpty()){toast("Nombre y puntaje");return;}
            List<String[]> list=scoreList(base(f));
            list.add(new String[]{n.replace("|"," "),sc,
                new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).format(new Date())});
            saveScores(base(f),list); hiscores(f);
        });
    }
    void deleteScore(File f){
        List<String[]> list=scoreList(base(f));
        if(list.isEmpty()){toast("Sin puntajes");return;}
        String[] names=new String[list.size()];
        for(int i=0;i<list.size();i++)names[i]=(i+1)+". "+list.get(i)[0]+" — "+list.get(i)[1];
        sheet("Borrar puntaje · "+base(f),null,names,w->{
            list.remove(w); saveScores(base(f),list); hiscores(f); });
    }
    void exportScores(File f){
        StringBuilder sb=new StringBuilder("juego,nombre,puntaje,fecha\n");
        for(String[] p:scoreList(base(f)))
            sb.append(base(f)).append(",").append(p[0].replace(","," ")).append(",")
              .append(p[1]).append(",").append(p.length>2?p[2]:"").append("\n");
        exportText=sb.toString();
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/csv"); i.putExtra(Intent.EXTRA_TITLE,"hiscores-"+base(f)+".csv");
        startActivityForResult(i,REQ_EXPORT);
    }
    void exportFile(File f){
        coverTarget=f; // se exporta como binario (ver onActivityResult .sav/.hi/.nv)
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream"); i.putExtra(Intent.EXTRA_TITLE,f.getName());
        startActivityForResult(i,REQ_EXPORT);
    }
    void importHi(Uri u) throws IOException {
        if(hiTarget==null)return;
        String name=displayName(u).toLowerCase(Locale.ROOT);
        String ext=name.endsWith(".nv")?".nv":".hi";
        File dir=new File(getFilesDir(),"saves"); dir.mkdirs();
        try(InputStream in=getContentResolver().openInputStream(u)){
            Seguro.copyAtomic(in,new File(dir,base(hiTarget)+ext),MAX_EXTRA); }
        hiTarget=null;
    }

    // ---------- 🏆 Torneos locales ----------
    // Formato prefs "tournaments": una línea por torneo, campos con URL-encode:
    // nombre|juego|jugadores(csv)|partidos|creado   partidos: ronda;ronda  match=a~b~ganador~pa~pb
    static String encF(String s){ try{return URLEncoder.encode(s,"UTF-8");}catch(Exception e){return s;} }
    static String decF(String s){ try{return URLDecoder.decode(s,"UTF-8");}catch(Exception e){return s;} }
    static class Tour{ String name,game,created; List<String> players=new ArrayList<>();
        List<List<String[]>> rounds=new ArrayList<>(); }
    List<Tour> tourList(){
        List<Tour> out=new ArrayList<>();
        String raw=prefs.getString("tournaments","");
        if(raw.isEmpty())return out;
        for(String line:raw.split("\n")){
            String[] p=line.split("\\|",-1); if(p.length<5)continue;
            Tour t=new Tour(); t.name=decF(p[0]); t.game=decF(p[1]); t.created=p[4];
            for(String pl:p[2].split(",")) if(!pl.isEmpty())t.players.add(decF(pl));
            if(!p[3].isEmpty()) for(String round:p[3].split(";")){
                List<String[]> ms=new ArrayList<>();
                for(String m:round.split(",")){ String[] f=m.split("~",-1);
                    if(f.length>=5)ms.add(new String[]{decF(f[0]),decF(f[1]),decF(f[2]),f[3],f[4]}); }
                t.rounds.add(ms);
            }
            out.add(t);
        }
        return out;
    }
    void saveTours(List<Tour> list){
        StringBuilder sb=new StringBuilder();
        for(Tour t:list){
            if(sb.length()>0)sb.append("\n");
            sb.append(encF(t.name)).append("|").append(encF(t.game)).append("|");
            for(int i=0;i<t.players.size();i++){ if(i>0)sb.append(","); sb.append(encF(t.players.get(i))); }
            sb.append("|");
            for(int r=0;r<t.rounds.size();r++){ if(r>0)sb.append(";");
                List<String[]> ms=t.rounds.get(r);
                for(int i=0;i<ms.size();i++){ if(i>0)sb.append(",");
                    String[] m=ms.get(i);
                    sb.append(encF(m[0])).append("~").append(encF(m[1])).append("~")
                      .append(encF(m[2])).append("~").append(m[3]).append("~").append(m[4]); } }
            sb.append("|").append(t.created);
        }
        prefs.edit().putString("tournaments",sb.toString()).apply();
    }
    void tournaments(File f){
        List<Tour> list=tourList();
        String[] items=new String[list.size()+1];
        items[0]="＋ Nuevo torneo"+(f==null?"":" · "+base(f));
        for(int i=0;i<list.size();i++){ Tour t=list.get(i);
            String champ=champion(t);
            items[i+1]="🏆 "+t.name+" · "+t.game+" · "+t.players.size()+" jugadores"
                +(champ!=null?" · campeón: "+champ:" · en curso"); }
        sheet("🏆 Torneos locales","Bracket de eliminación simple en tu teléfono: "
            +"creas, juegan (solo o multijugador WiFi), anotas puntajes y avanza el ganador.",
            items,w->{ if(w==0){ if(f!=null)newTour(f); else pickGame(g->newTour(g)); }
                       else openTour(list,w-1); });
    }
    void newTour(File f){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText name=input("Nombre del torneo"); col.addView(name);
        EditText players=input("Jugadores separados por coma (2-16)"); col.addView(players);
        dialogView("🏆 Nuevo torneo · "+base(f),
            "Ej. Brandon, Anufa, PIZTO, Bagtur. Si no es potencia de 2, algunos pasan directo (bye).",
            col,"Crear bracket",()->{
                List<String> ps=new ArrayList<>();
                for(String s:players.getText().toString().split(","))
                    if(!s.trim().isEmpty())ps.add(s.trim());
                if(ps.size()<2||ps.size()>16){toast("Entre 2 y 16 jugadores");return;}
                Tour t=new Tour();
                t.name=name.getText().toString().trim().isEmpty()?"Torneo "+base(f):name.getText().toString().trim();
                t.game=base(f); t.players=ps;
                t.created=new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).format(new Date());
                int size=1; while(size<ps.size())size*=2;
                List<String[]> round=new ArrayList<>();
                for(int i=0;i<size/2;i++){
                    String a=i<ps.size()?ps.get(i):"";
                    String b=size-1-i<ps.size()?ps.get(size-1-i):"";
                    String winner=a.isEmpty()?b:(b.isEmpty()?a:"");
                    round.add(new String[]{a,b,winner,"",""});
                }
                t.rounds.add(round); advance(t);
                List<Tour> list=tourList(); list.add(0,t); saveTours(list);
                openTour(list,0);
            });
    }
    void advance(Tour t){
        // genera la siguiente ronda cuando la última está completa
        while(true){
            List<String[]> last=t.rounds.get(t.rounds.size()-1);
            if(last.size()<=1)return;
            for(String[] m:last) if(m[2].isEmpty())return;
            List<String[]> next=new ArrayList<>();
            for(int i=0;i<last.size();i+=2)
                next.add(new String[]{last.get(i)[2],last.get(i+1)[2],"","",""});
            t.rounds.add(next);
        }
    }
    String champion(Tour t){
        if(t.rounds.isEmpty())return null;
        List<String[]> last=t.rounds.get(t.rounds.size()-1);
        if(last.size()==1&&!last.get(0)[2].isEmpty())return last.get(0)[2];
        return null;
    }
    void openTour(List<Tour> list,int idx){
        Tour t=list.get(idx);
        StringBuilder msg=new StringBuilder();
        String[] roundNames={"Ronda","Semifinal","Final"};
        for(int r=0;r<t.rounds.size();r++){
            List<String[]> ms=t.rounds.get(r);
            msg.append("\n— ").append(ms.size()==1?"🏆 Final":ms.size()==2?"Semifinales"
                :"Ronda "+(r+1)).append(" —\n");
            for(String[] m:ms)
                msg.append(m[0].isEmpty()?"(bye)":m[0]).append(" vs ")
                   .append(m[1].isEmpty()?"(bye)":m[1])
                   .append(m[3].isEmpty()?"":"  ["+m[3]+"-"+m[4]+"]")
                   .append(m[2].isEmpty()?"":"  → "+m[2]).append("\n");
        }
        String champ=champion(t);
        if(champ!=null)msg.append("\n👑 CAMPEÓN: ").append(champ).append("\n");
        // tabla de posiciones: victorias y puntos anotados
        Map<String,int[]> table=new LinkedHashMap<>();
        for(String pl:t.players)table.put(pl,new int[2]);
        for(List<String[]> ms:t.rounds) for(String[] m:ms){
            if(!m[2].isEmpty()&&table.containsKey(m[2]))table.get(m[2])[0]++;
            if(table.containsKey(m[0]))table.get(m[0])[1]+=(int)parseLong(m[3]);
            if(table.containsKey(m[1]))table.get(m[1])[1]+=(int)parseLong(m[4]);
        }
        List<Map.Entry<String,int[]>> sorted=new ArrayList<>(table.entrySet());
        sorted.sort((a,b)->b.getValue()[0]!=a.getValue()[0]
            ?b.getValue()[0]-a.getValue()[0]:b.getValue()[1]-a.getValue()[1]);
        msg.append("\n📊 Posiciones (victorias · puntos):\n");
        for(Map.Entry<String,int[]> e:sorted)
            msg.append("· ").append(e.getKey()).append(" — ").append(e.getValue()[0])
               .append("V · ").append(e.getValue()[1]).append(" pts\n");
        // partidos pendientes como botones
        List<int[]> pending=new ArrayList<>(); List<String> labels=new ArrayList<>();
        for(int r=0;r<t.rounds.size();r++) for(int i=0;i<t.rounds.get(r).size();i++){
            String[] m=t.rounds.get(r).get(i);
            if(m[2].isEmpty()&&!m[0].isEmpty()&&!m[1].isEmpty()){
                pending.add(new int[]{r,i}); labels.add("⚔ "+m[0]+" vs "+m[1]+" · anotar resultado");
            }
        }
        labels.add("▶ Jugar "+t.game); labels.add("👥 Jugar multijugador WiFi");
        labels.add("📤 Exportar torneo (texto)"); labels.add("🗑 Borrar torneo");
        sheet("🏆 "+t.name+" · "+t.game,msg.toString(),
            labels.toArray(new String[0]),w->{
                if(w<pending.size()) tourResult(list,idx,pending.get(w)[0],pending.get(w)[1]);
                else if(w==pending.size()){ File g=findGame(t.game+".zip");
                    if(g!=null)play(g); else toast("No encuentro "+t.game+".zip"); }
                else if(w==pending.size()+1){ File g=findGame(t.game+".zip");
                    if(g!=null)multiMenu(g); else toast("No encuentro "+t.game+".zip"); }
                else if(w==pending.size()+2){
                    exportText="🏆 "+t.name+" · "+t.game+" · "+t.created+"\n"+msg;
                    Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TITLE,"torneo-"+t.game+".txt");
                    startActivityForResult(i,REQ_EXPORT);
                } else sheet("Borrar torneo "+t.name+"?",null,new String[]{"Borrar"},
                    x->{ list.remove(idx); saveTours(list); tournaments(null); });
            });
    }
    void tourResult(List<Tour> list,int idx,int r,int i){
        Tour t=list.get(idx); String[] m=t.rounds.get(r).get(i);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText pa=input("Puntaje de "+m[0]); pa.setInputType(InputType.TYPE_CLASS_NUMBER); col.addView(pa);
        EditText pb=input("Puntaje de "+m[1]); pb.setInputType(InputType.TYPE_CLASS_NUMBER); col.addView(pb);
        dialogView("⚔ "+m[0]+" vs "+m[1],"Gana el puntaje mayor. Si empatan, eliges ganador después.",
            col,"Guardar resultado",()->{
                long a=parseLong(pa.getText().toString()), b=parseLong(pb.getText().toString());
                m[3]=String.valueOf(a); m[4]=String.valueOf(b);
                if(a==b){
                    sheet("Empate "+a+"-"+b+" · ¿quién avanza?",null,
                        new String[]{m[0],m[1]},w->{ m[2]=w==0?m[0]:m[1];
                            advance(t); saveTours(list); openTour(list,idx); });
                    return;
                }
                m[2]=a>b?m[0]:m[1]; advance(t); saveTours(list); openTour(list,idx);
            });
    }

    // Al volver de un juego: tiempo/estados al día sin perder scroll (adapter reciclado);
    // se salta el primer onResume tras onCreate para no escanear dos veces.
    long lastBack=0; int keymapCapture=-1;
    @Override public boolean onKeyDown(int code,KeyEvent ev){
        if(keymapCapture>=0){
            prefs.edit().putInt("keymap_"+code,keymapCapture).apply();
            toast("🎮 Mando mapeado: tecla "+code+" → botón arcade "+keymapCapture);
            keymapCapture=-1;return true;
        }
        if(code==KeyEvent.KEYCODE_BUTTON_L1){list.setSelection(Math.max(0,list.getFirstVisiblePosition()-12));return true;}
        if(code==KeyEvent.KEYCODE_BUTTON_R1){list.setSelection(Math.min(Math.max(0,shown.size()-1),list.getFirstVisiblePosition()+12));return true;}
        if(code==KeyEvent.KEYCODE_BUTTON_Y){search.requestFocus();return true;}
        if(code==KeyEvent.KEYCODE_BUTTON_X){libraryFilters();return true;}
        return super.onKeyDown(code,ev);
    }
    @Override protected void onResume(){ super.onResume();
        updateContinue();
        if(list!=null&&created)refreshAsync(); created=true; }
}
