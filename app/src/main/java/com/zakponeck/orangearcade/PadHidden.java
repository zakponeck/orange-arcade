package com.zakponeck.orangearcade;

/** Lógica pura de ocultar/mostrar botones táctiles uno por uno (v1.6.4).
 *  Sin Android para poder probarla en JVM (tests/ArcadeLogicTest.java).
 *  El ámbito (scope) es el mismo que posiciones/tamaños: perfil solo para
 *  este juego si está activo, si no global por botones+orientación. */
public final class PadHidden {
    private PadHidden(){}

    /** Clave de preferencia del oculto; distinta de _x_/_y_/_s_ para que
     *  mostrar el botón conserve su posición y tamaño guardados. */
    public static String prefKey(String scope,String name){
        return scope+"_h_"+name;
    }

    /** El ☰ (id -1) nunca se oculta: es la puerta al menú para mostrar
     *  los demás botones. Todo lo demás (D-PAD, A/B/X/Y/L/R, COIN, START,
     *  ↶, P1/P2, BURST y la palanca derecha) sí. */
    public static boolean hideable(int id){ return id!=-1; }

    /** Botones ocultables según inventario real, en orden de la lista.
     *  sixButtons añade Y/X/L/R; doubleStick (preset doble palanca)
     *  añade R-STICK. El ☰ no aparece: siempre visible. */
    public static String[] hideableNames(boolean sixButtons,boolean doubleStick){
        java.util.List<String> n=new java.util.ArrayList<>(java.util.Arrays.asList(
            "D-PAD","B","A","COIN","START","↶","P1/P2","BURST"));
        if(sixButtons){ n.add("Y"); n.add("X"); n.add("L"); n.add("R"); }
        if(doubleStick)n.add("R-STICK");
        return n.toArray(new String[0]);
    }
}
