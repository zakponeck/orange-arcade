package com.zakponeck.orangearcade;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.media.*;
import android.hardware.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.util.*;

public class EmulatorActivity extends Activity {
    File rom; boolean snes, running, editMode, muted, smooth=true;
    double speed=1; long startedAt;
    GameView view; FrameLayout root; SharedPreferences prefs;
    final Map<String,PadView> pad=new LinkedHashMap<>();
    final Deque<byte[]> rewind=new ArrayDeque<>();
    int frameCount; AudioTrack audio; Thread gameThread, audioThread;
    NetPlay net; String netMode, netCode, netIp, netRoom, netPass; int localPort=0, localMask=0; final int[] remoteMaskState=new int[4]; int netPlayers=4;
    volatile byte[] pendingState; TextView netStatus; int shader=0; int[] skinC;
    int insetL,insetT,insetR,insetB;
    int controlMode=0,tate=0,overlay=0; String coreName="mame";
    boolean spectator=false; int heldMask=0, frameskip=0, netDelay=2;
    volatile boolean paused=false, activityPaused=false; int dialogPause=0; long lastFpsToast=0;
    int touchPort=0; double burstRestore=1; boolean macroRecording=false,macroPlaying=false;
    long macroStart=0; final StringBuilder macroBuf=new StringBuilder(); long lastBack=0;
    final java.util.Set<Integer> autofire=new java.util.HashSet<>();
    int autofireRate=6; float analogSens=1f; long fpsStart=0; int fpsFrames=0;
    boolean compatOkSaved=false; int clipSeconds=10;
    final java.util.List<Bitmap> gifFrames=new ArrayList<>(); boolean gifRecording=false;
    static final String[] MODE_NAMES={"🎮 Normal","🔫 Lightgun (toca la pantalla)","🏎 Volante (arrastra/inclina)",
        "🖲 Trackball (arrastra)","🎛 Spinner (arrastra horizontal)","🕹 Analógico (arrastra)"};
    static final String[] PRESET_NAMES={"🎮 Normal 6 botones","🥊 Pelea 6 botones","🕹 Doble palanca","🖲 Trackball/Spinner","🎮 Analógico"};
    static final String[] TATE_NAMES={"📺 Normal","📺 Tate 90°","📺 Tate 270°"};
    static final String[] OVERLAY_NAMES={"🖼 Sin overlay","🖼 Overlay neón","🖼 Overlay madera","🖼 Overlay carbono","🖼 Artwork importado (marco)","🖼 Marco neón doble","🖼 Marco carbono con tornillos"};
    Bitmap artworkBmp; Extra.Mp4 mp4; long mp4Until=0; File mp4File;
    float gunX=.5f,gunY=.5f; boolean gunDown=false; int wheelX=0;
    SensorManager sensors; SensorEventListener tilt;
    // Rollback: delay de entrada + predicción + anillo de estados
    volatile int netFrame=0; final Map<Integer,Integer> localHist=new HashMap<>(),remoteHist=new HashMap<>(),appliedRemote=new HashMap<>();
    final TreeMap<Integer,byte[]> stateRing=new TreeMap<>();
    volatile int rollbackTo=-1; final int[] lastRemoteMask=new int[4];
    final Map<Integer,Integer> padPorts=new HashMap<>();
    LinearLayout editBar; Button editHideBtn;
    final Handler uiHandler=new Handler(Looper.getMainLooper());
    // Puerta única de menús/diálogos (v1.6.5), igual que en la biblioteca:
    // doble toque en ☰ no apila menús, la acción se encadena tras el
    // cierre y el juego no se despausa entre un menú y el siguiente.
    Dialog gateDialog; boolean gateClosing; Runnable gatePending; boolean loadFailed;
    void gateRelease(){
        gateClosing=false;
        Runnable r=gatePending; gatePending=null;
        if(r!=null)r.run();
        if(dialogPause==0&&!editMode&&!activityPaused&&running)setPaused(false);
    }
    void gateDismiss(Dialog d,boolean[] acted,Runnable after){
        if(acted[0])return; acted[0]=true; gateClosing=true;
        if(gateDialog==d)gateDialog=null;
        d.dismiss();
        uiHandler.postDelayed(()->{ gateClosing=false;
            if(after!=null)after.run();
            Runnable r=gatePending; gatePending=null;
            if(r!=null)r.run();
            if(dialogPause==0&&!editMode&&!activityPaused&&running)setPaused(false);
        },170);
    }
    /** Muestra un diálogo propio (chat, puntaje, cheats, editar) por la
        misma puerta: si ya hay uno abierto o cerrándose, no se apila. */
    boolean gateShow(Dialog d){
        if(gateDialog!=null&&gateDialog.isShowing())return false;
        if(gateClosing)return false;
        gateDialog=d;
        final boolean[] acted={false};
        dialogPause++; setPaused(true); clearInputs();
        d.setOnDismissListener(x->{
            dialogPause=Math.max(0,dialogPause-1);
            if(gateDialog==d)gateDialog=null;
            if(!acted[0]){ acted[0]=true; gateClosing=true;
                uiHandler.postDelayed(this::gateRelease,170); }
        });
        d.show();
        return true;
    }
    Runnable pendingHide; float editDownX,editDownY; long editDownAt; boolean editMoved;
    static final Object LOCK=new Object();

