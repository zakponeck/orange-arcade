package com.zakponeck.orangearcade;

import android.graphics.*;
import android.media.*;
import android.view.Surface;
import java.io.*;
import java.util.zip.*;

/** MP4 (H.264) de la partida y artwork/bezel propio importado por el usuario. */
public class Extra {
    /** Busca artwork del juego: system/artwork/<juego>.png o primer PNG del ZIP. */
    public static Bitmap artwork(File filesDir, String base) {
        File dir = new File(filesDir, "system/artwork");
        for (String ext : new String[]{".png", ".jpg", ".jpeg", ".webp"}) {
            File f = new File(dir, base + ext);
            if (f.isFile()) { Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) return b; }
        }
        File zip = new File(dir, base + ".zip");
        if (!zip.isFile()) zip = new File(dir, "artwork.zip");
        if (zip.isFile()) try (ZipFile z = new ZipFile(zip)) {
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) { ZipEntry e = en.nextElement();
                String n = e.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".png") || n.endsWith(".jpg")) {
                    Bitmap b = BitmapFactory.decodeStream(z.getInputStream(e));
                    if (b != null) return b;
                } }
        } catch (Exception ignored) {}
        return null;
    }

    /** Grabador MP4 H.264 + AAC del juego. Si AAC falla, sigue solo video y lo marca. */
    public static class Mp4 {
        MediaCodec codec, audioCodec; MediaMuxer muxer; Surface surface;
        int track=-1, audioTrack=-1; boolean muxStarted, running, audioOk;
        long startPts; Thread drain, audioDrain;
        final java.util.List<Object[]> pending=new java.util.ArrayList<>();
        public boolean start(File out){ return start(out,48000); }
        public boolean start(File out,int sampleRate) {
            try {
                out.getParentFile().mkdirs();
                MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", 640, 480);
                fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                fmt.setInteger(MediaFormat.KEY_BIT_RATE, 2500000);
                fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
                fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                codec = MediaCodec.createEncoderByType("video/avc");
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface = codec.createInputSurface(); codec.start();
                muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try{
                    MediaFormat af=MediaFormat.createAudioFormat("audio/mp4a-latm",
                        Math.max(8000,sampleRate),2);
                    af.setInteger(MediaFormat.KEY_AAC_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                    af.setInteger(MediaFormat.KEY_BIT_RATE,128000);
                    af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,16384);
                    audioCodec=MediaCodec.createEncoderByType("audio/mp4a-latm");
                    audioCodec.configure(af,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                    audioCodec.start(); audioOk=true;
                }catch(Exception e){ audioOk=false; }
                running = true; startPts = System.nanoTime();
                drain = new Thread(this::drainLoop); drain.start();
                if(audioOk){audioDrain=new Thread(this::audioLoop);audioDrain.start();}
                return true;
            } catch (Exception e) { stop(); return false; }
        }
        public boolean hasAudio(){return audioOk;}
        public void audio(short[] pcm,int count){
            if(!running||!audioOk||audioCodec==null||count<=0)return;
            try{
                int idx=audioCodec.dequeueInputBuffer(0); if(idx<0)return;
                java.nio.ByteBuffer in=audioCodec.getInputBuffer(idx); in.clear();
                int n=Math.min(count,in.capacity()/2);
                in.asShortBuffer().put(pcm,0,n);
                audioCodec.queueInputBuffer(idx,0,n*2,(System.nanoTime()-startPts)/1000,0);
            }catch(Exception ignored){}
        }
        synchronized void writeSample(int tr,java.nio.ByteBuffer buf,MediaCodec.BufferInfo info){
            if(tr<0)return;
            java.nio.ByteBuffer copy=java.nio.ByteBuffer.allocate(Math.max(1,info.size));
            java.nio.ByteBuffer dup=buf.duplicate(); dup.position(info.offset); dup.limit(info.offset+info.size);
            copy.put(dup); copy.flip();
            MediaCodec.BufferInfo ci=new MediaCodec.BufferInfo();
            ci.set(0,info.size,info.presentationTimeUs,info.flags);
            if(muxStarted){try{muxer.writeSampleData(tr,copy,ci);}catch(Exception ignored){}}
            else if(pending.size()<600)pending.add(new Object[]{tr,copy,ci});
        }
        synchronized void maybeStartMuxer(){
            if(muxStarted||track<0||(audioOk&&audioTrack<0))return;
            try{muxer.start();muxStarted=true;
                for(Object[] x:pending)try{muxer.writeSampleData((Integer)x[0],
                    (java.nio.ByteBuffer)x[1],(MediaCodec.BufferInfo)x[2]);}catch(Exception ignored){}
                pending.clear();
            }catch(Exception ignored){}
        }
        public void frame(Bitmap bmp) {
            if (!running || bmp == null || surface == null) return;
            try {
                Canvas c = surface.lockCanvas(null);
                c.drawColor(Color.BLACK);
                float sc = Math.min(640f / bmp.getWidth(), 480f / bmp.getHeight());
                float w = bmp.getWidth() * sc, h = bmp.getHeight() * sc;
                c.drawBitmap(bmp, null, new RectF((640 - w) / 2, (480 - h) / 2,
                    (640 + w) / 2, (480 + h) / 2), new Paint(Paint.FILTER_BITMAP_FLAG));
                surface.unlockCanvasAndPost(c);
            } catch (Exception ignored) {}
        }
        void drainLoop() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            try {
                while (true) {
                    int idx = codec.dequeueOutputBuffer(info, 10000);
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.getOutputFormat()); maybeStartMuxer();
                    } else if (idx >= 0) {
                        java.nio.ByteBuffer buf = codec.getOutputBuffer(idx);
                        if (buf != null && info.size > 0
                                && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            info.presentationTimeUs = Math.max(0,(System.nanoTime() - startPts) / 1000);
                            writeSample(track,buf,info);
                        }
                        boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        codec.releaseOutputBuffer(idx, false);
                        if (eos) break;
                    } else if (!running) break;
                }
            } catch (Exception ignored) {}
            finishMuxer();
        }
        void audioLoop(){
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            try{
                while(true){
                    int idx=audioCodec.dequeueOutputBuffer(info,10000);
                    if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                        audioTrack=muxer.addTrack(audioCodec.getOutputFormat());maybeStartMuxer();
                    }else if(idx>=0){
                        java.nio.ByteBuffer buf=audioCodec.getOutputBuffer(idx);
                        if(buf!=null&&info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0)
                            writeSample(audioTrack,buf,info);
                        boolean eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                        audioCodec.releaseOutputBuffer(idx,false); if(eos)break;
                    }else if(!running)break;
                }
            }catch(Exception ignored){}
            try{audioCodec.stop();audioCodec.release();}catch(Exception ignored){}
        }
        synchronized void finishMuxer(){
            if(!muxStarted&&track>=0){audioOk=false;maybeStartMuxer();}
            try { if (muxStarted) muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
            try { codec.stop(); codec.release(); } catch (Exception ignored) {}
            try { surface.release(); } catch (Exception ignored) {}
        }
        public void stop() {
            if (!running) return; running = false;
            try { codec.signalEndOfInputStream(); } catch (Exception ignored) {}
            try {
                int idx=audioCodec.dequeueInputBuffer(10000);
                if(idx>=0)audioCodec.queueInputBuffer(idx,0,0,
                    (System.nanoTime()-startPts)/1000,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            } catch (Exception ignored) {}
            try { if (audioDrain != null) audioDrain.join(2000); } catch (Exception ignored) {}
            try { if (drain != null) drain.join(3000); } catch (Exception ignored) {}
        }
    }

    /** GIF animado 320x240, paleta 3-3-2 y LZW propio; sin librerías. */
    public static boolean writeGif(File out,java.util.List<Bitmap> frames,int delayCs){
        if(frames==null||frames.isEmpty())return false;
        try{
            out.getParentFile().mkdirs();
            try(OutputStream o=new BufferedOutputStream(new FileOutputStream(out))){
                o.write("GIF89a".getBytes("US-ASCII"));
                writeShort(o,320);writeShort(o,240);o.write(0xF7);o.write(0);o.write(0);
                for(int i=0;i<256;i++){o.write(((i>>5)&7)*255/7);o.write(((i>>2)&7)*255/7);o.write((i&3)*255/3);}
                o.write(0x21);o.write(0xFF);o.write(11);o.write("NETSCAPE2.0".getBytes("US-ASCII"));
                o.write(3);o.write(1);writeShort(o,0);o.write(0);
                for(Bitmap src:frames){
                    Bitmap b=Bitmap.createScaledBitmap(src,320,240,true);
                    int[] px=new int[320*240];b.getPixels(px,0,320,0,0,320,240);
                    byte[] idx=new byte[px.length];
                    for(int i=0;i<px.length;i++){int c=px[i];
                        idx[i]=(byte)((((c>>16)&255)>>5)<<5|(((c>>8)&255)>>5)<<2|((c&255)>>6));}
                    o.write(0x21);o.write(0xF9);o.write(4);o.write(0);writeShort(o,delayCs);o.write(0);o.write(0);
                    o.write(0x2C);writeShort(o,0);writeShort(o,0);writeShort(o,320);writeShort(o,240);o.write(0);
                    o.write(8); writeLzw(o,idx); o.write(0);
                    if(b!=src)b.recycle();
                }
                o.write(0x3B); return true;
            }
        }catch(Exception e){return false;}
    }
    static void writeShort(OutputStream o,int v)throws IOException{o.write(v&255);o.write((v>>8)&255);}
    static void writeLzw(OutputStream o,byte[] data)throws IOException{
        java.util.Map<String,Integer> dict=new java.util.HashMap<>();
        for(int i=0;i<256;i++)dict.put(String.valueOf((char)i),i);
        int next=258,codeSize=9; String cur="";
        java.io.ByteArrayOutputStream packed=new java.io.ByteArrayOutputStream();
        int bitBuf=0,bitCount=0;
        // clear code 256
        int[] codes=new int[data.length+2];int nc=0;codes[nc++]=256;
        for(byte bb:data){
            String ch=String.valueOf((char)(bb&255)), joined=cur+ch;
            if(dict.containsKey(joined))cur=joined;
            else{
                codes[nc++]=dict.get(cur);
                if(next<4096)dict.put(joined,next++);
                else{dict.clear();for(int i=0;i<256;i++)dict.put(String.valueOf((char)i),i);next=258;codes[nc++]=256;}
                cur=ch;
            }
        }
        if(!cur.isEmpty())codes[nc++]=dict.get(cur);
        codes[nc++]=257;
        int dictSize=258;codeSize=9;
        for(int i=0;i<nc;i++){
            int code=codes[i];
            bitBuf|=code<<bitCount;bitCount+=codeSize;
            while(bitCount>=8){packed.write(bitBuf&255);bitBuf>>>=8;bitCount-=8;}
            if(code==256){dictSize=258;codeSize=9;}
            else if(i>0&&codes[i-1]!=256){
                dictSize++;
                if(dictSize>(1<<codeSize)&&codeSize<12)codeSize++;
            }
        }
        if(bitCount>0)packed.write(bitBuf&255);
        byte[] all=packed.toByteArray();
        for(int off=0;off<all.length;off+=255){
            int n=Math.min(255,all.length-off);o.write(n);o.write(all,off,n);
        }
    }
}
