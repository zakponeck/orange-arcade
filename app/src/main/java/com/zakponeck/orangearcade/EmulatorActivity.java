package com.zakponeck.orangearcade;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.media.*;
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
    int frameCount; AudioTrack audio; Thread gameThread;
    NetPlay net; String netMode, netCode, netIp; int localPort=0, localMask=0, remoteMaskState=0;
    volatile byte[] pendingState; TextView netStatus; int shader=0; int[] skinC;
    int insetL,insetT,insetR,insetB;
    static final Object LOCK=new Object();

    // kind: 0=círculo, 1=pastilla, 2=d-pad (una sola cruz), 3=círculo pequeño
    static class Def{String name;int id,kind,color;float x,y,w,h;
        Def(String n,int i,float x,float y,float w,float h,int kind,int color){
            name=n;id=i;this.x=x;this.y=y;this.w=w;this.h=h;this.kind=kind;this.color=color;}}
    static final int ORANGE=0xFFFF7A1A, RED=0xFFFF4B3E, YELLOW=0xFFFFC21A,
        BLUE=0xFF3E9BFF, GREEN=0xFF37C978, GREY=0xFFB8BDC7;
    List<Def> defs(){
        List<Def> d=new ArrayList<>(Arrays.asList(
            new Def("D-PAD",-3,.145f,.72f,142,142,2,ORANGE),
            new Def("B",Native.B,snes?.74f:.73f,.81f,68,68,0,snes?YELLOW:RED),
            new Def("A",Native.A,.885f,.665f,68,68,0,RED),
            new Def("COIN",Native.SELECT,.405f,.925f,96,48,1,GREY),
            new Def("START",Native.START,.575f,.925f,96,48,1,GREY),
            new Def("☰",-1,.94f,.075f,52,52,3,ORANGE),
            new Def("↶",-2,.06f,.075f,52,52,3,ORANGE)));
        if(snes){ d.add(new Def("Y",Native.Y,.595f,.665f,60,60,0,GREEN));
                  d.add(new Def("X",Native.X,.74f,.52f,60,60,0,BLUE));
                  d.add(new Def("L",Native.L,.085f,.30f,84,48,1,GREY));
                  d.add(new Def("R",Native.R,.915f,.30f,84,48,1,GREY)); }
        return d;
    }
    // v11: posiciones nuevas; se descartan las del diseño cuadrado anterior
    String key(){ return "v11_"+(snes?"snes_":"nes_")+(getResources().getConfiguration().orientation); }
    float dp(float v){ return v*getResources().getDisplayMetrics().density; }
    /** Entrada local: va a mi puerto (P1 anfitrión / P2 invitado) y a la red. */
    void input(int id,boolean pressed){
        if(pressed)localMask|=(1<<id); else localMask&=~(1<<id);
        Native.setButtonPort(localPort,id,pressed);
    }
    void applyRemoteMask(int mask){
        int other=1-localPort;
        for(int id=0;id<12;id++){
            boolean now=(mask&(1<<id))!=0, was=(remoteMaskState&(1<<id))!=0;
            if(now!=was)Native.setButtonPort(other,id,now);
        }
        remoteMaskState=mask;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b); prefs=getSharedPreferences("orange",MODE_PRIVATE);
        rom=new File(getIntent().getStringExtra("rom")); snes=getIntent().getBooleanExtra("snes",false);
        netMode=getIntent().getStringExtra("net_mode"); netCode=getIntent().getStringExtra("net_code");
        netIp=getIntent().getStringExtra("net_ip");
        localPort="guest".equals(netMode)?1:0;
        shader=prefs.getInt("shader",0); skinC=Cabinet.skin(prefs.getInt("skin",0));
        smooth=shader!=4;
        root=new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        // Insets: notch y navegación no tapan controles ni la píldora de red
        root.setOnApplyWindowInsetsListener((v,ins)->{
            insetL=ins.getSystemWindowInsetLeft(); insetT=ins.getSystemWindowInsetTop();
            insetR=ins.getSystemWindowInsetRight(); insetB=ins.getSystemWindowInsetBottom();
            if(netStatus!=null){ FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)netStatus.getLayoutParams();
                lp.topMargin=insetT+(int)dp(10); netStatus.setLayoutParams(lp); }
            layoutPad(); return ins; });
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
        if(!loadCore()){ toast("No se pudo cargar el núcleo"); finish(); return; }
        startedAt=System.currentTimeMillis(); running=true;
        startAudio(); startGame(); startNet();
    }
    void startNet(){
        if(netMode==null)return;
        net=new NetPlay(new NetPlay.Host(){
            public int localMask(){ return localMask; }
            public void remoteMask(int mask){ applyRemoteMask(mask); }
            public byte[] snapshot(){ synchronized(LOCK){ return Native.serialize(); } }
            public void applySnapshot(byte[] state){ pendingState=state; }
            public void status(String text){ runOnUiThread(()->{
                netStatus.setText(text); netStatus.setVisibility(View.VISIBLE); }); }
        },"host".equals(netMode),netCode,rom.getName());
        if("host".equals(netMode))net.startHost(); else net.startGuest(netIp);
        netStatus.setText(net.statusLine());
        // refresca ping/estado en la píldora
        new Thread(()->{ while(running&&net!=null){ try{Thread.sleep(2000);}catch(Exception ignored){}
            if(net!=null&&net.peerSeen)runOnUiThread(()->netStatus.setText(net.statusLine())); } }).start();
    }
    boolean loadCore(){
        File sys=new File(getFilesDir(),"roms"); sys.mkdirs();
        File cheat=new File(getFilesDir(),"system/cheat.dat");
        if(cheat.isFile()) try{ java.nio.file.Files.copy(cheat.toPath(),
            new File(sys,"cheat.dat").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            File sub=new File(sys,"mame2003-plus"); sub.mkdirs();
            java.nio.file.Files.copy(cheat.toPath(),new File(sub,"cheat.dat").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }catch(Exception ignored){}
        File save=new File(getFilesDir(),"saves"); save.mkdirs();
        String lib=getApplicationInfo().nativeLibraryDir+"/libmame.so";
        synchronized(LOCK){
            if(!Native.loadCore(lib,sys.getAbsolutePath(),save.getAbsolutePath()))return false;
            if(!Native.loadGame(rom.getAbsolutePath()))return false;
            File sav=new File(save,MainActivity.base(rom)+".sav");
            if(sav.isFile()) try{ Native.setSaveRam(readAll(sav)); }catch(Exception ignored){}
            applyCheats();
        }
        return true;
    }
    void buildPad(){
        for(PadView old:pad.values()) root.removeView(old); pad.clear();
        float alpha=prefs.getFloat("pad_alpha",.92f);
        for(Def d:defs()){
            PadView btn=new PadView(this,d); btn.setAlpha(alpha);
            float x=prefs.getFloat(key()+"_x_"+d.name,d.x), y=prefs.getFloat(key()+"_y_"+d.name,d.y);
            float sc=prefs.getFloat(key()+"_s_"+d.name,1f);
            btn.setTag(new float[]{x,y,sc,d.id});
            pad.put(d.name,btn); root.addView(btn);
        }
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
    boolean editTouch(Def d,PadView btn,MotionEvent ev){
        float[] t=(float[])btn.getTag();
        if(ev.getPointerCount()==2){
            float dist=(float)Math.hypot(ev.getX(0)-ev.getX(1),ev.getY(0)-ev.getY(1));
            if(ev.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN)lastDist=dist;
            else if(lastDist>0){ t[2]=Math.max(.55f,Math.min(1.9f,t[2]*dist/lastDist)); lastDist=dist;
                savePad(d,t); layoutPad(); }
            return true;
        }
        if(ev.getAction()==MotionEvent.ACTION_DOWN){lastX=ev.getRawX();lastY=ev.getRawY();}
        else if(ev.getAction()==MotionEvent.ACTION_MOVE){
            t[0]+=(ev.getRawX()-lastX)/Math.max(1,root.getWidth());
            t[1]+=(ev.getRawY()-lastY)/Math.max(1,root.getHeight());
            t[0]=Math.max(0,Math.min(1,t[0])); t[1]=Math.max(0,Math.min(1,t[1]));
            lastX=ev.getRawX(); lastY=ev.getRawY(); savePad(d,t); layoutPad();
        }
        return true;
    }

    /** Control táctil dibujado a mano: redondo/pastilla, translúcido, con borde. */
    class PadView extends View{
        final Def def; boolean pressed;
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
            int[] ids={Native.UP,Native.DOWN,Native.LEFT,Native.RIGHT};
            boolean[] now={up,down,left,right};
            for(int i=0;i<4;i++) if(dirs[i]!=now[i]){dirs[i]=now[i];input(ids[i],now[i]);}
            invalidate();
        }
        @Override public boolean onTouchEvent(MotionEvent ev){
            if(editMode) return editTouch(def,this,ev);
            int act=ev.getActionMasked();
            if(def.kind==2){
                if(act==MotionEvent.ACTION_DOWN||act==MotionEvent.ACTION_MOVE){
                    float dx=ev.getX()-getWidth()/2f, dy=ev.getY()-getHeight()/2f;
                    float dead=Math.min(getWidth(),getHeight())*.14f;
                    boolean was=dirs[0]||dirs[1]||dirs[2]||dirs[3];
                    setDirs(dy<-dead,dy>dead,dx<-dead,dx>dead);
                    if(!was&&(dirs[0]||dirs[1]||dirs[2]||dirs[3]))vibrate();
                }else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL)
                    setDirs(false,false,false,false);
                return true;
            }
            if(def.id==-1){ if(act==MotionEvent.ACTION_DOWN){pressed=true;invalidate();menu();}
                else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL){pressed=false;invalidate();}
                return true; }
            if(def.id==-2){ if(act==MotionEvent.ACTION_DOWN){pressed=true;invalidate();doRewind();}
                else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL){pressed=false;invalidate();}
                return true; }
            if(act==MotionEvent.ACTION_DOWN){pressed=true;invalidate();
                input(def.id,true);vibrate();}
            else if(act==MotionEvent.ACTION_MOVE){
                boolean inside=ev.getX()>=-dp(18)&&ev.getX()<=getWidth()+dp(18)
                    &&ev.getY()>=-dp(18)&&ev.getY()<=getHeight()+dp(18);
                if(pressed!=inside){pressed=inside;invalidate();input(def.id,inside);}
            }
            else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL){
                pressed=false;invalidate();input(def.id,false);}
            return true;
        }
    }
    void savePad(Def d,float[] t){ prefs.edit()
        .putFloat(key()+"_x_"+d.name,t[0]).putFloat(key()+"_y_"+d.name,t[1])
        .putFloat(key()+"_s_"+d.name,t[2]).apply(); }
    void vibrate(){ Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);
        if(v!=null)v.vibrate(VibrationEffect.createOneShot(15,VibrationEffect.DEFAULT_AMPLITUDE)); }

    void startGame(){
        gameThread=new Thread(()->{
            long next=System.nanoTime();
            while(running){
                synchronized(LOCK){
                    if(pendingState!=null){ Native.unserialize(pendingState); pendingState=null; }
                    Native.runFrame();
                    if(speed>=2)Native.runFrame();
                    if(speed>=4){Native.runFrame();Native.runFrame();}
                    frameCount++;
                    if(frameCount%120==0){
                        byte[] s=Native.serialize();
                        if(s!=null){ rewind.addLast(s); while(rewind.size()>15)rewind.removeFirst(); }
                    }
                }
                view.postInvalidate();
                next+= (long)(16_666_667/Math.min(speed,1));
                long sleep=(next-System.nanoTime())/1_000_000;
                if(sleep>0) try{Thread.sleep(sleep);}catch(Exception ignored){}
                else next=System.nanoTime();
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
        new Thread(()->{ short[] buf=new short[4096];
            while(running){ int n=Native.drainAudio(buf);
                if(n>0&&!muted)audio.write(buf,0,n);
                else try{Thread.sleep(8);}catch(Exception ignored){} }
        }).start();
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
            float scale=Math.min((getWidth()-margin*2)/w,(getHeight()-margin*2)/h);
            float dw=w*scale,dh=h*scale,x=(getWidth()-dw)/2,y=(getHeight()-dh)/2;
            // marquesina de cabina si hay aire arriba
            if(y>dp(46)){
                marquee.setColor(skinC[2]); marquee.setTextSize(dp(20));
                marquee.setShadowLayer(dp(10),0,0,skinC[2]);
                cv.drawText("🍊 ORANGE ARCADE · "+MainActivity.base(rom).toUpperCase(Locale.ROOT),
                    getWidth()/2f,y-dp(16),marquee);
                marquee.clearShadowLayer();
            }
            // marco neón de la pantalla
            framePaint.setColor(skinC[6]); framePaint.setStrokeWidth(dp(3));
            framePaint.setShadowLayer(dp(14),0,0,skinC[6]);
            cv.drawRoundRect(x-dp(5),y-dp(5),x+dw+dp(5),y+dh+dp(5),dp(14),dp(14),framePaint);
            framePaint.clearShadowLayer();
            framePaint.setColor(Color.argb(200,0,0,0)); framePaint.setStrokeWidth(dp(2));
            cv.drawRoundRect(x-dp(2),y-dp(2),x+dw+dp(2),y+dh+dp(2),dp(10),dp(10),framePaint);
            paint.setFilterBitmap(shader!=4&&smooth);
            dest.set(x,y,x+dw,y+dh); cv.drawBitmap(bmp,null,dest,paint);
            if(shader>=1&&shader<=3){
                int ow=Math.round(dw),oh=Math.round(dh);
                if(overlay==null||ovW!=ow||ovH!=oh||ovShader!=shader){
                    overlay=makeOverlay(ow,oh); ovW=ow; ovH=oh; ovShader=shader; }
                cv.drawBitmap(overlay,x,y,null);
            }
        }
    }
    GradientDrawable roundD(int color,int radius,int stroke){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius);
        if(stroke!=0)g.setStroke(3,stroke); return g;
    }
    GradientDrawable gradD(int a,int b,int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        g.setCornerRadius(radius); return g;
    }
    void sheet(String title,String msg,String[] items,java.util.function.IntConsumer pick){
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv=new ScrollView(this);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int)dp(22),(int)dp(22),(int)dp(22),(int)dp(22));
        col.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView t=new TextView(this); t.setText(title); t.setTextColor(Color.WHITE);
        t.setTextSize(23); t.setTypeface(Typeface.DEFAULT_BOLD); col.addView(t);
        if(msg!=null){ TextView m=new TextView(this); m.setText(msg); m.setTextColor(skinC[4]);
            m.setTextSize(15); m.setPadding(0,(int)dp(10),0,(int)dp(10)); col.addView(m); }
        if(items!=null) for(int i=0;i<items.length;i++){ final int idx=i;
            Button b=new Button(this); b.setText(items[i]); b.setAllCaps(false);
            b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight((int)dp(54));
            b.setTextSize(16); b.setSingleLine(false); b.setPadding((int)dp(14),(int)dp(10),(int)dp(14),(int)dp(10));
            b.setBackground(roundD(skinC[1],(int)dp(18),skinC[2]));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.setMargins(0,(int)dp(5),0,(int)dp(5)); b.setLayoutParams(lp);
            b.setOnClickListener(v->{d.dismiss(); if(pick!=null)pick.accept(idx);});
            col.addView(b); }
        Button close=new Button(this); close.setText("Cerrar · seguir jugando"); close.setAllCaps(false);
        close.setTextColor(Color.WHITE); close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setMinHeight((int)dp(54)); close.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        close.setOnClickListener(v->d.dismiss()); col.addView(close);
        sv.addView(col); d.setContentView(sv);
        if(d.getWindow()!=null){ d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(-1,-2); }
        d.show();
    }
    void menu(){
        List<String> items=new ArrayList<>(Arrays.asList(
            "💾 Guardar estado","📂 Cargar estado","↶ Rewind (30 s)","🎮 Editar controles",
            "🧩 Cheats","⏩ Velocidad: "+speed+"x",muted?"🔊 Activar sonido":"🔇 Silenciar",
            "📺 Shader: "+Cabinet.SHADER_NAMES[shader],"🎨 Skin: "+Cabinet.SKIN_NAMES[prefs.getInt("skin",0)],
            "🏅 Registrar puntaje","📷 Captura","🔄 Reiniciar"));
        if(net!=null)items.add("👥 Resincronizar multijugador");
        items.add("Salir");
        String title=MainActivity.base(rom)+" · ARCADE"
            +(net==null?"":"\n"+net.statusLine());
        sheet(title,null,items.toArray(new String[0]),w->{
            String it=items.get(w);
            if(it.startsWith("💾"))slots(true);
            else if(it.startsWith("📂"))slots(false);
            else if(it.startsWith("↶"))doRewind();
            else if(it.startsWith("🎮"))editControls();
            else if(it.startsWith("🧩"))cheats();
            else if(it.startsWith("⏩")){speed=speed>=4?.5:speed*2;toast("Velocidad "+speed+"x");}
            else if(it.startsWith("🔊")||it.startsWith("🔇"))muted=!muted;
            else if(it.startsWith("📺"))shaderPicker();
            else if(it.startsWith("🎨"))skinPicker();
            else if(it.startsWith("🏅"))addScore();
            else if(it.startsWith("📷"))screenshot();
            else if(it.startsWith("🔄"))synchronized(LOCK){Native.reset();}
            else if(it.startsWith("👥")){ if(net!=null)net.requestResync(); toast("Resincronizando…"); }
            else finish();
        });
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
        box.setPadding((int)dp(22),(int)dp(22),(int)dp(22),(int)dp(22));
        box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView t=new TextView(this); t.setText("🏅 Puntaje · "+MainActivity.base(rom));
        t.setTextColor(Color.WHITE); t.setTextSize(21); t.setTypeface(Typeface.DEFAULT_BOLD); box.addView(t);
        box.addView(col);
        Button b=new Button(this); b.setText("Guardar"); b.setAllCaps(false);
        b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD); b.setMinHeight((int)dp(54));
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
        d.show();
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
                        if(s==null){toast("El núcleo no pudo guardar");return;}
                        writeAll(f,s); saveThumb(w+1); toast("Guardado slot "+(w+1)); }
                    else if(f.isFile()){ synchronized(LOCK){Native.unserialize(readAll(f));}
                        toast("Cargado slot "+(w+1)); }
                    else toast("Slot vacío");
                }catch(Exception e){toast("Error: "+e.getMessage());}
            });
    }
    void saveThumb(int slot){
        try{ if(view.bmp!=null) try(OutputStream o=new FileOutputStream(
            new File(stateDir(),slot+".png"))){view.bmp.compress(Bitmap.CompressFormat.PNG,100,o);} }
        catch(Exception ignored){}
    }
    void doRewind(){
        byte[] s=rewind.pollLast();
        if(s==null){toast("Rewind aún sin datos");return;}
        synchronized(LOCK){Native.unserialize(s);} toast("↶ Rewind");
    }
    void editControls(){
        editMode=true; toast("Arrastra botones · pellizca para tamaño · ☰ para terminar");
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        TextView t=new TextView(this); t.setText("Tamaño general"); col.addView(t);
        SeekBar size=new SeekBar(this); size.setMax(100); size.setMinimumHeight((int)dp(48));
        size.setProgress((int)(prefs.getFloat("pad_size",1)*50)); col.addView(size);
        TextView t2=new TextView(this); t2.setText("Opacidad"); col.addView(t2);
        SeekBar alpha=new SeekBar(this); alpha.setMax(100); alpha.setMinimumHeight((int)dp(48));
        alpha.setProgress((int)(prefs.getFloat("pad_alpha",.92f)*100)); col.addView(alpha);
        Dialog d=new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int)dp(22),(int)dp(22),(int)dp(22),(int)dp(22));
        box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
        TextView ttl=new TextView(this); ttl.setText("🎮 Editar controles");
        ttl.setTextColor(Color.WHITE); ttl.setTextSize(21); ttl.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(ttl); box.addView(col);
        Button ok=new Button(this); ok.setText("Listo"); ok.setAllCaps(false);
        ok.setTextColor(Color.WHITE); ok.setTypeface(Typeface.DEFAULT_BOLD); ok.setMinHeight((int)dp(54));
        ok.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
        ok.setOnClickListener(v->{editMode=false;
            prefs.edit().putFloat("pad_size",Math.max(.5f,size.getProgress()/50f))
                .putFloat("pad_alpha",Math.max(.2f,alpha.getProgress()/100f)).apply();
            buildPad(); d.dismiss();});
        box.addView(ok);
        Button reset=new Button(this); reset.setText("Restablecer posiciones"); reset.setAllCaps(false);
        reset.setTextColor(Color.WHITE); reset.setTypeface(Typeface.DEFAULT_BOLD); reset.setMinHeight((int)dp(50));
        reset.setBackground(roundD(skinC[1],(int)dp(24),skinC[2]));
        reset.setOnClickListener(v->{editMode=false;
            SharedPreferences.Editor e=prefs.edit();
            for(String k:new ArrayList<>(prefs.getAll().keySet()))
                if(k.startsWith(key()+"_"))e.remove(k);
            e.apply(); buildPad(); d.dismiss();});
        box.addView(reset);
        d.setContentView(box); d.setOnCancelListener(x->editMode=false);
        if(d.getWindow()!=null)d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.show();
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
    void cheats(){
        List<String> list=cheatList();
        String[] names=new String[list.size()+1];
        for(int i=0;i<list.size();i++)names[i]=(list.get(i).startsWith("!")?"○ ":"● ")+list.get(i).replaceFirst("^!","");
        names[list.size()]="＋ Agregar cheat";
        sheet("🧩 Cheats arcade","cheat.dat de MAME · ● activo · ○ apagado",names,w->{
                if(w==list.size()){
                    EditText e=new EditText(this); e.setHint("Nombre:: CÓDIGO");
                    e.setTextColor(Color.WHITE); e.setMinHeight((int)dp(52)); e.setTextSize(16);
                    Dialog dd=new Dialog(this); dd.requestWindowFeature(Window.FEATURE_NO_TITLE);
                    LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding((int)dp(22),(int)dp(22),(int)dp(22),(int)dp(22));
                    box.setBackground(gradD(skinC[1],skinC[0],(int)dp(28)));
                    TextView ttl=new TextView(this); ttl.setText("🧩 Nuevo cheat");
                    ttl.setTextColor(Color.WHITE); ttl.setTextSize(21);
                    ttl.setTypeface(Typeface.DEFAULT_BOLD); box.addView(ttl); box.addView(e);
                    Button add=new Button(this); add.setText("Agregar"); add.setAllCaps(false);
                    add.setTextColor(Color.WHITE); add.setTypeface(Typeface.DEFAULT_BOLD);
                    add.setMinHeight((int)dp(54)); add.setBackground(gradD(skinC[2],skinC[3],(int)dp(26)));
                    add.setOnClickListener(v->{
                        String v2=e.getText().toString().trim();
                        if(!v2.contains("::"))v2="Cheat:: "+v2;
                        list.add(v2); saveCheats(list); dd.dismiss(); cheats(); });
                    box.addView(add); dd.setContentView(box);
                    if(dd.getWindow()!=null)dd.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    dd.show();
                } else {
                    String c=list.get(w);
                    list.set(w,c.startsWith("!")?c.substring(1):"!"+c);
                    saveCheats(list); cheats();
                }
            });
    }
    void saveCheats(List<String> list){
        prefs.edit().putString("cheats_"+rom.getName(),String.join("\n",list)).apply();
        synchronized(LOCK){applyCheats();}
    }
    void screenshot(){
        try{
            File dir=new File(getExternalFilesDir(null),"capturas"); dir.mkdirs();
            File f=new File(dir,MainActivity.base(rom)+"-"+System.currentTimeMillis()+".png");
            try(OutputStream o=new FileOutputStream(f)){
                view.bmp.compress(Bitmap.CompressFormat.PNG,100,o); }
            toast("Captura: "+f.getAbsolutePath());
        }catch(Exception e){toast("Captura falló");}
    }
    static byte[] readAll(File f) throws IOException {
        try(InputStream in=new FileInputStream(f)){
            ByteArrayOutputStream b=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int n;
            while((n=in.read(buf))>0)b.write(buf,0,n); return b.toByteArray(); }
    }
    static void writeAll(File f,byte[] data) throws IOException {
        f.getParentFile().mkdirs();
        try(OutputStream o=new FileOutputStream(f)){o.write(data);}
    }
    void saveRam(){
        try{ byte[] s; synchronized(LOCK){s=Native.getSaveRam();}
            if(s!=null&&s.length>0)writeAll(new File(getFilesDir(),
                "saves/"+MainActivity.base(rom)+".sav"),s);
        }catch(Exception ignored){}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    @Override public boolean onKeyDown(int code,KeyEvent ev){
        Integer id=keyMap(code);
        if(id!=null){input(id,true);return true;}
        return super.onKeyDown(code,ev);
    }
    @Override public boolean onKeyUp(int code,KeyEvent ev){
        Integer id=keyMap(code);
        if(id!=null){input(id,false);return true;}
        return super.onKeyUp(code,ev);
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
    @Override protected void onPause(){
        super.onPause(); saveRam();
        long t=prefs.getLong("time_"+rom.getName(),0)+(System.currentTimeMillis()-startedAt);
        prefs.edit().putLong("time_"+rom.getName(),t).apply(); startedAt=System.currentTimeMillis();
    }
    @Override protected void onDestroy(){
        running=false; if(net!=null)net.stop(); saveRam();
        synchronized(LOCK){Native.unload();}
        if(audio!=null){audio.stop();audio.release();}
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c){
        super.onConfigurationChanged(c); buildPad();
        root.post(this::layoutPad); root.requestApplyInsets();
    }
}
