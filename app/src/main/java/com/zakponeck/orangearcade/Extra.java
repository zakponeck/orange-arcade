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

    /** Grabador MP4 10 s a ~30 fps desde los bitmaps del juego (sin audio). */
    public static class Mp4 {
        MediaCodec codec; MediaMuxer muxer; Surface surface;
        int track = -1; boolean muxStarted, running;
        long startPts; Thread drain;
        public boolean start(File out) {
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
                surface = codec.createInputSurface();
                codec.start();
                muxer = new MediaMuxer(out.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                running = true; startPts = System.nanoTime();
                drain = new Thread(this::drainLoop); drain.start();
                return true;
            } catch (Exception e) { stop(); return false; }
        }
        public void frame(Bitmap bmp) {
            if (!running || bmp == null || surface == null) return;
            try {
                Canvas c = surface.lockCanvas(null);
                c.drawColor(Color.BLACK);
                float sc = Math.min(640f / bmp.getWidth(), 480f / bmp.getHeight());
                float w = bmp.getWidth() * sc, h = bmp.getHeight() * sc;
                c.drawBitmap(bmp, null, new RectF((640 - w) / 2, (480 - h) / 2,
                    (640 + w) / 2, (480 + h) / 2),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
                surface.unlockCanvasAndPost(c);
            } catch (Exception ignored) {}
        }
        void drainLoop() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            try {
                while (running || true) {
                    int idx = codec.dequeueOutputBuffer(info, 10000);
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.getOutputFormat());
                        muxer.start(); muxStarted = true;
                    } else if (idx >= 0) {
                        java.nio.ByteBuffer buf = codec.getOutputBuffer(idx);
                        if (buf != null && info.size > 0 && muxStarted
                                && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            info.presentationTimeUs = (System.nanoTime() - startPts) / 1000;
                            muxer.writeSampleData(track, buf, info);
                        }
                        boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        codec.releaseOutputBuffer(idx, false);
                        if (eos) break;
                    }
                    if (!running && idx < 0) break;
                }
            } catch (Exception ignored) {}
            try { if (muxStarted) muxer.stop(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
            try { codec.stop(); codec.release(); } catch (Exception ignored) {}
            try { surface.release(); } catch (Exception ignored) {}
        }
        public void stop() {
            if (!running) return; running = false;
            try { codec.signalEndOfInputStream(); } catch (Exception ignored) {}
            try { if (drain != null) drain.join(3000); } catch (Exception ignored) {}
        }
    }
}