    // kind: 0=círculo, 1=pastilla, 2=d-pad (una sola cruz), 3=círculo pequeño
    static class Def{String name;int id,kind,color;float x,y,w,h;
        Def(String n,int i,float x,float y,float w,float h,int kind,int color){
            name=n;id=i;this.x=x;this.y=y;this.w=w;this.h=h;this.kind=kind;this.color=color;}}
    static final int ORANGE=0xFFFF7A1A, RED=0xFFFF4B3E, YELLOW=0xFFFFC21A,
        BLUE=0xFF3E9BFF, GREEN=0xFF37C978, GREY=0xFFB8BDC7;
    int preset(){return ArcadePlus.clampIndex(prefs.getInt("preset_"+MainActivity.base(rom),0),PRESET_NAMES.length);}
    List<Def> defs(){
        int pr=preset();
        boolean land=getResources().getConfiguration().orientation
            ==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        List<Def> d=new ArrayList<>(Arrays.asList(
            new Def("D-PAD",-3,.145f,.72f,142,142,2,ORANGE),
            new Def("B",Native.B,snes?.74f:.73f,.81f,68,68,0,snes?YELLOW:RED),
            new Def("A",Native.A,.885f,.665f,68,68,0,RED),
            new Def("COIN",Native.SELECT,.40f,.915f,108,54,1,YELLOW),
            new Def("START",Native.START,.60f,.915f,108,54,1,GREEN),
            new Def("☰",-1,.94f,.075f,52,52,3,ORANGE),
            new Def("↶",-2,.06f,.075f,52,52,3,ORANGE),
            new Def("P1/P2",-6,.20f,.075f,72,52,1,BLUE),
            new Def("BURST",-5,.80f,.075f,86,52,1,YELLOW)));
        if(snes){ d.add(new Def("Y",Native.Y,.595f,.665f,60,60,0,GREEN));
                  d.add(new Def("X",Native.X,.74f,.52f,60,60,0,BLUE));
                  d.add(new Def("L",Native.L,.085f,.30f,84,48,1,GREY));
                  d.add(new Def("R",Native.R,.915f,.30f,84,48,1,GREY)); }
        if(!land){ // vertical: la fila superior y COIN/START se solapaban
            // en pantallas estrechas con las fracciones de horizontal
            for(Def x:d){
                if(x.name.equals("↶"))x.x=.075f;
                else if(x.name.equals("P1/P2"))x.x=.245f;
                else if(x.name.equals("BURST"))x.x=.665f;
                else if(x.name.equals("☰"))x.x=.925f;
                else if(x.name.equals("D-PAD")){x.x=.175f;x.y=.735f;x.w=132;x.h=132;}
                else if(x.name.equals("COIN")){x.x=.355f;x.y=.925f;}
                else if(x.name.equals("START")){x.x=.645f;x.y=.925f;}
                else if(x.name.equals("L")){x.x=.105f;x.y=.335f;}
                else if(x.name.equals("R")){x.x=.895f;x.y=.335f;}
            }
        }
        if(pr==1){ // pelea: dos filas de 3 a la derecha
            float[][] pos={{.66f,.62f},{.79f,.62f},{.92f,.62f},{.66f,.78f},{.79f,.78f},{.92f,.78f}};
            String[] names={"Y","X","R","B","A","L"};
            for(int i=0;i<names.length;i++)for(Def x:d)if(x.name.equals(names[i])){x.x=pos[i][0];x.y=pos[i][1];x.w=58;x.h=58;}
        }else if(pr==2){
            d.add(new Def("R-STICK",-4,.855f,.72f,142,142,2,BLUE));
            for(Def x:d)if(x.name.equals("B")||x.name.equals("A")||x.name.equals("X")||x.name.equals("Y")){x.x=.5f;x.y=.82f;x.w=44;x.h=44;}
        }
        return d;
    }
    // v11: posiciones nuevas; se descartan las del diseño cuadrado anterior
    boolean perfilPorJuego(){ return "juego".equals(prefs.getString("pad_profile_"+MainActivity.base(rom),"global")); }
    String keyGlobal(){ return "v11_"+(snes?"snes_":"nes_")+(getResources().getConfiguration().orientation); }
    String key(){ return perfilPorJuego()
        ? "v11_"+MainActivity.base(rom)+"_"+(getResources().getConfiguration().orientation)
        : keyGlobal(); }
    void togglePerfil(){
        boolean aJuego=!perfilPorJuego();
        if(aJuego){ // parte de tus posiciones globales actuales, luego cada juego manda
            SharedPreferences.Editor e=prefs.edit();
            String g=keyGlobal(), j="v11_"+MainActivity.base(rom)+"_"+(getResources().getConfiguration().orientation);
            for(Map.Entry<String,?> en:prefs.getAll().entrySet())
                if(en.getKey().startsWith(g+"_")&&en.getValue() instanceof Float)
                    e.putFloat(j+en.getKey().substring(g.length()),(Float)en.getValue());
                else if(en.getKey().startsWith(g+"_h_")&&en.getValue() instanceof Boolean)
                    e.putBoolean(j+en.getKey().substring(g.length()),(Boolean)en.getValue());
            e.apply();
        }
        prefs.edit().putString("pad_profile_"+MainActivity.base(rom),aJuego?"juego":"global").apply();
        buildPad(); root.post(this::layoutPad);
        toast(aJuego?"🎮 Perfil de controles: solo este juego (edítalos en ☰ → Editar controles)"
                    :"🎮 Perfil de controles: global para todos");
    }
    // Ocultar/mostrar botón por botón (v1.6.4): se guarda en el mismo ámbito
    // que posiciones/tamaños (key(): solo este juego si el perfil por juego
    // está activo, si no global por botones+orientación). El ☰ nunca se
    // oculta: es la única puerta al menú para poder mostrar los demás.
    boolean isHidden(Def d){ return PadHidden.hideable(d.id)
        &&prefs.getBoolean(PadHidden.prefKey(key(),d.name),false); }
    void setHidden(Def d,boolean h){ if(!PadHidden.hideable(d.id))return;
        prefs.edit().putBoolean(PadHidden.prefKey(key(),d.name),h).apply(); }
    String padLabel(Def d){
        if(d.name.equals("D-PAD"))return "D-PAD (direcciones)";
        if(d.name.equals("R-STICK"))return "Palanca derecha (disparo)";
        if(d.id==-2)return "↶ Rewind";
        if(d.id==-6)return "P1/P2 (jugador táctil)";
        if(d.id==-5)return "BURST (4x al mantener)";
        if(d.name.equals("COIN"))return "COIN (moneda)";
        if(d.name.equals("START"))return "START (empezar)";
        if(d.name.equals("L"))return "L (botón 5)";
        if(d.name.equals("R"))return "R (botón 6)";
        return "Botón "+d.name;
    }
    String padScopeLabel(){
        boolean land=getResources().getConfiguration().orientation
            ==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        return (perfilPorJuego()?"solo este juego":"global, todos los juegos")
            +" · "+(land?"horizontal":"vertical");
    }
    int hiddenCount(){ int n=0; for(Def d:defs())if(isHidden(d))n++; return n; }
    int hideableCount(){ int n=0; for(Def d:defs())if(PadHidden.hideable(d.id))n++; return n; }
    float dp(float v){ return v*getResources().getDisplayMetrics().density; }
    /** Entrada local: va a mi puerto (P1 anfitrión / P2 invitado) y a la red. */
    void input(int id,boolean pressed){
        if(spectator)return;
        if(pressed)heldMask|=(1<<id); else heldMask&=~(1<<id);
        if(pressed&&id==Native.SELECT&&prefs.getBoolean("vib_coin",false))vibrate();
        if(macroRecording){
            long now=System.currentTimeMillis();
            int delay=(int)Math.min(600,Math.max(0,(now-macroStart)*60/1000));
            macroStart=now;
            if(macroBuf.length()>0)macroBuf.append(';');
            macroBuf.append(heldMask).append(':').append(delay);
        }
        applyLocalMask();
    }
    void applyLocalMask(){
        int mask=heldMask;
        if(!autofire.isEmpty()){
            boolean phase=(frameCount/Math.max(1,autofireRate))%2==0;
            for(int id:autofire)if((heldMask&(1<<id))!=0){
                if(phase)mask|=(1<<id);else mask&=~(1<<id);
            }
        }
        if(mask!=localMask){
            for(int id=0;id<12;id++)if(((mask^localMask)&(1<<id))!=0)
                Native.setButtonPort(net==null?touchPort:localPort,id,(mask&(1<<id))!=0);
            localMask=mask;
        }
    }
    void applyRemoteMask(int player,int mask){
        if(player<0||player>3||player==localPort)return;
        for(int id=0;id<12;id++){
            boolean now=(mask&(1<<id))!=0, was=(remoteMaskState[player]&(1<<id))!=0;
            if(now!=was)Native.setButtonPort(player,id,now);
        }
        remoteMaskState[player]=mask; lastRemoteMask[player]=mask;
    }
    /** Suelta TODAS las entradas locales: sin esto COIN/START (y demás) se
        quedan pegados al abrir menú, rotar, cambiar P1/P2 o salir de la app,
        porque la vista que recibió el toque ya no recibe el ACTION_UP. */
    void clearInputs(){
        heldMask=0; localMask=0; gunDown=false;
        if(speed==4&&burstRestore!=4)speed=burstRestore; // Burst no se queda pegado al abrir menú/salir
        for(PadView pv:pad.values()){ pv.pressed=false; pv.activePointer=-1;
            java.util.Arrays.fill(pv.dirs,false); pv.invalidate(); }
        for(int port=0;port<4;port++){
            for(int id=0;id<16;id++)Native.setButtonPort(port,id,false);
            Native.setLightgun(port,0,0,false);
        }
        // las máscaras remotas se reenvían solas y se reaplican; no tocarlas
        java.util.Arrays.fill(remoteMaskState,0);
    }
    void setPaused(boolean p){
        if(net!=null&&p){ clearInputs(); return; } // en sala no se pausa el núcleo
        paused=p;
        if(p){ clearInputs();
            if(audio!=null)try{audio.pause();audio.flush();}catch(Exception ignored){}
        }else{
            fpsStart=0; fpsFrames=0;
            if(audio!=null&&running)try{audio.play();}catch(Exception ignored){}
        }
    }
    void assignedNetPlayer(int player){
        if(player==localPort)return;
        for(int id=0;id<16;id++)Native.setButtonPort(localPort,id,false);
        localPort=player;
        Native.setControllerDevice(localPort,deviceForMode());
        for(int id=0;id<12;id++)Native.setButtonPort(localPort,id,(localMask&(1<<id))!=0);
        runOnUiThread(()->toast("👥 Eres P"+(player+1)+" en esta sala"));
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b); prefs=getSharedPreferences("orange",MODE_PRIVATE);
        String romPath=getIntent().getStringExtra("rom");
        rom=new File(romPath==null?"":romPath); snes=getIntent().getBooleanExtra("snes",false);
        netMode=getIntent().getStringExtra("net_mode"); netCode=getIntent().getStringExtra("net_code");
        netIp=getIntent().getStringExtra("net_ip"); netPlayers=getIntent().getIntExtra("net_players",4);
        netRoom=getIntent().getStringExtra("net_room"); netPass=getIntent().getStringExtra("net_pass");
        spectator=getIntent().getBooleanExtra("spectator",false);
        localPort=spectator?9:("guest".equals(netMode)?1:0);
        netDelay=ArcadePlus.clampDelay(prefs.getInt("net_delay",2));
        analogSens=prefs.getFloat("control_sens",1f); if(!(analogSens>0.2f&&analogSens<3f))analogSens=1f;
        autofireRate=Math.max(2,Math.min(15,prefs.getInt("autofire_rate",6)));
        for(String x:prefs.getString("autofire_"+MainActivity.base(rom),"").split(","))
            try{if(!x.isEmpty())autofire.add(Integer.parseInt(x));}catch(Exception ignored){}
        applyPerfProfile();
        int orient=prefs.getInt("orient_"+MainActivity.base(rom),0);
        if(orient==1)setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        else if(orient==2)setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        coreName=getIntent().getStringExtra("core"); if(coreName==null)coreName="mame";
        String mode=prefs.getString("mode_"+MainActivity.base(rom),"0,0,0");
        try{ String[] mp=mode.split(","); controlMode=ArcadePlus.clampIndex(Integer.parseInt(mp[0]),MODE_NAMES.length);
            tate=ArcadePlus.clampIndex(Integer.parseInt(mp[1]),TATE_NAMES.length);
            overlay=ArcadePlus.clampIndex(Integer.parseInt(mp[2]),OVERLAY_NAMES.length); }catch(Exception ignored){}
        artworkBmp=Extra.artwork(getFilesDir(),MainActivity.base(rom));
        shader=ArcadePlus.clampIndex(prefs.getInt("shader",0),Cabinet.SHADER_NAMES.length); skinC=Cabinet.skin(prefs.getInt("skin",0));
        smooth=shader!=4;
        root=new FrameLayout(this); root.setBackgroundColor(skinC[0]); root.setKeepScreenOn(true);
        // Insets: notch y navegación no tapan controles ni la píldora de red
        root.setOnApplyWindowInsetsListener((v,ins)->{
            insetL=ins.getSystemWindowInsetLeft(); insetT=ins.getSystemWindowInsetTop();
            insetR=ins.getSystemWindowInsetRight(); insetB=ins.getSystemWindowInsetBottom();
            if(netStatus!=null){ FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)netStatus.getLayoutParams();
                lp.topMargin=insetT+(int)dp(10); netStatus.setLayoutParams(lp); }
            if(editBar!=null){ FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)editBar.getLayoutParams();
                lp.topMargin=insetT+(int)dp(8); lp.leftMargin=insetL; lp.rightMargin=insetR;
                editBar.setLayoutParams(lp); }
            layoutPad(); if(view!=null)view.invalidate(); return ins; });
        view=new GameView(this); root.addView(view,new FrameLayout.LayoutParams(-1,-1));
        netStatus=new TextView(this); netStatus.setTextColor(Color.WHITE); netStatus.setTextSize(13);
        netStatus.setTypeface(Typeface.DEFAULT_BOLD); netStatus.setPadding((int)dp(14),(int)dp(6),(int)dp(14),(int)dp(6));
        GradientDrawable pill=new GradientDrawable(); pill.setColor(Color.argb(170,10,10,14));
        pill.setCornerRadius(dp(20)); pill.setStroke(2,skinC[2]); netStatus.setBackground(pill);
        netStatus.setVisibility(netMode==null?View.GONE:View.VISIBLE);
        FrameLayout.LayoutParams nlp=new FrameLayout.LayoutParams(-2,-2);
        nlp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL; nlp.topMargin=(int)dp(10);
        root.addView(netStatus,nlp);
        setContentView(root); root.requestApplyInsets();
        buildPad();
        if(romPath==null||!rom.isFile()||!loadCore()){
            loadFailed=true;
            // Sin pantalla negra ni cierre mudo: se explica y se sale tocando.
            String miss=RomCheck.missingFor(rom,new File(getFilesDir(),"roms"));
            sheet("⚠ No se pudo abrir "+MainActivity.base(rom),
                "El núcleo ("+("fbneo".equals(coreName)?"FBNeo":"MAME 2003-Plus")
                +") no abrió este ZIP. Revisa:\n"
                +"• Que el ZIP sea el set correcto y no esté corrupto (☰ de la biblioteca → Verificar ROMset).\n"
                +(miss!=null?"• Falta "+miss+".zip (BIOS/set padre) junto a los juegos: impórtalo tú, la app no incluye ni descarga BIOS.\n"
                           :"• Si es Neo Geo u otro sistema con BIOS (ej. neogeo.zip), impórtala junto a los juegos: no viene en la app.\n")
                +"• Prueba el otro núcleo en el menú del juego (🧠 Núcleo) si tu teléfono lo trae.",
                new String[]{"Salir a la biblioteca"},w->finish());
            return;
        }
        startedAt=System.currentTimeMillis(); running=true;
        startAudio(); startGame(); startNet(); autoContinuar();
        sensors=(SensorManager)getSystemService(SENSOR_SERVICE);
        if(sensors!=null){ Sensor acc=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            tilt=new SensorEventListener(){
                public void onSensorChanged(SensorEvent e){
                    if(controlMode!=2)return;
                    wheelX=Math.max(-32767,Math.min(32767,(int)(-e.values[0]*5200*analogSens)));
                    Native.setAnalog(localPort,0,wheelX,0);
                }
                public void onAccuracyChanged(Sensor s,int a){}
            };
            if(acc!=null)sensors.registerListener(tilt,acc,SensorManager.SENSOR_DELAY_GAME);
        }
    }
    int deviceForMode(){
        return controlMode==1?Native.DEV_LIGHTGUN:
            controlMode==3?Native.DEV_MOUSE:
            controlMode>=2?Native.DEV_ANALOG:Native.DEV_JOYPAD;
    }
    void applyPerfProfile(){
        String[] p=prefs.getString("perf_"+MainActivity.base(rom),"auto,auto,1").split(",");
        if(p.length>=3){
            try{frameskip=p[0].equals("auto")?0:Math.max(0,Math.min(3,Integer.parseInt(p[0])));}catch(Exception ignored){}
            if(!p[1].equals("auto"))try{shader=ArcadePlus.clampIndex(Integer.parseInt(p[1]),Cabinet.SHADER_NAMES.length);}catch(Exception ignored){}
            try{speed=Double.parseDouble(p[2]); if(!(speed>=0.25&&speed<=4))speed=1;}catch(Exception ignored){}
        }
    }
    void compatBump(boolean start,boolean ok,boolean crash,double fps){
        String key="compat_"+MainActivity.base(rom)+"_"+coreName;
        int[] x=ArcadePlus.compat(prefs.getString(key,""));
        if(start)x[0]++; if(ok)x[1]++; if(crash)x[2]++;
        if(fps>0){x[3]+=Math.round(fps);x[4]++;}
        prefs.edit().putString(key,ArcadePlus.compatCsv(x)).apply();
    }
    void startNet(){
        if(netMode==null)return;
        net=new NetPlay(new NetPlay.Host(){
            public int localMask(){ return localMask; }
            public void remoteMask(int player,int mask){ applyRemoteMask(player,mask); }
            public void assignedPlayer(int player){ assignedNetPlayer(player); }
            public byte[] snapshot(){ synchronized(LOCK){ return Native.serialize(); } }
            public void applySnapshot(byte[] state){ pendingState=state; }
            public int localFrame(){ return netFrame; }
            public int localMaskAt(int f){ Integer m=localHist.get(f-netDelay); return m==null?localMask:m; }
            public void remoteFrameInput(int player,int f,int mask){
                int key=f*4+player;
                remoteHist.put(key,mask);
                Integer applied=appliedRemote.get(key);
                if(applied!=null&&applied!=mask&&f<netFrame&&netFrame-f<=60) rollbackTo=f;
            }
            public int snapshotFrame(){ return netFrame; }
            public void applySnapshotFrame(byte[] state,int f){ pendingState=state; netFrame=f;
                synchronized(stateRing){ stateRing.clear(); } }
            public void status(String text){ runOnUiThread(()->{
                netStatus.setText(text); netStatus.setVisibility(View.VISIBLE); }); }
            public void chat(int player,String text){ runOnUiThread(()->
                toast("💬 "+(player==9?"Espectador":"P"+(player+1))+": "+text)); }
        },"host".equals(netMode),netCode,rom.getName(),netPlayers);
        net.setRoom(netRoom,netPass); net.setSpectator(spectator); net.setInputDelay(netDelay);
        if("host".equals(netMode))net.startHost(); else net.startGuest(netIp);
        netStatus.setText(net.statusLine());
        // refresca ping/estado en la píldora
        new Thread(()->{ while(running&&net!=null){ try{Thread.sleep(2000);}catch(Exception ignored){}
            if(net!=null)runOnUiThread(()->netStatus.setText(net.statusLine())); } }).start();
    }
    boolean loadCore(){
        File sys=new File(getFilesDir(),"roms"); sys.mkdirs();
        File cheat=new File(getFilesDir(),"system/cheat.dat");
        if(cheat.isFile()) try{ copyIfChanged(cheat,new File(sys,"cheat.dat"));
            File sub=new File(sys,"mame2003-plus"); sub.mkdirs();
            copyIfChanged(cheat,new File(sub,"cheat.dat"));
        }catch(Exception ignored){}
        // samples/artwork importados: copiar a donde el núcleo los busca
        try{ for(String d:new String[]{"samples","artwork"}){
            File src=new File(getFilesDir(),"system/"+d), dst=new File(sys,d); dst.mkdirs();
            File[] fs=src.listFiles(); if(fs!=null) for(File f:fs) if(f.isFile())
                copyIfChanged(f,new File(dst,f.getName()));
            File sub=new File(sys,"mame2003-plus/"+d); sub.mkdirs();
            if(fs!=null) for(File f:fs) if(f.isFile())
                copyIfChanged(f,new File(sub,f.getName()));
        } }catch(Exception ignored){}
        File save=new File(getFilesDir(),"saves"); save.mkdirs();
        String lib=getApplicationInfo().nativeLibraryDir+"/libmame.so";
        if("fbneo".equals(coreName)){
            File fb=new File(getApplicationInfo().nativeLibraryDir,"libfbneo.so");
            if(fb.isFile()) lib=fb.getAbsolutePath();
            else runOnUiThread(()->toast("FBNeo no viene en esta arquitectura; uso MAME"));
        }
        applyDipOptions();
        synchronized(LOCK){
            if(!Native.loadCore(lib,sys.getAbsolutePath(),save.getAbsolutePath()))return false;
            if(!Native.loadGame(rom.getAbsolutePath()))return false;
            compatBump(true,false,false,0);
            for(int port=0;port<4;port++)Native.setControllerDevice(port,Native.DEV_JOYPAD);
            Native.setControllerDevice(localPort,deviceForMode());
            File sav=new File(save,MainActivity.base(rom)+".sav");
            if(sav.isFile()) try{ Native.setSaveRam(readAll(sav)); }catch(Exception ignored){}
            applyCheats();
        }
        return true;
    }
    /** Copia derivada solo si falta o cambió: no reescribir samples/
        artwork/cheat en cada arranque (Liberar espacio las borra y se
        recrean aquí solo cuando el núcleo las va a buscar). */
    static void copyIfChanged(File from,File to) throws IOException {
        if(to.isFile()&&to.length()==from.length()
                &&to.lastModified()>=from.lastModified())return;
        MainActivity.copyFile(from,to);
    }
    void buildPad(){
        clearInputs();
        for(PadView old:pad.values()) root.removeView(old); pad.clear();
        float alpha=prefs.getFloat("pad_alpha",.92f);
        for(Def d:defs()){
            PadView btn=new PadView(this,d);
            boolean hidden=isHidden(d);
            // Oculto jugando = GONE: no se ve ni intercepta toques. En
            // Editar controles se ve fantasma (tocarlo lo muestra) y
            // conserva su posición/tamaño guardados.
            btn.ghost=hidden&&editMode;
            btn.setVisibility(hidden&&!editMode?View.GONE:View.VISIBLE);
            btn.setAlpha(btn.ghost?1f:alpha);
            btn.setContentDescription(d.id==-1?"Menú del juego"
                :padLabel(d)+(btn.ghost?", oculto, toca para mostrarlo":""));
            float x=prefs.getFloat(key()+"_x_"+d.name,d.x), y=prefs.getFloat(key()+"_y_"+d.name,d.y);
            float sc=prefs.getFloat(key()+"_s_"+d.name,1f);
            btn.setTag(new float[]{x,y,sc,d.id});
            pad.put(d.name,btn); root.addView(btn);
        }
        if(editMode&&editBar!=null)root.bringChildToFront(editBar);
        root.post(this::layoutPad);
    }
    void layoutPad(){
        int W=root.getWidth(),H=root.getHeight(); if(W==0)return;
        float global=prefs.getFloat("pad_size",1f);
        for(Map.Entry<String,PadView> e:pad.entrySet()){
            PadView btn=e.getValue(); float[] t=(float[])btn.getTag();
            int w=Math.round(dp(btn.def.w)*t[2]*global);
            int h=Math.round(dp(btn.def.h)*t[2]*global);
            // Objetivo táctil mínimo 48dp aunque el usuario encoja el control
            w=Math.max(w,(int)dp(48)); h=Math.max(h,(int)dp(48));
            w=Math.min(w,W); h=Math.min(h,H);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(w,h);
            lp.leftMargin=clamp(Math.round(t[0]*W-w/2f),insetL,Math.max(insetL,W-w-insetR));
            lp.topMargin=clamp(Math.round(t[1]*H-h/2f),insetT,Math.max(insetT,H-h-insetB));
            btn.setLayoutParams(lp);
        }
    }
    static int clamp(int v,int a,int b){return Math.max(a,Math.min(b,v));}
    float lastX,lastY,lastDist;
    void cancelPendingHide(){ if(pendingHide!=null){
        uiHandler.removeCallbacks(pendingHide); pendingHide=null; } }
    boolean editTouch(Def d,PadView btn,MotionEvent ev){
        float[] t=(float[])btn.getTag();
        if(ev.getPointerCount()==2){
            cancelPendingHide(); editMoved=true;
            float dist=(float)Math.hypot(ev.getX(0)-ev.getX(1),ev.getY(0)-ev.getY(1));
            if(ev.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN)lastDist=dist;
            else if(lastDist>0){ t[2]=Math.max(.55f,Math.min(1.9f,t[2]*dist/lastDist)); lastDist=dist;
                savePad(d,t); layoutPad(); }
            return true;
        }
        int act=ev.getActionMasked();
        if(act==MotionEvent.ACTION_DOWN){
            lastX=editDownX=ev.getRawX(); lastY=editDownY=ev.getRawY();
            editDownAt=System.currentTimeMillis(); editMoved=false;
            // Mantener pulsado un botón visible lo oculta (menos el ☰).
            if(!btn.ghost&&PadHidden.hideable(d.id)){
                cancelPendingHide();
                pendingHide=()->{ pendingHide=null;
                    if(!editMode||editMoved)return;
                    setHidden(d,true); clearInputs(); buildPad(); refreshEditBar();
                    toast("🙈 "+padLabel(d)+" oculto · toca su fantasma para mostrarlo"); };
                uiHandler.postDelayed(pendingHide,550);
            }
        }
        else if(act==MotionEvent.ACTION_MOVE){
            if(Math.hypot(ev.getRawX()-editDownX,ev.getRawY()-editDownY)>dp(12)){
                editMoved=true; cancelPendingHide(); }
            t[0]+=(ev.getRawX()-lastX)/Math.max(1,root.getWidth());
            t[1]+=(ev.getRawY()-lastY)/Math.max(1,root.getHeight());
            t[0]=Math.max(0,Math.min(1,t[0])); t[1]=Math.max(0,Math.min(1,t[1]));
            lastX=ev.getRawX(); lastY=ev.getRawY(); savePad(d,t); layoutPad();
        }
        else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL){
            cancelPendingHide();
            // Toque corto al fantasma (sin arrastrar) lo muestra en su sitio.
            if(act==MotionEvent.ACTION_UP&&btn.ghost&&!editMoved
                    &&System.currentTimeMillis()-editDownAt<600){
                setHidden(d,false); buildPad(); refreshEditBar();
                toast("👁 "+padLabel(d)+" visible ✓");
            }
        }
        return true;
    }

    /** Control táctil dibujado a mano: redondo/pastilla, translúcido, con borde. */
    class PadView extends View{
        final Def def; boolean pressed, ghost; int activePointer=-1; // ghost=oculto visto en edición
        final boolean[] dirs=new boolean[4]; // arriba, abajo, izquierda, derecha
        final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG), stroke=new Paint(Paint.ANTI_ALIAS_FLAG),
                    text=new Paint(Paint.ANTI_ALIAS_FLAG), shadow=new Paint(Paint.ANTI_ALIAS_FLAG);
        PadView(Context c,Def d){ super(c); def=d; setContentDescription(d.name); setFocusable(true);
            stroke.setStyle(Paint.Style.STROKE); text.setColor(Color.WHITE);
            text.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER); shadow.setColor(Color.argb(90,0,0,0));
        }
        int withAlpha(int color,int a){ return Color.argb(a,Color.red(color),Color.green(color),Color.blue(color)); }
        @Override protected void onDraw(Canvas cv){
            if(ghost){ // fantasma en edición: tenue con ✕, tocarlo lo muestra
                int sc=cv.saveLayerAlpha(0,0,getWidth(),getHeight(),95);
                drawPad(cv); cv.restoreToCount(sc);
                stroke.setColor(ORANGE); stroke.setStrokeWidth(dp(3));
                float m=dp(10);
                cv.drawLine(m,m,getWidth()-m,getHeight()-m,stroke);
                cv.drawLine(getWidth()-m,m,m,getHeight()-m,stroke);
                return;
            }
            drawPad(cv);
        }
        void drawPad(Canvas cv){
            float w=getWidth(),h=getHeight(),cx=w/2f,cy=h/2f;
            float inset=dp(3), r=Math.min(w,h)/2f-inset;
            if(def.kind==2){ drawDpad(cv,w,h); return; }
            // sombra suave
            shadow.setColor(Color.argb(70,0,0,0));
            if(def.kind==1) cv.drawRoundRect(inset,dp(5),w-inset,h-dp(1),h/2f,h/2f,shadow);
            else cv.drawCircle(cx,cy+dp(2.5f),r,shadow);
            // cuerpo translúcido: oscuro en reposo, color del botón al pulsar
            fill.setColor(pressed?withAlpha(def.color,215):Color.argb(96,24,26,34));
            stroke.setColor(withAlpha(def.color,pressed?255:190));
            stroke.setStrokeWidth(dp(2));
            if(def.kind==1){
                RectF rect=new RectF(inset,inset,w-inset,h-inset);
                cv.drawRoundRect(rect,h/2f,h/2f,fill);
                cv.drawRoundRect(rect,h/2f,h/2f,stroke);
            }else{
                cv.drawCircle(cx,cy,r,fill);
                cv.drawCircle(cx,cy,r,stroke);
                stroke.setColor(Color.argb(45,255,255,255)); stroke.setStrokeWidth(dp(1.2f));
                cv.drawCircle(cx,cy,r-dp(4),stroke);
            }
            float ts=def.kind==1?h*.36f:Math.min(w,h)*(def.kind==3?.42f:.40f);
            text.setTextSize(ts);
            text.setShadowLayer(dp(2),0,dp(1),Color.argb(160,0,0,0));
            Paint.FontMetrics fm=text.getFontMetrics();
            cv.drawText(def.name,cx,cy-(fm.ascent+fm.descent)/2f,text);
            text.clearShadowLayer();
        }
        void drawDpad(Canvas cv,float w,float h){
            float cx=w/2f,cy=h/2f,arm=Math.min(w,h)*.34f,half=arm/2f;
            float l=dp(3),t=dp(3),r=w-dp(3),b=h-dp(3),rad=dp(14);
            Path cross=new Path();
            cross.moveTo(cx-half+rad,t);
            cross.lineTo(cx+half-rad,t); cross.quadTo(cx+half,t,cx+half,t+rad);
            cross.lineTo(cx+half,cy-half); cross.lineTo(r-rad,cy-half);
            cross.quadTo(r,cy-half,r,cy-half+rad);
            cross.lineTo(r,cy+half-rad); cross.quadTo(r,cy+half,r-rad,cy+half);
            cross.lineTo(cx+half,cy+half); cross.lineTo(cx+half,b-rad);
            cross.quadTo(cx+half,b,cx+half-rad,b);
            cross.lineTo(cx-half+rad,b); cross.quadTo(cx-half,b,cx-half,b-rad);
            cross.lineTo(cx-half,cy+half); cross.lineTo(l+rad,cy+half);
            cross.quadTo(l,cy+half,l,cy+half-rad);
            cross.lineTo(l,cy-half+rad); cross.quadTo(l,cy-half,l+rad,cy-half);
            cross.lineTo(cx-half,cy-half); cross.lineTo(cx-half,t+rad);
            cross.quadTo(cx-half,t,cx-half+rad,t); cross.close();
            shadow.setColor(Color.argb(70,0,0,0));
            cv.save(); cv.translate(0,dp(2.5f)); cv.drawPath(cross,shadow); cv.restore();
            fill.setColor(Color.argb(104,24,26,34)); cv.drawPath(cross,fill);
            // brazo pulsado en naranja
            fill.setColor(withAlpha(ORANGE,200));
            if(dirs[0])cv.drawRoundRect(cx-half,t,cx+half,cy,rad,rad,fill);
            if(dirs[1])cv.drawRoundRect(cx-half,cy,cx+half,b,rad,rad,fill);
            if(dirs[2])cv.drawRoundRect(l,cy-half,cx,cy+half,rad,rad,fill);
            if(dirs[3])cv.drawRoundRect(cx,cy-half,r,cy+half,rad,rad,fill);
            stroke.setColor(withAlpha(ORANGE,200)); stroke.setStrokeWidth(dp(2));
            cv.drawPath(cross,stroke);
            fill.setColor(Color.argb(70,255,255,255));
            cv.drawCircle(cx,cy,arm*.20f,fill);
            // flechas
            fill.setColor(Color.argb(225,255,255,255));
            float a=arm*.30f, off=Math.min(w,h)*.335f;
            arrow(cv,cx,cy-off,0,a); arrow(cv,cx,cy+off,1,a);
            arrow(cv,cx-off,cy,2,a); arrow(cv,cx+off,cy,3,a);
        }
        void arrow(Canvas cv,float x,float y,int dir,float a){
            Path p=new Path();
            if(dir==0){p.moveTo(x,y-a);p.lineTo(x-a*.8f,y+a*.7f);p.lineTo(x+a*.8f,y+a*.7f);}
            else if(dir==1){p.moveTo(x,y+a);p.lineTo(x-a*.8f,y-a*.7f);p.lineTo(x+a*.8f,y-a*.7f);}
            else if(dir==2){p.moveTo(x-a,y);p.lineTo(x+a*.7f,y-a*.8f);p.lineTo(x+a*.7f,y+a*.8f);}
            else{p.moveTo(x+a,y);p.lineTo(x-a*.7f,y-a*.8f);p.lineTo(x-a*.7f,y+a*.8f);}
            p.close(); cv.drawPath(p,fill);
        }
        void setDirs(boolean up,boolean down,boolean left,boolean right){
            int[] ids=def.id==-4?new int[]{Native.X,Native.B,Native.Y,Native.A}
                :new int[]{Native.UP,Native.DOWN,Native.LEFT,Native.RIGHT};
            boolean[] now={up,down,left,right};
            for(int i=0;i<4;i++) if(dirs[i]!=now[i]){dirs[i]=now[i];input(ids[i],now[i]);}
            invalidate();
        }
        @Override public boolean onTouchEvent(MotionEvent ev){
            if(editMode) return editTouch(def,this,ev);
            int act=ev.getActionMasked();
            int idx=ev.getActionIndex();
            int pid=ev.getPointerId(idx);
            // Multitáctil real: cada botón sigue SU puntero. Antes solo se
            // miraba ACTION_DOWN/UP, así que COIN/START pulsados como segundo
            // dedo (con A o el d-pad ya tocados) nunca recibían el UP y se
            // quedaban pegados metiendo monedas / reiniciando.
            if(act==MotionEvent.ACTION_DOWN||act==MotionEvent.ACTION_POINTER_DOWN){
                if(activePointer!=-1)return true;
                activePointer=pid;
                float x=ev.getX(idx), y=ev.getY(idx);
                if(def.kind==2){
                    float dx=x-getWidth()/2f, dy=y-getHeight()/2f;
                    float dead=Math.min(getWidth(),getHeight())*.14f;
                    setDirs(dy<-dead,dy>dead,dx<-dead,dx>dead); vibrate();
                }else if(def.id==-1){ pressed=true; invalidate(); menu(); }
                else if(def.id==-2){ pressed=true; invalidate(); doRewind(); }
                else if(def.id==-6){ pressed=true; invalidate();
                    if(net==null){ clearInputs(); touchPort=touchPort==0?1:0;
                        toast("🎮 Controles táctiles: P"+(touchPort+1)); }
                    else toast("En multijugador tu puerto lo asigna la sala"); }
                else if(def.id==-5){ pressed=true; invalidate();
                    burstRestore=speed; speed=4; toast("⚡ Burst 4x mientras mantienes"); }
                else{ pressed=true; invalidate(); input(def.id,true); vibrate(); }
                return true;
            }
            if(act==MotionEvent.ACTION_MOVE){
                int i=ev.findPointerIndex(activePointer);
                if(i<0)return true;
                float x=ev.getX(i), y=ev.getY(i);
                if(def.kind==2){
                    float dx=x-getWidth()/2f, dy=y-getHeight()/2f;
                    float dead=Math.min(getWidth(),getHeight())*.14f;
                    boolean was=dirs[0]||dirs[1]||dirs[2]||dirs[3];
                    setDirs(dy<-dead,dy>dead,dx<-dead,dx>dead);
                    if(!was&&(dirs[0]||dirs[1]||dirs[2]||dirs[3]))vibrate();
                }else if(def.id>=0){
                    boolean inside=x>=-dp(18)&&x<=getWidth()+dp(18)
                        &&y>=-dp(18)&&y<=getHeight()+dp(18);
                    if(pressed!=inside){pressed=inside;invalidate();input(def.id,inside);}
                }
                return true;
            }
            if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_POINTER_UP
                    ||act==MotionEvent.ACTION_CANCEL){
                if(act!=MotionEvent.ACTION_CANCEL&&pid!=activePointer)return true;
                activePointer=-1;
                if(def.kind==2)setDirs(false,false,false,false);
                else if(def.id==-5){ pressed=false; invalidate(); speed=burstRestore; }
                else if(def.id>=0){ pressed=false; invalidate(); input(def.id,false); }
                else{ pressed=false; invalidate(); }
                return true;
            }
            return true;
        }
    }
    void savePad(Def d,float[] t){ prefs.edit()
        .putFloat(key()+"_x_"+d.name,t[0]).putFloat(key()+"_y_"+d.name,t[1])
        .putFloat(key()+"_s_"+d.name,t[2]).apply(); }
    void vibrate(){ Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);
        if(v==null)return;
        // VibrationEffect es API 26; en Android 7 se usa la vibración clásica.
        if(Build.VERSION.SDK_INT>=26)
            v.vibrate(VibrationEffect.createOneShot(15,VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(15); }

    void rollbackStep(){
        int target=rollbackTo; if(target<0)return; rollbackTo=-1;
        Map.Entry<Integer,byte[]> e;
        synchronized(stateRing){ e=stateRing.floorEntry(target); }
        if(e==null)return;
        int from=e.getKey(), now=netFrame;
        Native.unserialize(e.getValue());
        for(int f=from+1;f<=now;f++){
            int lm=localHist.containsKey(f)?localHist.get(f):localMask;
            for(int id=0;id<12;id++)Native.setButtonPort(localPort,id,(lm&(1<<id))!=0);
            for(int player=0;player<4;player++){
                if(player==localPort)continue;
                int key=f*4+player;
                int rm=remoteHist.containsKey(key)?remoteHist.get(key):lastRemoteMask[player];
                for(int id=0;id<12;id++)Native.setButtonPort(player,id,(rm&(1<<id))!=0);
                appliedRemote.put(key,rm);
            }
            Native.runFrame();
        }
        for(int id=0;id<12;id++)Native.setButtonPort(localPort,id,(localMask&(1<<id))!=0);
        for(int player=0;player<4;player++)if(player!=localPort){
            int m=lastRemoteMask[player]; remoteMaskState[player]=0; applyRemoteMask(player,m);
        }
    }
    void saveMode(){ prefs.edit().putString("mode_"+MainActivity.base(rom),
        controlMode+","+tate+","+overlay).apply(); }
    void applyDipOptions(){
        String dip=prefs.getString("dip_"+MainActivity.base(rom),"normal,3,coin");
        String[] d=dip.split(",");
        if(d.length>=3){
            Native.setCoreOption("mame2003-plus_difficulty",d[0]);
            Native.setCoreOption("mame2003-plus_lives",d[1]);
            Native.setCoreOption("mame2003-plus_coinage",d[2]);
            Native.setCoreOption("fbneo_difficulty",d[0]);
        }
    }
    void clipMenu(){
        if(mp4!=null){stopMp4();return;}
        if(gifRecording){stopGif();return;}
        sheet("🎬 Clips","MP4 con audio del juego. 60 s ocupa más batería y espacio.",
            new String[]{"🎬 MP4 con audio · 10 s","🎬 MP4 con audio · 30 s","🎬 MP4 con audio · 60 s",
                "🖼 GIF corto · 5 s","📷 Captura con marco/filtro"},w->{
                if(w<3)startMp4(new int[]{10,30,60}[w]);
                else if(w==3)startGif(); else screenshot();
            });
    }
    void startMp4(int seconds){
        if(mp4!=null){ stopMp4(); return; }
        clipSeconds=seconds;
        File dir=new File(getExternalFilesDir(null),"videos"); dir.mkdirs();
        mp4File=new File(dir,MainActivity.base(rom)+"-"+System.currentTimeMillis()+".mp4");
        mp4=new Extra.Mp4();
        if(!mp4.start(mp4File,Math.max(8000,Native.sampleRate()))){ mp4=null; toast("MP4 no disponible en este teléfono"); return; }
        mp4Until=System.currentTimeMillis()+seconds*1000L;
        prefs.edit().putBoolean("ach_mp4",true).apply();
        toast("🎬 Grabando MP4 "+seconds+" s"+(mp4.hasAudio()?" con audio":" (audio no disponible, solo video)")+"… toca ☰ → Clips para parar");
    }
    void stopMp4(){
        if(mp4==null)return; Extra.Mp4 m=mp4; mp4=null; m.stop();
        File f=mp4File;
        runOnUiThread(()->sheet("🎬 MP4 guardado",f==null?"":f.getAbsolutePath(),
            new String[]{"📤 Compartir MP4"},w->shareFile(f,"video/mp4")));
    }
    void startGif(){
        gifFrames.clear();gifRecording=true;
        toast("🖼 Grabando GIF 5 s…");
        new Thread(()->{try{Thread.sleep(5000);}catch(Exception ignored){}
            runOnUiThread(this::stopGif);}).start();
    }
    void stopGif(){
        if(!gifRecording)return;gifRecording=false;
        java.util.List<Bitmap> frames=new ArrayList<>(gifFrames);gifFrames.clear();
        File dir=new File(getExternalFilesDir(null),"videos");dir.mkdirs();
        File f=new File(dir,MainActivity.base(rom)+"-"+System.currentTimeMillis()+".gif");
        new Thread(()->{boolean ok=Extra.writeGif(f,frames,10);
            for(Bitmap b:frames)b.recycle();
            runOnUiThread(()->{if(ok)sheet("🖼 GIF guardado",f.getAbsolutePath(),
                new String[]{"📤 Compartir GIF"},w->shareFile(f,"image/gif"));
                else toast("GIF falló");});}).start();
    }
    void shareFile(File f,String type){
        if(f==null||!f.isFile()){toast("Archivo no encontrado");return;}
        Intent i=new Intent(Intent.ACTION_SEND);i.setType(type);
        i.putExtra(Intent.EXTRA_STREAM,OrangeFiles.uri(this,f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i,"Compartir clip"));
    }
    void startGame(){
        gameThread=new Thread(()->{
            long next=System.nanoTime();
            while(running){
                if(paused){ try{Thread.sleep(50);}catch(Exception ignored){}
                    next=System.nanoTime(); continue; }
                synchronized(LOCK){
                    if(pendingState!=null){ Native.unserialize(pendingState); pendingState=null; }
                    if(net!=null) rollbackStep();
                    applyLocalMask();
                    Native.runFrame();
                    if(speed>=2)Native.runFrame();
                    if(speed>=4){Native.runFrame();Native.runFrame();}
                    frameCount++;
                    if(net!=null){ netFrame++;
                        localHist.put(netFrame,localMask);
                        for(int player=0;player<4;player++){
                            if(player==localPort)continue;
                            int key=netFrame*4+player;
                            int rm=remoteHist.containsKey(key)?remoteHist.get(key):lastRemoteMask[player];
                            appliedRemote.put(key,rm); applyRemoteMask(player,rm);
                        }
                        if(netFrame%6==0){ byte[] st=Native.serialize();
                            if(st!=null&&st.length<4*1024*1024){ synchronized(stateRing){
                                stateRing.put(netFrame,st);
                                while(stateRing.size()>12)stateRing.pollFirstEntry(); } } }
                        if(localHist.size()>600){ localHist.keySet().removeIf(k->k<netFrame-300);
                            remoteHist.keySet().removeIf(k->k<(netFrame-300)*4);
                            appliedRemote.keySet().removeIf(k->k<(netFrame-300)*4); }
                    }
                    if(mp4!=null&&frameCount%2==0&&view.bmp!=null)mp4.frame(view.bmp);
                    if(gifRecording&&frameCount%6==0&&view.bmp!=null&&gifFrames.size()<90)
                        gifFrames.add(Bitmap.createScaledBitmap(view.bmp,320,240,true));
                    if(frameCount==180&&!compatOkSaved){compatOkSaved=true;compatBump(false,true,false,0);
                        File marker=new File(stateDir(),"auto.loading"); marker.delete();}
                    if(fpsStart==0)fpsStart=System.currentTimeMillis();
                    fpsFrames++;
                    if(System.currentTimeMillis()-fpsStart>=5000){
                        double fps=fpsFrames*1000.0/Math.max(1,System.currentTimeMillis()-fpsStart);
                        compatBump(false,false,false,fps);
                        if(fps<45&&System.currentTimeMillis()-lastFpsToast>60000){
                            lastFpsToast=System.currentTimeMillis();
                            runOnUiThread(()->toast("⚡ FPS "+Math.round(fps)+
                            ": prueba filtro ligero, frameskip o el otro núcleo (☰)")); }
                        fpsStart=System.currentTimeMillis();fpsFrames=0;
                    }
                    if(mp4!=null&&System.currentTimeMillis()>mp4Until)stopMp4();
                    if(frameCount%120==0){
                        byte[] s=Native.serialize();
                        if(s!=null){ rewind.addLast(s); while(rewind.size()>15)rewind.removeFirst(); }
                    }
                }
                if(frameskip==0||frameCount%(frameskip+1)==0)view.postInvalidate();
                long interval=(long)(16_666_667/Math.min(speed,1));
                next+=interval;
                long remain=next-System.nanoTime();
                if(remain>0){
                    // dormir con precisión de nanos: truncar a ms y reiniciar
                    // el reloj al pasarse dejaba el ritmo sistemáticamente
                    // por debajo de 60 fps
                    try{Thread.sleep(remain/1_000_000,(int)(remain%1_000_000));}
                    catch(Exception ignored){}
                }else if(remain< -3*interval){
                    next=System.nanoTime(); // atraso grande: no intentar recuperar todo
                } // atraso pequeño: el siguiente frame sale ya y se recupera el ritmo
            }
        }); gameThread.start();
    }
    void startAudio(){
        int rate=Math.max(8000,Native.sampleRate());
        int min=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT);
        audio=new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Math.max(min,16384)).build();
        audio.play();
        final AudioTrack track=audio;
        audioThread=new Thread(()->{ short[] buf=new short[4096];
            while(running){
                if(paused){ try{Thread.sleep(50);}catch(Exception ignored){} continue; }
                int n=Native.drainAudio(buf);
                if(n>0){ if(mp4!=null)mp4.audio(buf,n);
                    if(!muted){ int off=0;
                        while(off<n&&running&&!paused){
                            int w=track.write(buf,off,n-off);
                            if(w<=0)break; off+=w;
                        } } }
                else try{Thread.sleep(8);}catch(Exception ignored){} }
        }); audioThread.start();
    }
    class GameView extends View{
        final ByteBuffer buf=ByteBuffer.allocateDirect(1024*768*2).order(ByteOrder.nativeOrder());
        Bitmap bmp, overlay; int bw,bh, ovW,ovH,ovShader=-1;
        LinearGradient bgGrad; int gradW,gradH,gradSkin=-1; final RectF dest=new RectF();
        final Paint paint=new Paint(), framePaint=new Paint(Paint.ANTI_ALIAS_FLAG),
                    marquee=new Paint(Paint.ANTI_ALIAS_FLAG);
        GameView(Context c){super(c);
            framePaint.setStyle(Paint.Style.STROKE);
            marquee.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
            marquee.setTextAlign(Paint.Align.CENTER);
        }
        Bitmap makeOverlay(int w,int h){
            Bitmap o=Bitmap.createBitmap(Math.max(1,w),Math.max(1,h),Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(o); Paint p=new Paint();
            if(shader==1){ // CRT: scanlines + rejilla RGB + viñeta
                p.setColor(Color.argb(90,0,0,0));
                for(int y=0;y<h;y+=3)c.drawRect(0,y,w,y+1,p);
                int[] rgb={Color.argb(26,255,0,0),Color.argb(26,0,255,0),Color.argb(26,0,0,255)};
                for(int x=0;x<w;x+=3){ p.setColor(rgb[(x/3)%3]); c.drawRect(x,0,x+1,h,p); }
                RadialGradient vg=new RadialGradient(w/2f,h/2f,Math.max(w,h)*.72f,
                    Color.TRANSPARENT,Color.argb(150,0,0,0),Shader.TileMode.CLAMP);
                p.setShader(vg); c.drawRect(0,0,w,h,p); p.setShader(null);
            } else if(shader==2){ // LCD: rejilla de píxeles
                p.setColor(Color.argb(70,0,0,0));
                for(int y=0;y<h;y+=4)c.drawRect(0,y,w,y+1,p);
                for(int x=0;x<w;x+=4)c.drawRect(x,0,x+1,h,p);
            } else if(shader==3){ // scanlines suaves
                p.setColor(Color.argb(45,0,0,0));
                for(int y=0;y<h;y+=4)c.drawRect(0,y,w,y+1,p);
            } else if(shader==5){ // curvatura: scanlines + viñeta fuerte en esquinas
                p.setColor(Color.argb(55,0,0,0));
                for(int y=0;y<h;y+=3)c.drawRect(0,y,w,y+1,p);
                RadialGradient vg=new RadialGradient(w/2f,h/2f,Math.max(w,h)*.62f,
                    Color.TRANSPARENT,Color.argb(190,0,0,0),Shader.TileMode.CLAMP);
                p.setShader(vg); c.drawRect(0,0,w,h,p); p.setShader(null);
            } else if(shader==8){ // Scale2x: rejilla fina nítida
                p.setColor(Color.argb(28,255,255,255));
                for(int y=0;y<h;y+=2)c.drawRect(0,y,w,y+1,p);
                for(int x=0;x<w;x+=2)c.drawRect(x,0,x+1,h,p);
            } else if(shader==9){ // scanlines verticales
                p.setColor(Color.argb(70,0,0,0));
                for(int x=0;x<w;x+=4)c.drawRect(x,0,x+1,h,p);
            } else if(shader==6){ // fósforo: scanlines + velo verde
                p.setColor(Color.argb(70,0,0,0));
                for(int y=0;y<h;y+=3)c.drawRect(0,y,w,y+1,p);
                p.setColor(Color.argb(28,40,255,120)); c.drawRect(0,0,w,h,p);
            }
            return o;
        }
        @Override protected void onDraw(Canvas cv){
            // fondo de cabina con el skin elegido
            int skin=prefs.getInt("skin",0);
            if(bgGrad==null||gradW!=getWidth()||gradH!=getHeight()||gradSkin!=skin){
                bgGrad=new LinearGradient(0,0,getWidth(),getHeight(),
                    skinC[1],skinC[0],Shader.TileMode.CLAMP);
                gradW=getWidth(); gradH=getHeight(); gradSkin=skin; }
            paint.setShader(bgGrad); cv.drawRect(0,0,getWidth(),getHeight(),paint); paint.setShader(null);
            int wh; synchronized(LOCK){ buf.rewind(); wh=Native.copyFrame(buf); }
            int w=wh&0xffff,h=(wh>>16)&0xffff; if(w==0||h==0)return;
            if(bmp==null||bw!=w||bh!=h){bmp=Bitmap.createBitmap(w,h,Bitmap.Config.RGB_565);bw=w;bh=h;}
            buf.rewind(); buf.limit(w*h*2); bmp.copyPixelsFromBuffer(buf);
            float margin=dp(10);
            // Dentro de los insets: notch y navegación no tapan el juego
            float availW=getWidth()-insetL-insetR-margin*2;
            float availH=getHeight()-insetT-insetB-margin*2;
            if(availW<dp(80))availW=getWidth()-margin*2;
            if(availH<dp(80))availH=getHeight()-margin*2;
            if(tate!=0){ float tmp=availW; availW=availH; availH=tmp; }
            int aspect=prefs.getInt("aspect_"+MainActivity.base(rom),0);
            float dw,dh;
            if(aspect==2){dw=availW;dh=availH;}
            else{
                float ratio=aspect==1?4f/3f:(float)w/h;
                dw=Math.min(availW,availH*ratio);dh=dw/ratio;
                if(aspect==3){ // entero x2/x3 si cabe
                    float sc=(float)Math.max(1,Math.floor(Math.min(availW/w,availH/h)));
                    dw=w*sc;dh=h*sc;
                }
            }
            int[] capped=ArcadePlus.presentCap(Math.round(dw),Math.round(dh),
                prefs.getInt("present_h",0));
            dw=capped[0]; dh=capped[1];
            float x=insetL+(getWidth()-insetL-insetR-dw)/2;
            float y=insetT+(getHeight()-insetT-insetB-dh)/2;
            // marquesina de cabina si hay aire arriba
            if(y>dp(46)){
                marquee.setColor(skinC[2]); marquee.setTextSize(dp(20));
                marquee.setShadowLayer(dp(10),0,0,skinC[2]);
                cv.drawText("🍊 ORANGE ARCADE · "+MainActivity.base(rom).toUpperCase(Locale.ROOT),
                    getWidth()/2f,y-dp(16),marquee);
                marquee.clearShadowLayer();
            }
            // marco neón de la pantalla
            framePaint.setColor(skinC[6]);
            framePaint.setStrokeWidth(dp(shader==7?6:3));
            framePaint.setShadowLayer(dp(shader==7?30:14),0,0,skinC[6]);
            cv.drawRoundRect(x-dp(5),y-dp(5),x+dw+dp(5),y+dh+dp(5),dp(14),dp(14),framePaint);
            framePaint.clearShadowLayer();
            framePaint.setColor(Color.argb(200,0,0,0)); framePaint.setStrokeWidth(dp(2));
            cv.drawRoundRect(x-dp(2),y-dp(2),x+dw+dp(2),y+dh+dp(2),dp(10),dp(10),framePaint);
            paint.setFilterBitmap(shader!=4&&shader!=8&&smooth);
            if(shader==6){ // fósforo verde monocromo
                ColorMatrix cm=new ColorMatrix(new float[]{
                    0,0,0,0,0,  .25f,.65f,.1f,0,10,  0,0,0,0,0,  0,0,0,1,0});
                paint.setColorFilter(new ColorMatrixColorFilter(cm));
            } else if(shader==7){ // neón: color vivo
                ColorMatrix cm=new ColorMatrix(); cm.setSaturation(1.65f);
                paint.setColorFilter(new ColorMatrixColorFilter(cm));
            } else paint.setColorFilter(null);
            dest.set(x,y,x+dw,y+dh);
            cv.save();
            if(tate!=0)cv.rotate(tate==1?90:-90,getWidth()/2f,getHeight()/2f);
            if(shader==5){ // curvatura CRT: malla que hunde las esquinas
                int n=14; float[] verts=new float[(n+1)*(n+1)*2];
                for(int j=0;j<=n;j++)for(int i=0;i<=n;i++){
                    float u=i/(float)n*2-1, v=j/(float)n*2-1;
                    float f=1-.085f*(u*u+v*v)/2;
                    int k=(j*(n+1)+i)*2;
                    verts[k]=x+dw/2+u*dw/2*f; verts[k+1]=y+dh/2+v*dh/2*f;
                }
                cv.drawBitmapMesh(bmp,n,n,verts,0,null,0,paint);
            } else cv.drawBitmap(bmp,null,dest,paint);
            paint.setColorFilter(null);
            if(shader>=1&&shader<=3||shader==5||shader==6||shader==8||shader==9){
                int ow=Math.round(dw),oh=Math.round(dh);
                if(overlay==null||ovW!=ow||ovH!=oh||ovShader!=shader){
                    overlay=makeOverlay(ow,oh); ovW=ow; ovH=oh; ovShader=shader; }
                cv.drawBitmap(overlay,x,y,null);
            }
            // overlay/bezel de cabina o artwork importado
            if(overlayMode()==4&&artworkBmp!=null){
                cv.drawBitmap(artworkBmp,null,new RectF(0,0,getWidth(),getHeight()),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
                cv.drawBitmap(bmp,null,dest,paint);
            } else if(overlayMode()==5){ // marco neón doble (acento + acento2)
                Paint bez=new Paint(Paint.ANTI_ALIAS_FLAG); bez.setStyle(Paint.Style.STROKE);
                bez.setColor(skinC[6]); bez.setStrokeWidth(dp(5));
                bez.setShadowLayer(dp(22),0,0,skinC[6]);
                cv.drawRoundRect(x-dp(14),y-dp(14),x+dw+dp(14),y+dh+dp(14),dp(24),dp(24),bez);
                bez.setColor(skinC[3]); bez.setStrokeWidth(dp(3));
                bez.setShadowLayer(dp(18),0,0,skinC[3]);
                cv.drawRoundRect(x-dp(24),y-dp(24),x+dw+dp(24),y+dh+dp(24),dp(30),dp(30),bez);
                bez.clearShadowLayer();
            } else if(overlayMode()==6){ // marco carbono con tornillos en esquinas
                Paint bez=new Paint(Paint.ANTI_ALIAS_FLAG); bez.setStyle(Paint.Style.STROKE);
                bez.setColor(Color.rgb(24,24,28)); bez.setStrokeWidth(dp(20));
                cv.drawRoundRect(x-dp(14),y-dp(14),x+dw+dp(14),y+dh+dp(14),dp(22),dp(22),bez);
                bez.setStyle(Paint.Style.FILL); bez.setColor(Color.rgb(150,155,165));
                float[][] scr={{x-dp(14),y-dp(14)},{x+dw+dp(14),y-dp(14)},
                    {x-dp(14),y+dh+dp(14)},{x+dw+dp(14),y+dh+dp(14)}};
                for(float[] q:scr){ cv.drawCircle(q[0],q[1],dp(5),bez); }
                bez.setColor(Color.rgb(60,62,70)); bez.setStrokeWidth(dp(2));
                for(float[] q:scr)cv.drawLine(q[0]-dp(3),q[1],q[0]+dp(3),q[1],bez);
            } else if(overlayMode()>0){
                Paint bez=new Paint(Paint.ANTI_ALIAS_FLAG);
                int[] cols={0,skinC[6],Color.rgb(92,58,32),Color.rgb(24,24,28)};
                bez.setColor(cols[Math.min(3,overlayMode())]); bez.setStyle(Paint.Style.STROKE);
                bez.setStrokeWidth(dp(18));
                cv.drawRoundRect(x-dp(12),y-dp(12),x+dw+dp(12),y+dh+dp(12),dp(22),dp(22),bez);
                bez.setStrokeWidth(dp(3)); bez.setColor(Color.argb(180,255,255,255));
                cv.drawRoundRect(x-dp(20),y-dp(20),x+dw+dp(20),y+dh+dp(20),dp(26),dp(26),bez);
            }
            cv.restore();
            if(controlMode==1){ // mira lightgun
                float gx=dest.left+gunX*dest.width(), gy=dest.top+gunY*dest.height();
                Paint cross=new Paint(Paint.ANTI_ALIAS_FLAG);
                cross.setColor(gunDown?RED:Color.WHITE); cross.setStyle(Paint.Style.STROKE);
                cross.setStrokeWidth(dp(2.5f));
                cv.drawCircle(gx,gy,dp(18),cross);
                cv.drawLine(gx-dp(26),gy,gx+dp(26),gy,cross);
                cv.drawLine(gx,gy-dp(26),gx,gy+dp(26),cross);
            }
            if(controlMode==2){ // volante
                Paint wp=new Paint(Paint.ANTI_ALIAS_FLAG);
                wp.setStyle(Paint.Style.STROKE); wp.setStrokeWidth(dp(10));
                wp.setColor(Color.argb(200,30,30,36));
                float cx=getWidth()/2f, cy=getHeight()-dp(105), r=dp(72);
                cv.drawCircle(cx,cy,r,wp);
                wp.setColor(skinC[2]); wp.setStrokeWidth(dp(6));
                double ang=Math.toRadians(-90+wheelX*70.0/32767.0);
                cv.drawLine(cx,cy,cx+(float)(r*Math.cos(ang)),cy+(float)(r*Math.sin(ang)),wp);
            }
        }
        int overlayMode(){ return EmulatorActivity.this.overlay; }
        float lastTouchX,lastTouchY;
        @Override public boolean onTouchEvent(MotionEvent ev){
            if(controlMode==1){
                gunX=Math.max(0,Math.min(1,(ev.getX()-dest.left)/Math.max(1,dest.width())));
                gunY=Math.max(0,Math.min(1,(ev.getY()-dest.top)/Math.max(1,dest.height())));
                gunDown=ev.getActionMasked()!=MotionEvent.ACTION_UP
                    &&ev.getActionMasked()!=MotionEvent.ACTION_CANCEL;
                Native.setLightgun(localPort,(int)((gunX*2-1)*32767),
                    (int)((gunY*2-1)*32767),gunDown);
                Native.setMouse(localPort,0,0,gunDown,false);
                invalidate(); return true;
            }
            if(controlMode>=2){
                if(ev.getActionMasked()==MotionEvent.ACTION_DOWN){lastTouchX=ev.getX();lastTouchY=ev.getY();}
                else if(ev.getActionMasked()==MotionEvent.ACTION_MOVE){
                    float dx=ev.getX()-lastTouchX, dy=ev.getY()-lastTouchY;
                    lastTouchX=ev.getX(); lastTouchY=ev.getY();
                    if(controlMode==3){ // trackball: ratón relativo
                        Native.setMouse(localPort,Math.round(dx*analogSens),Math.round(dy*analogSens),false,false);
                    }else if(controlMode==4){ // spinner: solo horizontal
                        wheelX=Math.max(-32767,Math.min(32767,wheelX+(int)(dx*220*analogSens)));
                        Native.setAnalog(localPort,0,wheelX,0);
                    }else if(controlMode==5){ // analógico absoluto desde centro
                        int ax=clamp(Math.round((ev.getX()/Math.max(1,getWidth())*2-1)*32767*analogSens),-32767,32767);
                        int ay=clamp(Math.round((ev.getY()/Math.max(1,getHeight())*2-1)*32767*analogSens),-32767,32767);
                        Native.setAnalog(localPort,0,ax,ay);
                    }else{
                        wheelX=Math.max(-32767,Math.min(32767,wheelX+(int)(dx*220*analogSens)));
                        Native.setAnalog(localPort,0,wheelX,0);
                    }
                    invalidate();
                } else if(ev.getActionMasked()==MotionEvent.ACTION_UP){
                    if(controlMode!=3){wheelX=0;Native.setAnalog(localPort,0,0,0);} invalidate(); }
                return true;
            }
            return super.onTouchEvent(ev);
        }
    }
    int borderD(){ return Color.argb(80,Color.red(skinC[5]),Color.green(skinC[5]),Color.blue(skinC[5])); }
    GradientDrawable roundD(int color,int radius,int stroke){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius);
        // sin cuadros naranjas: el acento queda como borde fino translúcido
        if(stroke!=0)g.setStroke(2,stroke==skinC[2]?borderD():stroke); return g;
    }
    GradientDrawable gradD(int a,int b,int radius){
        if(a==skinC[2])return roundD(skinC[1],radius,borderD()); // botón neutro, no naranja
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        g.setCornerRadius(radius); return g;
    }
    void sheet(String title,String msg,String[] items,java.util.function.IntConsumer pick){
        if(gateDialog!=null&&gateDialog.isShowing())return; // doble apertura
        if(gateClosing){ if(gatePending==null)
            gatePending=()->sheet(title,msg,items,pick); return; }
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final boolean[] acted={false};
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
        col.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView t=new TextView(this); t.setText(title); t.setTextColor(Color.WHITE);
        t.setTextSize(19); t.setTypeface(Typeface.DEFAULT_BOLD); col.addView(t);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(skinC[4]);
            m.setTextSize(15); m.setPadding(0,(int)dp(10),0,(int)dp(10)); col.addView(m); }
        if(items!=null) for(int i=0;i<items.length;i++){ final int idx=i;
            Button b=new Button(this); b.setText(items[i]); b.setAllCaps(false);
            b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight((int)dp(48));
            b.setTextSize(14); b.setSingleLine(false); b.setPadding((int)dp(14),(int)dp(10),(int)dp(14),(int)dp(10));
            b.setBackground(roundD(skinC[1],(int)dp(18),skinC[2]));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.setMargins(0,(int)dp(5),0,(int)dp(5)); b.setLayoutParams(lp);
            b.setOnClickListener(v->gateDismiss(d,acted,()->{ if(pick!=null)pick.accept(idx); }));
            col.addView(b); }
        Button close=new Button(this); close.setText("Cerrar · seguir jugando"); close.setAllCaps(false);
        close.setTextColor(Color.WHITE); close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setMinHeight((int)dp(48)); close.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        close.setOnClickListener(v->gateDismiss(d,acted,loadFailed?this::finish:null)); col.addView(close);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        // Menú abierto = juego y audio en pausa (solo 1 jugador; en sala el
        // núcleo sigue para no desincronizar) y botones soltados.
        gateDialog=d;
        dialogPause++; setPaused(true); clearInputs();
        d.setOnDismissListener(x->{
            dialogPause=Math.max(0,dialogPause-1);
            if(gateDialog==d)gateDialog=null;
            if(!acted[0]){ acted[0]=true; gateClosing=true;
                uiHandler.postDelayed(()->{ gateRelease();
                    if(loadFailed)finish(); },170); }
        });
        d.show();
    }
    void shareInvite(){
        if(net==null)return;
        Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT,"Orange Arcade · sala "+netCode);
        i.putExtra(Intent.EXTRA_TEXT,net.inviteText());
        startActivity(Intent.createChooser(i,"Compartir invitación"));
    }
    void menu(){
        List<String> items=new ArrayList<>(Arrays.asList(
            "💾 Guardar estado","📂 Cargar estado","↺ Reiniciar juego","↶ Rewind (30 s)",
            "🎮 Editar controles"+(hiddenCount()>0?" · "+hiddenCount()+" ocultos":""),
            "🧩 Cheats","⏩ Velocidad: "+speed+"x",muted?"🔊 Activar sonido":"🔇 Silenciar",
            "📺 Shader: "+Cabinet.SHADER_NAMES[shader],"🎨 Skin: "+Cabinet.SKIN_NAMES[ArcadePlus.clampIndex(prefs.getInt("skin",0),Cabinet.SKIN_NAMES.length)],
            "🏅 Registrar puntaje","📷 Captura con marco/filtro","🎬 Clips MP4/GIF",
            MODE_NAMES[controlMode],TATE_NAMES[tate],OVERLAY_NAMES[overlay],
            "🕹 DIP switches y servicio",
            "👥 4 jugadores local (mandos)",
            "🎮 Perfil de controles: "+(perfilPorJuego()?"solo este juego":"global"),
            "🥊 Preset controles: "+PRESET_NAMES[preset()],
            "🔥 Autofire: "+autofire.size()+" botones · ritmo "+autofireRate,
            "⚡ Rendimiento: frameskip "+frameskip+" · velocidad "+speed+"x",
            "🎬 Macros / combos","📐 Orientación y aspecto",
            "🎮 Controles táctiles: P"+(touchPort+1),
            "💾 Autoguardado: "+(prefs.getBoolean("autosave",true)?"sí (continúa al abrir)":"no")));
        if(hasFbneo())items.add(items.size()-1,
            "🧠 Núcleo: "+("fbneo".equals(coreName)?"FBNeo":"MAME 2003-Plus"));
        if(net!=null){items.add("👥 Jugadores y conexión");items.add("📤 Compartir invitación");
            items.add("👥 Resincronizar multijugador");items.add("💬 Chat rápido");
            items.add("⏱ Retardo de entrada: "+netDelay+" frames");
            if(spectator)items.add("👁 Espectador (sin controles)");}
        items.add("Salir");
        String title=MainActivity.base(rom)+" · ARCADE"
            +(net==null?"":"\n"+net.statusLine());
        sheet(title,null,items.toArray(new String[0]),w->{
            String it=items.get(w);
            // Despacho por acción exacta (ArcadePlus.menuAction): por
            // prefijo emoji, Macros caía en Clips, Tate en Shader, Modo
            // Normal en Editar controles y Analógico en DIP.
            String act=ArcadePlus.menuAction(it,MODE_NAMES[controlMode],
                TATE_NAMES[tate],OVERLAY_NAMES[overlay]);
            switch(act){
                case "save": slots(true); break;
                case "autosave": { boolean on=!prefs.getBoolean("autosave",true);
                    prefs.edit().putBoolean("autosave",on).apply();
                    if(!on){ autoFile().delete();
                        if(rom.getName().equals(prefs.getString("auto_game","")))
                            prefs.edit().remove("auto_game").apply(); }
                    toast(on?"Autoguardado activado: al salir guarda y al abrir continúa"
                            :"Autoguardado desactivado"); break; }
                case "profile": togglePerfil(); break;
                case "load": slots(false); break;
                case "restart": confirmarReinicio(); break;
                case "rewind": doRewind(); break;
                case "touchport":
                    if(net==null){clearInputs();touchPort=touchPort==0?1:0;toast("🎮 P"+(touchPort+1));}
                    else toast("En multijugador tu puerto lo asigna la sala");
                    break;
                case "edit": editControls(); break;
                case "cheats": cheats(); break;
                case "speed": speed=speed>=4?.5:speed*2; toast("Velocidad "+speed+"x"); break;
                case "mute": muted=!muted; toast(muted?"🔇 Silenciado":"🔊 Sonido activado"); break;
                case "shader": shaderPicker(); break;
                case "skin": skinPicker(); break;
                case "score": addScore(); break;
                case "shot": screenshot(); break;
                case "clips": clipMenu(); break;
                case "macros": macroMenu(); break;
                case "mode": modePicker(); break;
                case "tate": tatePicker(); break;
                case "overlay": overlayPicker(); break;
                case "dip": dipMenu(); break;
                case "core": corePicker(); break;
                case "local4": sheet("👥 4 jugadores local",
                    "Conecta hasta 4 mandos Bluetooth/USB: cada mando nuevo entra como P1, P2, P3 y P4 "
                    +"(COIN=Select, START=Start en cada mando). La pantalla táctil es P1. "
                    +"El juego debe soportar 4 jugadores (ej. TMNT, Simpsons, X-Men).",null,null); break;
                case "players": sheet("👥 Jugadores y conexión",
                    net==null?"":net.playersLine(),null,null); break;
                case "invite": shareInvite(); break;
                case "resync": if(net!=null)net.requestResync(); toast("Resincronizando…"); break;
                case "preset": presetPicker(); break;
                case "autofire": autofireMenu(); break;
                case "perf": perfMenu(); break;
                case "orientation": orientationMenu(); break;
                case "chat": chatMenu(); break;
                case "delay": delayPicker(); break;
                case "spectator": sheet("👁 Espectador","Miras la sala sin ocupar puesto ni enviar controles. El anfitrión te manda el estado y el chat.",null,null); break;
                case "exit": finish(); break;
                default: toast("Opción no disponible: "+it); break;
            }
        });
    }
    /** ↺ Reiniciar juego (arriba del menú, tras guardar/cargar): siempre con
        confirmación. En multijugador solo el anfitrión reinicia; el invitado
        no toca su núcleo (se desincronizaría) y solo puede resincronizar. */
    void confirmarReinicio(){
        if(net!=null&&!"host".equals(netMode)){
            sheet("↺ Reiniciar juego",
                "Estás en una sala multijugador como invitado: solo el anfitrión "
                +"puede reiniciar el juego, para que todos sigan sincronizados. "
                +"Pídele que lo reinicie desde su menú ☰.\n\n"
                +"Si tu pantalla se desincronizó de la suya, resincroniza aquí:",
                new String[]{"👥 Resincronizar con el anfitrión"},
                w->{ if(net!=null)net.requestResync(); toast("Resincronizando…"); });
            return;
        }
        sheet("↺ Reiniciar juego",
            "El juego vuelve a empezar desde el principio, sin salir de la partida.\n\n"
            +"✓ Se conservan: tus estados guardados, los hiscores y la "
            +"NVRAM/configuración de la placa.\n"
            +"✕ Se pierde: el progreso actual no guardado y el rewind."
            +(net==null?"":"\n\n👥 Eres el anfitrión: al reiniciar, todos los "
                +"jugadores se resincronizan con el juego reiniciado."),
            new String[]{"↺ Sí, reiniciar juego"},w->reiniciarJuego());
    }
    void reiniciarJuego(){
        saveRam(); // persiste NVRAM/hiscores a disco antes de reiniciar; no se borra nada
        synchronized(LOCK){
            pendingState=null; rollbackTo=-1;
            rewind.clear();
            synchronized(stateRing){ stateRing.clear(); }
            localHist.clear(); remoteHist.clear(); appliedRemote.clear();
            // soltar todas las entradas (táctil, mandos, pistola, volante y red);
            // las máscaras remotas se reenvían solas cada 33 ms y se reaplican
            heldMask=0; localMask=0; gunDown=false; wheelX=0;
            for(int port=0;port<4;port++){
                for(int id=0;id<16;id++)Native.setButtonPort(port,id,false);
                Native.setAnalog(port,0,0,0); Native.setAnalog(port,1,0,0);
                Native.setMouse(port,0,0,false,false);
                Native.setLightgun(port,0,0,false);
                remoteMaskState[port]=0; lastRemoteMask[port]=0;
            }
            Native.reset(); // reinicia el núcleo sin cerrar la partida
        }
        for(PadView pv:pad.values()){ pv.pressed=false;
            java.util.Arrays.fill(pv.dirs,false); pv.invalidate(); }
        view.invalidate();
        if(net!=null)net.requestResync(); // anfitrión: manda el estado reiniciado a todos
        toast(net==null?"↺ Juego reiniciado"
                        :"↺ Juego reiniciado · resincronizando a todos…");
    }
    void macroMenu(){
        String saved=prefs.getString("macro_"+MainActivity.base(rom),"");
        sheet("🎬 Macros / combos · "+MainActivity.base(rom),
            "Graba tus pulsaciones con tiempos y repítelas. Guardado: "+ArcadePlus.macroSteps(saved)+" pasos.",
            new String[]{macroRecording?"⏹ Parar grabación y guardar":"🔴 Grabar macro",
                "▶ Reproducir macro","🥊 Combo rápido: abajo, adelante, A",
                "🥊 Combo rápido: adelante, abajo, adelante, B","🗑 Borrar macro"},w->{
                if(w==0){
                    if(macroRecording){macroRecording=false;
                        prefs.edit().putString("macro_"+MainActivity.base(rom),
                            ArcadePlus.macroClean(macroBuf.toString())).apply();
                        toast("🎬 Macro guardada: "+ArcadePlus.macroSteps(macroBuf.toString())+" pasos");
                    }else{macroBuf.setLength(0);macroStart=System.currentTimeMillis();macroRecording=true;
                        toast("🔴 Grabando macro: pulsa la secuencia y vuelve a ☰ → Macros");}
                }else if(w==1)playMacro(saved);
                else if(w==2)playMacro(maskOf(Native.DOWN)+":0;"+maskOf(Native.RIGHT)+":8;"+maskOf(Native.A)+":8;0:8");
                else if(w==3)playMacro(maskOf(Native.RIGHT)+":0;"+maskOf(Native.DOWN)+":8;"+maskOf(Native.RIGHT)+":8;"+maskOf(Native.B)+":8;0:8");
                else{prefs.edit().remove("macro_"+MainActivity.base(rom)).apply();toast("Macro borrada");}
            });
    }
    int maskOf(int id){return 1<<id;}
    void playMacro(String raw){
        String clean=ArcadePlus.macroClean(raw);
        if(clean.isEmpty()){toast("Sin macro guardada");return;}
        if(macroPlaying)return;macroPlaying=true;
        new Thread(()->{
            try{
                for(String part:clean.split(";")){
                    String[] p=part.split(":");int mask=Integer.parseInt(p[0]),delay=Integer.parseInt(p[1]);
                    Thread.sleep(delay*16L);
                    heldMask=mask;applyLocalMask();
                }
                Thread.sleep(120);heldMask=0;applyLocalMask();
            }catch(Exception ignored){}
            macroPlaying=false;
        }).start();
        toast("🎬 Reproduciendo macro");
    }
    void orientationMenu(){
        int aspect=ArcadePlus.clampIndex(prefs.getInt("aspect_"+MainActivity.base(rom),0),4);
        int orient=ArcadePlus.clampIndex(prefs.getInt("orient_"+MainActivity.base(rom),0),3);
        int present=prefs.getInt("present_h",0);
        if(present!=0&&present!=480&&present!=720&&present!=1080)present=0;
        sheet("📐 Orientación, aspecto y presentación","Orientación: "+new String[]{"Libre","Vertical bloqueada","Horizontal bloqueada"}[orient]+
            "\nAspecto: "+new String[]{"Original","4:3","Estirar pantalla","Entero x2/x3"}[aspect]+
            "\nPresentación: "+ArcadePlus.presentName(present)+
            "\n\nEl núcleo dibuja a su resolución nativa arcade (varía por juego, ~224p). "+
            "480p/720p/1080p suave solo topan el alto al presentar en pantalla (bilineal): "+
            "no es render nativo ni inventa detalle; Original llena la pantalla.",
            new String[]{"Orientación libre","Bloquear vertical","Bloquear horizontal",
                "Aspecto original","Aspecto 4:3","Estirar pantalla","Aspecto entero x2/x3",
                "Presentación: Original (llenar pantalla)","Presentación: 480p suave",
                "Presentación: 720p suave","Presentación: 1080p suave"},w->{
                if(w<3){
                    prefs.edit().putInt("orient_"+MainActivity.base(rom),w).apply();
                    setRequestedOrientation(w==1?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
                        w==2?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                    toast("📐 Orientación guardada para este juego");
                }else if(w<7){
                    prefs.edit().putInt("aspect_"+MainActivity.base(rom),w-3).apply();view.invalidate();
                    toast("📐 Aspecto guardado para este juego");
                }else{
                    int cap=new int[]{0,480,720,1080}[w-7];
                    prefs.edit().putInt("present_h",cap).apply();view.invalidate();
                    toast("📐 Presentación: "+ArcadePlus.presentName(cap));
                }
            });
    }
    void presetPicker(){
        sheet("🥊 Preset de controles","Se guarda por juego. Pelea ordena 6 botones en dos filas; doble palanca añade palanca derecha de disparo; trackball/spinner/analógico cambian el modo de pantalla.",
            PRESET_NAMES,w->{
                prefs.edit().putInt("preset_"+MainActivity.base(rom),w).apply();
                if(w==3)controlMode=3; else if(w==4)controlMode=5; else if(controlMode>=3)controlMode=0;
                saveMode(); Native.setControllerDevice(localPort,deviceForMode());
                buildPad(); root.post(this::layoutPad); toast(PRESET_NAMES[w]);
            });
    }
    void saveAutofire(){
        StringBuilder sb=new StringBuilder();
        for(int id:autofire){if(sb.length()>0)sb.append(',');sb.append(id);}
        prefs.edit().putString("autofire_"+MainActivity.base(rom),sb.toString())
            .putInt("autofire_rate",autofireRate).apply();
    }
    void autofireMenu(){
        String[] names={"A","B","X","Y","L","R"};
        int[] ids={Native.A,Native.B,Native.X,Native.Y,Native.L,Native.R};
        List<String> items=new ArrayList<>();
        for(int i=0;i<names.length;i++)items.add((autofire.contains(ids[i])?"🔥 ":"○ ")+"Autofire "+names[i]);
        items.add("⏱ Ritmo: cada "+autofireRate+" frames");
        items.add("📳 Vibración al meter moneda: "+(prefs.getBoolean("vib_coin",false)?"sí":"no"));
        items.add("🎛 Sensibilidad analógica: "+analogSens);
        sheet("🔥 Autofire y tacto","Mantén pulsado un botón con autofire y se repite solo. Se guarda por juego.",
            items.toArray(new String[0]),w->{
                if(w<ids.length){if(autofire.contains(ids[w]))autofire.remove(ids[w]);else autofire.add(ids[w]);saveAutofire();autofireMenu();}
                else if(w==ids.length){autofireRate=autofireRate>=12?3:autofireRate+3;saveAutofire();autofireMenu();}
                else if(w==ids.length+1){prefs.edit().putBoolean("vib_coin",!prefs.getBoolean("vib_coin",false)).apply();autofireMenu();}
                else {analogSens=analogSens>=2f?.5f:analogSens+.5f;
                    prefs.edit().putFloat("control_sens",analogSens).apply();autofireMenu();}
            });
    }
    void perfMenu(){
        sheet("⚡ Rendimiento · "+MainActivity.base(rom),
            "Frameskip de dibujo "+frameskip+" (el núcleo sigue corriendo), velocidad "+speed+"x, shader "+Cabinet.SHADER_NAMES[shader]+
            ".\nCompatibilidad: "+ArcadePlus.recommend(
                prefs.getString("compat_"+MainActivity.base(rom)+"_mame",""),
                prefs.getString("compat_"+MainActivity.base(rom)+"_fbneo",""),hasFbneo()),
            new String[]{"Auto","Fluido: frameskip 1 + filtro ligero","Calidad: frameskip 0",
                "Ahorro: frameskip 2 + sin shader","Velocidad 0.5x","Velocidad 1x","Velocidad 2x","Velocidad 4x"},w->{
                String[] p=prefs.getString("perf_"+MainActivity.base(rom),"auto,auto,1").split(",");
                if(p.length<3)p=new String[]{"auto","auto","1"};
                if(w==0){p[0]="auto";p[1]="auto";frameskip=0;}
                else if(w==1){p[0]="1";p[1]="3";frameskip=1;shader=3;}
                else if(w==2){p[0]="0";frameskip=0;}
                else if(w==3){p[0]="2";p[1]="0";frameskip=2;shader=0;}
                else {speed=new double[]{.5,1,2,4}[w-4];p[2]=String.valueOf(speed);}
                prefs.edit().putString("perf_"+MainActivity.base(rom),p[0]+","+p[1]+","+p[2])
                    .putInt("shader",shader).apply();
                view.overlay=null;view.invalidate();toast("⚡ Rendimiento guardado para este juego");
            });
    }
    void chatMenu(){
        if(net==null)return;
        sheet("💬 Chat rápido",null,new String[]{"👋 Hola","🪙 Mete moneda","▶ Otra partida","🏆 Buena partida","✍ Escribir mensaje"},w->{
            String[] quick={"Hola 👋","Mete moneda 🪙","Otra partida ▶","Buena partida 🏆"};
            if(w<quick.length)net.sendChat(quick[w]);
            else{
                EditText e=new EditText(this);e.setHint("Mensaje corto");e.setTextColor(Color.WHITE);
                e.setMinHeight((int)dp(52));e.setTextSize(16);
                Dialog d=new Dialog(this);d.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
                box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
                TextView t=new TextView(this);t.setText("💬 Mensaje");t.setTextColor(Color.WHITE);
                t.setTextSize(20);t.setTypeface(Typeface.DEFAULT_BOLD);box.addView(t);box.addView(e);
                Button b=new Button(this);b.setText("Enviar");b.setAllCaps(false);b.setTextColor(Color.WHITE);
                b.setTypeface(Typeface.DEFAULT_BOLD);b.setMinHeight((int)dp(48));
                b.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
                b.setOnClickListener(v->{net.sendChat(e.getText().toString());d.dismiss();});
                box.addView(b);d.setContentView(box);
                if(d.getWindow()!=null)d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                gateShow(d);
            }
        });
    }
    void delayPicker(){
        sheet("⏱ Retardo de entrada","Actual: "+netDelay+" frames. Más retardo ayuda en conexiones lentas; menos se siente más directo.",
            new String[]{"0 frames (directo)","2 frames (recomendado)","4 frames","6 frames","9 frames","12 frames"},w->{
                netDelay=new int[]{0,2,4,6,9,12}[w];
                prefs.edit().putInt("net_delay",netDelay).apply();
                if(net!=null)net.setInputDelay(netDelay);
                toast("⏱ Retardo "+netDelay+" frames");
            });
    }
    void modePicker(){
        sheet("🎮 Modo de control","Lightgun: toca para apuntar/disparar. Volante: arrastra/inclina. Trackball: arrastra como ratón. Spinner: arrastra horizontal. Analógico: arrastra desde el centro. Sensibilidad en ☰ → Autofire. "
            +"Se guarda por juego y se aplica al reabrir si el núcleo lo pide.",
            MODE_NAMES,w->{ controlMode=w; saveMode();
                Native.setControllerDevice(localPort,deviceForMode());
                toast(MODE_NAMES[w]); });
    }
    void tatePicker(){
        sheet("📺 Tate (vertical)","Para juegos verticales (shmups): gira la imagen 90°/270° "
            +"y aprovecha la pantalla en vertical. Se guarda por juego.",
            TATE_NAMES,w->{ tate=w; saveMode(); view.invalidate(); toast(TATE_NAMES[w]); });
    }
    void overlayPicker(){
        sheet("🖼 Overlay de cabina","Marco decorativo alrededor del juego. "
            +"Artwork importado: importa desde ☰ → Importar un PNG/ZIP con 'artwork' en el nombre "
            +"o <juego>.png en artwork; se dibuja como bezel.",
            OVERLAY_NAMES,w->{ overlay=w; saveMode(); view.invalidate();
                toast(w==4&&artworkBmp==null
                    ?"Sin artwork importado para este juego: impórtalo desde ☰ → Importar (PNG/ZIP 'artwork')"
                    :OVERLAY_NAMES[w]); });
    }
    boolean hasFbneo(){
        return new File(getApplicationInfo().nativeLibraryDir,"libfbneo.so").isFile(); }
    void corePicker(){
        if(!hasFbneo()){ toast("Núcleo: MAME 2003-Plus"); return; }
        sheet("🧠 Núcleo","MAME 2003-Plus viene siempre y FBNeo viene incluido en este APK "
            +"(arm64/ARM). Se guarda por juego y aplica al reabrir el juego.",
            new String[]{"MAME 2003-Plus","FBNeo"},w->{
                coreName=w==1?"fbneo":"mame";
                prefs.edit().putString("core_"+MainActivity.base(rom),coreName).apply();
                toast("Núcleo "+coreName+" al reabrir el juego"); });
    }
    void dipMenu(){
        String dip=prefs.getString("dip_"+MainActivity.base(rom),"normal,3,coin");
        sheet("🕹 DIP switches y servicio","Actual: "+dip+"\n"
            +"Dificultad/vidas/monedas se guardan por juego y se pasan al núcleo como opciones; "
            +"\n"+ArcadePlus.dipNote(coreName),
            new String[]{"Dificultad: fácil","Dificultad: normal","Dificultad: difícil",
                "Vidas: 2","Vidas: 3","Vidas: 5","Monedas: 1 crédito","Monedas: free play",
                "🔧 Botón de servicio (test)","🔧 Mantener servicio 2 s"},w->{
                String[] d=dip.split(",");
                if(w<3)d[0]=new String[]{"easy","normal","hard"}[w];
                else if(w<6)d[1]=new String[]{"2","3","5"}[w-3];
                else if(w<8)d[2]=w==6?"coin":"freeplay";
                else { servicePulse(w==9?2000:250); return; }
                prefs.edit().putString("dip_"+MainActivity.base(rom),
                    d[0]+","+d[1]+","+d[2]).apply();
                applyDipOptions(); toast("DIP guardado; aplica al reiniciar el juego");
            });
    }
    void servicePulse(int ms){
        Native.setButtonPort(localPort,14,true); // L3 = servicio/test en muchos sets
        new Thread(()->{ try{Thread.sleep(ms);}catch(Exception ignored){}
            Native.setButtonPort(localPort,14,false); }).start();
        toast("🔧 Servicio enviado");
    }
    void shaderPicker(){
        String[] items=new String[Cabinet.SHADER_NAMES.length];
        for(int i=0;i<items.length;i++)items[i]=(shader==i?"● ":"○ ")+Cabinet.SHADER_NAMES[i];
        sheet("📺 Shader de pantalla",null,items,w->{
            shader=w; smooth=w!=4; prefs.edit().putInt("shader",w).apply();
            view.overlay=null; toast(Cabinet.SHADER_NAMES[w]); });
    }
    void skinPicker(){
        String[] items=new String[Cabinet.SKIN_NAMES.length];
        for(int i=0;i<items.length;i++)
            items[i]=(prefs.getInt("skin",0)==i?"● ":"○ ")+Cabinet.SKIN_NAMES[i];
        sheet("🎨 Skin de cabina",null,items,w->{
            prefs.edit().putInt("skin",w).apply(); skinC=Cabinet.skin(w); buildPad();
            toast(Cabinet.SKIN_NAMES[w]); });
    }
    void addScore(){
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        EditText name=new EditText(this); name.setHint("Nombre / iniciales");
        name.setTextColor(Color.WHITE); name.setMinHeight((int)dp(52)); name.setTextSize(16); col.addView(name);
        EditText score=new EditText(this); score.setHint("Puntaje");
        score.setInputType(InputType.TYPE_CLASS_NUMBER); score.setTextColor(Color.WHITE);
        score.setMinHeight((int)dp(52)); score.setTextSize(16); col.addView(score);
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
        box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView t=new TextView(this); t.setText("🏅 Puntaje · "+MainActivity.base(rom));
        t.setTextColor(Color.WHITE); t.setTextSize(21); t.setTypeface(Typeface.DEFAULT_BOLD); box.addView(t);
        box.addView(col);
        Button b=new Button(this); b.setText("Guardar"); b.setAllCaps(false);
        b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight((int)dp(48));
        b.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        b.setOnClickListener(v->{
            String n=name.getText().toString().trim(), sc=score.getText().toString().trim();
            if(n.isEmpty()||sc.isEmpty()){toast("Nombre y puntaje");return;}
            String game=MainActivity.base(rom);
            String raw=prefs.getString("scores_"+game,"");
            String line=n.replace("|"," ")+"|"+sc+"|"
                +new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).format(new Date());
            prefs.edit().putString("scores_"+game,raw.isEmpty()?line:raw+"\n"+line).apply();
            d.dismiss(); toast("Puntaje guardado 🏅");
        }); box.addView(b);
        d.setContentView(box);
        if(d.getWindow()!=null)d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        gateShow(d);
    }
    File stateDir(){File f=new File(getFilesDir(),"states/"+MainActivity.base(rom));f.mkdirs();return f;}
    void slots(boolean save){
        String[] names=new String[10];
        for(int i=0;i<10;i++){File f=new File(stateDir(),(i+1)+".state");
            names[i]="Slot "+(i+1)+(f.isFile()?" · "+new Date(f.lastModified()):" · vacío");}
        sheet(save?"💾 Guardar estado":"📂 Cargar estado",null,names,w->{
                File f=new File(stateDir(),(w+1)+".state");
                try{
                    if(save){ byte[] s; synchronized(LOCK){s=Native.serialize();}
                        if(s==null||s.length==0){toast("El núcleo no pudo guardar");return;}
                        Seguro.writeAtomic(f,s); saveThumb(w+1); toast("Guardado slot "+(w+1)); }
                    else if(f.isFile()){ byte[] s=readState(f);
                        synchronized(LOCK){Native.unserialize(s);}
                        clearInputs(); toast("Cargado slot "+(w+1)); }
                    else toast("Slot vacío");
                }catch(Exception e){toast("Error: "+e.getMessage());}
            });
    }
    void saveThumb(int slot){
        try{ if(view.bmp!=null){ ByteArrayOutputStream bos=new ByteArrayOutputStream();
            view.bmp.compress(Bitmap.CompressFormat.PNG,100,bos);
            Seguro.writeAtomic(new File(stateDir(),slot+".png"),bos.toByteArray()); } }
        catch(Exception ignored){}
    }
    /** Estado con tope: un .state corrupto/enorme no debe tumbar la app por OOM. */
    static byte[] readState(File f) throws IOException {
        if(f.length()>64L*1024*1024)throw new IOException("estado demasiado grande");
        try(InputStream in=new FileInputStream(f)){
            return Seguro.readCapped(in,64L*1024*1024); }
    }
    void doRewind(){
        byte[] s=rewind.pollLast();
        if(s==null){toast("Rewind aún sin datos");return;}
        synchronized(LOCK){Native.unserialize(s);} toast("↶ Rewind");
    }
    // Filas Ocultar/Mostrar uno por uno; se aplica al instante y se guarda
    // en el ámbito actual (padScopeLabel). Restaurar no toca posición/tamaño.
    void addHideRows(LinearLayout col){
        TextView head=new TextView(this);
        head.setTextColor(Color.WHITE); head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextSize(16); head.setPadding(0,(int)dp(14),0,(int)dp(4));
        col.addView(head);
        TextView note=new TextView(this);
        note.setTextColor(skinC[4]); note.setTextSize(13);
        note.setPadding(0,0,0,(int)dp(8));
        col.addView(note);
        List<Runnable> refreshers=new ArrayList<>();
        Button showAll=new Button(this);
        Runnable headRefresh=()->{
            head.setText("👁 Ocultar / mostrar botones (uno por uno) · "
                +hiddenCount()+" de "+hideableCount()+" ocultos");
            note.setText("Se guarda para: "+padScopeLabel()+". El botón ☰ siempre "
                +"queda visible para abrir el menú. Un botón oculto no se ve ni "
                +"recibe toques jugando; en «Mover botones» se ve fantasma ✕ y "
                +"tocarlo lo muestra en su mismo sitio y tamaño.");
            showAll.setEnabled(hiddenCount()>0);
        };
        for(Def d:defs()){
            if(!PadHidden.hideable(d.id))continue; // ☰ siempre visible
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding((int)dp(10),(int)dp(4),(int)dp(6),(int)dp(4));
            row.setBackground(roundD(skinC[1],(int)dp(14),skinC[2]));
            TextView label=new TextView(this); label.setTextColor(Color.WHITE);
            label.setTextSize(15);
            row.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
            Button toggle=new Button(this); toggle.setAllCaps(false);
            toggle.setTextColor(Color.WHITE); toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setMinHeight((int)dp(48)); toggle.setMinWidth((int)dp(104));
            toggle.setBackground(roundD(skinC[1],(int)dp(14),skinC[2]));
            row.addView(toggle);
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);
            rp.bottomMargin=(int)dp(6); col.addView(row,rp);
            Runnable refresh=()->{ boolean h=isHidden(d);
                label.setText((h?"○ ":"● ")+padLabel(d)+(h?" · oculto":""));
                toggle.setText(h?"👁 Mostrar":"🙈 Ocultar"); };
            refreshers.add(refresh);
            toggle.setOnClickListener(v->{
                boolean h=!isHidden(d); setHidden(d,h);
                clearInputs(); buildPad(); refresh.run(); headRefresh.run();
                refreshEditBar();
                toast(h?"🙈 "+padLabel(d)+" oculto":"👁 "+padLabel(d)+" visible ✓");
            });
            refresh.run();
        }
        showAll.setText("👁 Mostrar todos los botones");
        showAll.setAllCaps(false); showAll.setMinHeight((int)dp(52));
        showAll.setTextColor(Color.WHITE); showAll.setTypeface(Typeface.DEFAULT_BOLD);
        showAll.setBackground(gradD(skinC[2],skinC[3],(int)dp(18)));
        showAll.setOnClickListener(v->{
            for(Def d:defs())if(PadHidden.hideable(d.id))setHidden(d,false);
            clearInputs(); buildPad();
            for(Runnable r:refreshers)r.run(); headRefresh.run(); refreshEditBar();
            toast("👁 Todos los botones visibles ✓");
        });
        col.addView(showAll);
        headRefresh.run();
    }
    Button editBtn(String text){
        Button b=new Button(this); b.setText(text); b.setAllCaps(false);
        b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight((int)dp(48));
        b.setBackground(roundD(skinC[1],(int)dp(18),skinC[2]));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,(int)dp(5),0,(int)dp(5)); b.setLayoutParams(lp);
        return b;
    }
    void hideShowDialog(){
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
        col.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView ttl=new TextView(this); ttl.setText("👁 Ocultar / mostrar botones");
        ttl.setTextColor(Color.WHITE); ttl.setTextSize(19);
        ttl.setTypeface(Typeface.DEFAULT_BOLD); col.addView(ttl);
        addHideRows(col);
        Button ok=editBtn("Listo ✓"); ok.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        ok.setOnClickListener(v->d.dismiss()); col.addView(ok);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        gateShow(d);
    }
    void editControls(){
        // Antes el diálogo modal bloqueaba arrastrar los botones y "Listo"
        // apagaba el modo edición: mover/redimensionar era imposible.
        // Ahora: aquí tamaño/opacidad y ocultar/mostrar; «Mover botones»
        // entra al modo arrastre con barra visible y fantasmas ✕.
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
        col.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView ttl=new TextView(this); ttl.setText("🎮 Editar controles");
        ttl.setTextColor(Color.WHITE); ttl.setTextSize(21);
        ttl.setTypeface(Typeface.DEFAULT_BOLD); col.addView(ttl);
        TextView t=new TextView(this); t.setText("Tamaño general");
        t.setTextColor(Color.WHITE); col.addView(t);
        SeekBar size=new SeekBar(this); size.setMax(100); size.setMinimumHeight((int)dp(48));
        size.setProgress((int)(prefs.getFloat("pad_size",1)*50)); col.addView(size);
        TextView t2=new TextView(this); t2.setText("Opacidad");
        t2.setTextColor(Color.WHITE); col.addView(t2);
        SeekBar alpha=new SeekBar(this); alpha.setMax(100); alpha.setMinimumHeight((int)dp(48));
        alpha.setProgress((int)(prefs.getFloat("pad_alpha",.92f)*100)); col.addView(alpha);
        addHideRows(col);
        Button move=editBtn("✋ Mover botones (arrastrar y pellizcar)");
        move.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        move.setOnClickListener(v->{
            prefs.edit().putFloat("pad_size",Math.max(.5f,size.getProgress()/50f))
                .putFloat("pad_alpha",Math.max(.2f,alpha.getProgress()/100f)).apply();
            d.dismiss(); enterEditMode(); });
        col.addView(move);
        Button reset=editBtn("Restablecer posiciones (no muestra los ocultos)");
        reset.setOnClickListener(v->{
            prefs.edit().putFloat("pad_size",Math.max(.5f,size.getProgress()/50f))
                .putFloat("pad_alpha",Math.max(.2f,alpha.getProgress()/100f)).apply();
            resetPadPositions(); d.dismiss(); enterEditMode(); });
        col.addView(reset);
        Button cancel=editBtn("Cancelar");
        cancel.setOnClickListener(v->d.dismiss()); col.addView(cancel);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        gateShow(d);
    }
    void resetPadPositions(){
        // Solo posiciones/tamaños: lo oculto se restaura en 👁 Mostrar,
        // para no resucitar botones que el usuario quitó a propósito.
        SharedPreferences.Editor e=prefs.edit();
        for(String k:new ArrayList<>(prefs.getAll().keySet()))
            if(k.startsWith(key()+"_x_")||k.startsWith(key()+"_y_")
                ||k.startsWith(key()+"_s_"))e.remove(k);
        e.apply();
    }
    void refreshEditBar(){
        if(editHideBtn!=null)editHideBtn.setText("👁 Botones · "+hiddenCount()+" ocultos");
    }
    void enterEditMode(){
        editMode=true; clearInputs(); setPaused(true);
        buildPad(); // los ocultos pasan a fantasma ✕ editable
        if(editBar==null){
            editBar=new LinearLayout(this); editBar.setOrientation(LinearLayout.VERTICAL);
            editBar.setGravity(Gravity.CENTER_HORIZONTAL);
            editBar.setPadding((int)dp(10),(int)dp(6),(int)dp(10),(int)dp(4));
            editBar.setBackground(roundD(skinC[0],(int)dp(20),skinC[2]));
            TextView hint=new TextView(this);
            hint.setText("Arrastra · pellizca = tamaño · mantén pulsado = ocultar"
                +" · toca el fantasma ✕ = mostrar");
            hint.setTextColor(Color.WHITE); hint.setTextSize(13);
            hint.setGravity(Gravity.CENTER); hint.setMaxWidth((int)dp(360));
            editBar.addView(hint,new LinearLayout.LayoutParams(-2,-2));
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            editHideBtn=new Button(this); editHideBtn.setAllCaps(false);
            editHideBtn.setTextColor(Color.WHITE);
            editHideBtn.setTypeface(Typeface.DEFAULT_BOLD);
            editHideBtn.setMinHeight((int)dp(48));
            editHideBtn.setBackground(roundD(skinC[1],(int)dp(14),skinC[2]));
            editHideBtn.setOnClickListener(v->hideShowDialog());
            row.addView(editHideBtn);
            Button reset=new Button(this); reset.setText("Restablecer");
            reset.setAllCaps(false); reset.setTextColor(Color.WHITE);
            reset.setTypeface(Typeface.DEFAULT_BOLD); reset.setMinHeight((int)dp(48));
            reset.setBackground(roundD(skinC[1],(int)dp(14),skinC[2]));
            reset.setOnClickListener(v->{ resetPadPositions(); buildPad();
                toast("Posiciones restablecidas · los ocultos siguen ocultos"); });
            row.addView(reset);
            Button done=new Button(this); done.setText("Listo ✓");
            done.setAllCaps(false); done.setTextColor(Color.WHITE);
            done.setTypeface(Typeface.DEFAULT_BOLD); done.setMinHeight((int)dp(48));
            done.setBackground(gradD(skinC[2],skinC[3],(int)dp(14)));
            done.setOnClickListener(v->exitEditMode());
            row.addView(done);
            editBar.addView(row);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,
                Gravity.TOP|Gravity.CENTER_HORIZONTAL);
            lp.topMargin=insetT+(int)dp(8);
            root.addView(editBar,lp);
        }
        refreshEditBar();
        editBar.setVisibility(View.VISIBLE); root.bringChildToFront(editBar);
        toast("Juego en pausa mientras editas · ☰ siempre visible");
    }
    void exitEditMode(){
        editMode=false; cancelPendingHide(); clearInputs();
        if(editBar!=null)editBar.setVisibility(View.GONE);
        buildPad();
        if(dialogPause==0&&!activityPaused)setPaused(false);
    }
    List<String> cheatList(){
        String s=prefs.getString("cheats_"+rom.getName(),"");
        return s.isEmpty()?new ArrayList<>():new ArrayList<>(Arrays.asList(s.split("\n")));
    }
    void applyCheats(){
        Native.resetCheats(); int i=0;
        for(String c:cheatList()){
            String[] p=c.split("::",2); if(p.length<2)continue;
            boolean on=!p[0].startsWith("!");
            Native.setCheat(i++,on,p[1].trim());
        }
    }
    java.util.Set<String> cheatFavs(){
        java.util.Set<String> out=new java.util.HashSet<>();
        for(String x:prefs.getString("cheat_fav_"+rom.getName(),"").split("\n"))if(!x.isEmpty())out.add(x);
        return out;
    }
    void cheats(){cheats("");}
    void cheats(String query){
        List<String> list=cheatList(); java.util.Set<String> favs=cheatFavs();
        List<Integer> visible=new ArrayList<>(); List<String> names=new ArrayList<>();
        for(int i=0;i<list.size();i++){
            String clean=list.get(i).replaceFirst("^!","");
            if(ArcadePlus.cheatMatches(list.get(i),query,false,favs)){
                visible.add(i);
                names.add((list.get(i).startsWith("!")?"○ ":"● ")+(favs.contains(clean)?"★ ":"")+clean+
                    ("fbneo".equals(coreName)?" · FBNeo: puede no aplicar":" · MAME"));
            }
        }
        names.add("🔎 Buscar cheat"); names.add("★ Solo favoritos");
        names.add("＋ Agregar cheat");
        sheet("🧩 Cheats arcade","cheat.dat de MAME · ● activo · ○ apagado · ★ favorito"+
            (query.isEmpty()?"":" · búsqueda: "+query)+
            "\nSe recuerdan activados y favoritos por juego. En FBNeo algunos cheats de MAME no aplican.",
            names.toArray(new String[0]),w->{
                if(w<visible.size()){
                    int idx=visible.get(w);String c=list.get(idx);
                    sheet("🧩 "+c.replaceFirst("^!",""),null,new String[]{
                        c.startsWith("!")?"● Activar":"○ Desactivar",
                        favs.contains(c.replaceFirst("^!",""))?"☆ Quitar favorito":"★ Marcar favorito",
                        "Borrar cheat"},x->{
                        if(x==0){list.set(idx,c.startsWith("!")?c.substring(1):"!"+c);saveCheats(list);}
                        else if(x==1){String clean=c.replaceFirst("^!","");
                            if(favs.contains(clean))favs.remove(clean);else favs.add(clean);
                            StringBuilder sb=new StringBuilder();
                            for(String f:favs){if(sb.length()>0)sb.append('\n');sb.append(f);}
                            prefs.edit().putString("cheat_fav_"+rom.getName(),sb.toString()).apply();}
                        else{list.remove(idx);saveCheats(list);}
                        cheats(query);
                    });
                }else if(w==visible.size()){
                    EditText e=new EditText(this);e.setHint("Buscar por nombre o código");
                    e.setTextColor(Color.WHITE);e.setMinHeight((int)dp(52));e.setTextSize(16);
                    Dialog dd=new Dialog(this);dd.requestWindowFeature(Window.FEATURE_NO_TITLE);
                    LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
                    box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
                    TextView ttl=new TextView(this);ttl.setText("🔎 Buscar cheat");ttl.setTextColor(Color.WHITE);
                    ttl.setTextSize(20);ttl.setTypeface(Typeface.DEFAULT_BOLD);box.addView(ttl);box.addView(e);
                    Button b=new Button(this);b.setText("Buscar");b.setAllCaps(false);b.setTextColor(Color.WHITE);
                    b.setTypeface(Typeface.DEFAULT_BOLD);b.setMinHeight((int)dp(48));
                    b.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
                    b.setOnClickListener(v->{dd.dismiss();cheats(e.getText().toString());});
                    box.addView(b);dd.setContentView(box);
                    if(dd.getWindow()!=null)dd.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    gateShow(dd);
                }else if(w==visible.size()+1){
                    // filtra favoritos reutilizando búsqueda vacía y marcador especial
                    List<String> favList=new ArrayList<>();
                    for(String c:list)if(favs.contains(c.replaceFirst("^!","")))favList.add(c);
                    if(favList.isEmpty())toast("Sin cheats favoritos todavía");
                    else sheet("★ Cheats favoritos",null,favList.toArray(new String[0]),x->cheats());
                }else{
                    EditText e=new EditText(this); e.setHint("Nombre:: CÓDIGO");
                    e.setTextColor(Color.WHITE); e.setMinHeight((int)dp(52)); e.setTextSize(16);
                    Dialog dd=new Dialog(this); dd.requestWindowFeature(Window.FEATURE_NO_TITLE);
                    LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding((int)dp(18),(int)dp(18),(int)dp(18),(int)dp(18));
                    box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
                    TextView ttl=new TextView(this); ttl.setText("🧩 Nuevo cheat"); ttl.setTextColor(Color.WHITE);
                    ttl.setTextSize(21); ttl.setTypeface(Typeface.DEFAULT_BOLD); box.addView(ttl); box.addView(e);
                    Button add=new Button(this); add.setText("Agregar"); add.setAllCaps(false);
                    add.setTextColor(Color.WHITE); add.setTypeface(Typeface.DEFAULT_BOLD);
                    add.setMinHeight((int)dp(48)); add.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
                    add.setOnClickListener(v->{
                        String v2=e.getText().toString().trim();
                        if(!v2.contains("::"))v2="Cheat:: "+v2;
                        list.add(v2); saveCheats(list); dd.dismiss(); cheats(query); });
                    box.addView(add); dd.setContentView(box);
                    if(dd.getWindow()!=null)dd.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    gateShow(dd);
                }
            });
    }
    void saveCheats(List<String> list){
        // String.join es API 26; unión manual compatible con Android 7.
        StringBuilder sb=new StringBuilder();
        for(String c:list){ if(sb.length()>0)sb.append('\n'); sb.append(c); }
        prefs.edit().putString("cheats_"+rom.getName(),sb.toString()).apply();
        synchronized(LOCK){applyCheats();}
    }
    void screenshot(){
        try{
            File dir=new File(getExternalFilesDir(null),"capturas"); dir.mkdirs();
            File f=new File(dir,MainActivity.base(rom)+"-"+System.currentTimeMillis()+".png");
            Bitmap shot=Bitmap.createBitmap(Math.max(1,view.getWidth()),Math.max(1,view.getHeight()),Bitmap.Config.ARGB_8888);
            Canvas cv=new Canvas(shot); view.draw(cv);
            try(OutputStream o=new FileOutputStream(f)){shot.compress(Bitmap.CompressFormat.PNG,100,o);}
            sheet("📷 Captura con marco/filtro",f.getAbsolutePath(),
                new String[]{"📤 Compartir captura"},w->shareFile(f,"image/png"));
        }catch(Exception e){toast("Captura falló");}
    }
    static byte[] readAll(File f) throws IOException {
        try(InputStream in=new FileInputStream(f)){
            return Seguro.readCapped(in,64L*1024*1024); }
    }
    static void writeAll(File f,byte[] data) throws IOException {
        Seguro.writeAtomic(f,data);
    }
    void saveRam(){
        try{ byte[] s; synchronized(LOCK){s=Native.getSaveRam();}
            if(s!=null&&s.length>0)writeAll(new File(getFilesDir(),
                "saves/"+MainActivity.base(rom)+".sav"),s);
        }catch(Exception ignored){}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    int portFor(KeyEvent ev){
        int dev=ev.getDeviceId();
        if(dev<=0)return localPort;
        Integer port=padPorts.get(dev);
        if(port==null){ port=Math.min(3,padPorts.size());
            if(net!=null)port=localPort; // en red, mi mando es mi puerto
            padPorts.put(dev,port);
            runOnUiThread(()->toast("🎮 Mando conectado como P"+(padPorts.get(dev)+1))); }
        return port;
    }
    @Override public boolean onKeyDown(int code,KeyEvent ev){
        if(code==KeyEvent.KEYCODE_BACK){
            long now=System.currentTimeMillis();
            if(now-lastBack<2000)finish();else{lastBack=now;toast("Pulsa atrás otra vez para salir");}
            return true;
        }
        Integer mapped=prefs.contains("keymap_"+code)?prefs.getInt("keymap_"+code,0):null;
        Integer id=mapped!=null?mapped:keyMap(code);
        if(id!=null){ int port=portFor(ev);
            if(port==localPort)input(id,true); else Native.setButtonPort(port,id,true);
            return true; }
        return super.onKeyDown(code,ev);
    }
    @Override public boolean onKeyUp(int code,KeyEvent ev){
        Integer mapped=prefs.contains("keymap_"+code)?prefs.getInt("keymap_"+code,0):null;
        Integer id=mapped!=null?mapped:keyMap(code);
        if(id!=null){ int port=portFor(ev);
            if(port==localPort)input(id,false); else Native.setButtonPort(port,id,false);
            return true; }
        return super.onKeyUp(code,ev);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent ev){
        if((ev.getSource()&InputDevice.SOURCE_JOYSTICK)!=0){
            int port=padPorts.containsKey(ev.getDeviceId())?padPorts.get(ev.getDeviceId()):localPort;
            float x=ev.getAxisValue(MotionEvent.AXIS_X), y=ev.getAxisValue(MotionEvent.AXIS_Y);
            Native.setAnalog(port,0,(int)(x*32767),(int)(y*32767));
            float hx=ev.getAxisValue(MotionEvent.AXIS_HAT_X), hy=ev.getAxisValue(MotionEvent.AXIS_HAT_Y);
            Native.setButtonPort(port,Native.LEFT,hx<-0.5f);
            Native.setButtonPort(port,Native.RIGHT,hx>0.5f);
            Native.setButtonPort(port,Native.UP,hy<-0.5f);
            Native.setButtonPort(port,Native.DOWN,hy>0.5f);
            return true;
        }
        return super.onGenericMotionEvent(ev);
    }
    Integer keyMap(int c){
        switch(c){
            case KeyEvent.KEYCODE_DPAD_UP:return Native.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN:return Native.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT:return Native.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return Native.RIGHT;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_Z:return Native.A;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_X:return Native.B;
            case KeyEvent.KEYCODE_BUTTON_X:return Native.X;
            case KeyEvent.KEYCODE_BUTTON_Y:return Native.Y;
            case KeyEvent.KEYCODE_BUTTON_L1:return Native.L;
            case KeyEvent.KEYCODE_BUTTON_R1:return Native.R;
            case KeyEvent.KEYCODE_BUTTON_START: case KeyEvent.KEYCODE_ENTER:return Native.START;
            case KeyEvent.KEYCODE_BUTTON_SELECT:return Native.SELECT;
            default:return null;
        }
    }
    /** Autoguardado: al salir/pausar guarda auto.state; al abrir continúa ahí.
        No se usa en multijugador (el estado lo manda el anfitrión). */
    File autoFile(){ return new File(stateDir(),"auto.state"); }
    void autoContinuar(){
        if(netMode!=null||!prefs.getBoolean("autosave",true))return;
        File f=autoFile(), marker=new File(stateDir(),"auto.loading");
        try{
            if(marker.isFile()&&f.isFile()){
                File q=new File(stateDir(),"auto.crashed-"+System.currentTimeMillis()+".state");
                Seguro.moveAtomic(f,q);
                marker.delete(); compatBump(false,false,true,0);
                toast("⚠ Autoguardado en cuarentena: entrada limpia, estados manuales intactos");
                return;
            }
            if(f.isFile()&&f.length()>0){ writeAll(marker,new byte[]{1}); pendingState=readState(f);
                toast("↻ Continuando donde lo dejaste"); }
        }catch(Exception ignored){}
    }
    void autoGuardar(){
        if(netMode!=null||!running||!prefs.getBoolean("autosave",true))return;
        try{ byte[] st; synchronized(LOCK){ st=Native.serialize(); }
            if(st!=null&&st.length>0){ File f=autoFile();
                Seguro.writeAtomic(f,st);
                prefs.edit().putString("auto_game",rom.getName())
                    .putLong("auto_time",System.currentTimeMillis()).apply(); } }
        catch(Throwable ignored){}
    }
    @Override protected void onPause(){
        super.onPause(); activityPaused=true;
        // Antes el hilo del juego y el audio seguían en segundo plano:
        // sonido fuera de la app, batería y tiempo jugado inflado.
        setPaused(true); clearInputs();
        saveRam(); autoGuardar();
        long t=prefs.getLong("time_"+rom.getName(),0)+(System.currentTimeMillis()-startedAt);
        prefs.edit().putLong("time_"+rom.getName(),t).apply(); startedAt=System.currentTimeMillis();
    }
    @Override protected void onResume(){
        super.onResume(); activityPaused=false; startedAt=System.currentTimeMillis();
        if(dialogPause==0&&!editMode&&running)setPaused(false);
    }
    @Override protected void onDestroy(){
        // Orden seguro: parar hilos y esperarlos ANTES de descargar el núcleo.
        // Antes paused=false despertaba el hilo y podía llamar runFrame tras
        // el unload (cierre al salir).
        running=false; paused=true; if(net!=null)net.stop(); stopMp4(); saveRam();
        if(gateDialog!=null&&gateDialog.isShowing())gateDialog.dismiss();
        if(sensors!=null&&tilt!=null)sensors.unregisterListener(tilt);
        if(audio!=null){try{audio.pause();audio.flush();audio.stop();}catch(Exception ignored){}}
        try{ if(gameThread!=null)gameThread.join(3000); }catch(Exception ignored){}
        try{ if(audioThread!=null)audioThread.join(1500); }catch(Exception ignored){}
        synchronized(LOCK){Native.unload();}
        if(audio!=null){ audio.release(); audio=null; }
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c){
        super.onConfigurationChanged(c); clearInputs(); buildPad();
        root.post(this::layoutPad); root.requestApplyInsets();
        if(view!=null)view.invalidate();
    }
}
