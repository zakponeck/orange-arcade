package com.zakponeck.orangearcade;

import android.graphics.Color;

/** Skins de cabina y shaders de pantalla de Orange Arcade (diseño propio). */
public class Cabinet {
    public static final String[] SKIN_NAMES = {
        "🍊 Naranja Neón", "🖤 Negro Carbono", "🔴 Rojo Retro",
        "🌌 Azul Galaxia", "💚 Verde Matrix", "🟣 Violeta Arcade"};
    // bg, card, accent, accent2, cream, muted, frame
    public static final int[][] SKINS = {
        {Color.rgb(26,16,10),  Color.rgb(46,28,16),  Color.rgb(255,122,26), Color.rgb(255,170,60),
         Color.rgb(255,240,224), Color.rgb(255,196,150), Color.rgb(255,122,26)},
        {Color.rgb(10,10,12),  Color.rgb(28,28,34),  Color.rgb(255,140,40), Color.rgb(255,190,90),
         Color.rgb(245,245,248), Color.rgb(185,190,205), Color.rgb(255,140,40)},
        {Color.rgb(28,8,10),   Color.rgb(52,18,22),  Color.rgb(255,62,72),  Color.rgb(255,150,90),
         Color.rgb(255,238,232), Color.rgb(255,190,180), Color.rgb(255,62,72)},
        {Color.rgb(8,12,34),   Color.rgb(20,30,64),  Color.rgb(64,160,255), Color.rgb(150,210,255),
         Color.rgb(232,244,255), Color.rgb(170,200,255), Color.rgb(64,160,255)},
        {Color.rgb(6,22,14),   Color.rgb(14,44,28),  Color.rgb(48,230,130), Color.rgb(160,255,200),
         Color.rgb(232,255,240), Color.rgb(170,240,200), Color.rgb(48,230,130)},
        {Color.rgb(22,10,36),  Color.rgb(42,22,66),  Color.rgb(190,100,255),Color.rgb(255,170,240),
         Color.rgb(248,238,255), Color.rgb(220,190,255), Color.rgb(190,100,255)},
    };
    public static final String[] SHADER_NAMES = {
        "Suave (sin shader)", "📺 CRT (scanlines + rejilla + viñeta)",
        "🔲 LCD (rejilla de píxeles)", "〰 Scanlines suaves", "👾 Píxel perfecto",
        "🌀 Curvatura CRT (pantalla curva)", "🟢 Fósforo verde (monocromo)",
        "🌈 Neón (color vivo + brillo)", "🧱 Scale2x (píxel nítido x2)", "〰 Scanlines verticales"};
    public static int[] skin(int i) { return SKINS[Math.max(0, Math.min(SKINS.length - 1, i))]; }
}
