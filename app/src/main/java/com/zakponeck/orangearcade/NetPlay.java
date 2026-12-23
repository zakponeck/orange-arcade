package com.zakponeck.orangearcade;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Multijugador WiFi local de 2 jugadores (misma red, sin servidor).
 *
 * Cómo funciona, sin humo: cada teléfono corre el mismo juego con su propio
 * ZIP. Las entradas del otro jugador viajan por UDP (~30 veces/s). El anfitrión
 * (P1) manda además una foto completa del estado por TCP al entrar el invitado,
 * cada 20 s y cuando el invitado pide resync; así se corrige cualquier desync.
 * No es rollback tipo GGPO: si la red se cae o los juegos se separan mucho,
 * verás un salto al resincronizar. Misma ROM y misma versión en ambos.
 */
public class NetPlay {
    public interface Host {
        int localMask();
        void remoteMask(int mask);
        byte[] snapshot();
        void applySnapshot(byte[] state);
        void status(String text);
        // Rollback: entradas con frame + historial (por defecto, sin rollback)
        default int localFrame(){ return 0; }
        default int localMaskAt(int frame){ return localMask(); }
        default void remoteFrameInput(int frame,int mask){}
        default int snapshotFrame(){ return 0; }
        default void applySnapshotFrame(byte[] state,int frame){ applySnapshot(state); }
    }
    public static final int UDP_PORT = 47777, DISCOVERY_PORT = 47778, TCP_PORT = 47779;
    final Host host; final boolean isHost; final String code, game;
    volatile boolean alive = true, peerSeen = false;
    volatile long lastPeer = 0, pingMs = -1;
    volatile InetAddress peer; volatile int peerPort = UDP_PORT;
    DatagramSocket udp; ServerSocket tcpServer; Socket tcp;
    OutputStream tcpOut; int seq = 0;

    public NetPlay(Host h, boolean isHost, String code, String game) {
        this.host = h; this.isHost = isHost; this.code = code == null ? "" : code; this.game = game;
    }

    public static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
            }
        } catch (Exception ignored) {}
        return "—";
    }

    public void startHost() {
        new Thread(() -> {
            try {
                udp = new DatagramSocket(null);
                udp.setReuseAddress(true); udp.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), UDP_PORT));
                tcpServer = new ServerSocket(TCP_PORT, 50, InetAddress.getByName("0.0.0.0"));
                host.status("👥 Sala " + code + " · IP " + localIp() + " · esperando P2…");
                new Thread(this::broadcastLoop).start();
                new Thread(this::recvLoop).start();
                new Thread(this::sendLoop).start();
                new Thread(this::syncLoop).start();
                new Thread(this::tcpHostInputLoop).start();
                while (alive) {
                    Socket s = tcpServer.accept();
                    synchronized (this) { if (tcp != null) try { tcp.close(); } catch (Exception ignored) {}
                        tcp = s; tcpOut = new BufferedOutputStream(s.getOutputStream()); }
                    new Thread(() -> tcpGuestReader(s)).start();
                    sendSnapshot(); // estado inicial para el invitado
                }
            } catch (Exception e) { if (alive) host.status("👥 Multijugador falló: " + e.getMessage()); }
        }).start();
    }

    public void startGuest(String ip) {
        new Thread(() -> {
            try {
                peer = InetAddress.getByName(ip); peerPort = UDP_PORT;
                udp = new DatagramSocket(); udp.setBroadcast(true);
                host.status("👥 Conectando a " + ip + " como P2…");
                new Thread(this::recvLoop).start();
                new Thread(this::sendLoop).start();
                // saludo hasta que el anfitrión responda
                new Thread(() -> { while (alive && !peerSeen) {
                    sendText("H" + code + "|" + game); sleep(900); } }).start();
                // canal TCP: estados del anfitrión + entradas/saludo del invitado
                // (respaldo si la WiFi bloquea UDP; reintenta solo)
                while (alive) {
                    try {
                        tcp = new Socket(); tcp.connect(new InetSocketAddress(peer, TCP_PORT), 4000);
                        synchronized (this) { tcpOut = new BufferedOutputStream(tcp.getOutputStream()); }
                        DataOutputStream out = new DataOutputStream(tcpOut);
                        synchronized (this) { out.writeByte('H'); out.writeUTF(code + "|" + game); out.flush(); }
                        new Thread(this::tcpSendLoop).start();
                        DataInputStream in = new DataInputStream(new BufferedInputStream(tcp.getInputStream()));
                        while (alive) {
                            int type = in.readByte();
                            if (type == 'S') {
                                int sframe = in.readInt();
                                int len = in.readInt();
                                if (len <= 0 || len > 32 * 1024 * 1024) break;
                                byte[] data = new byte[len]; in.readFully(data);
                                host.applySnapshotFrame(data, sframe);
                                host.status("👥 P2 conectado · estado sincronizado ✓");
                            } else if (type == 'W') {
                                peerSeen = true; lastPeer = System.currentTimeMillis();
                                host.status("👥 P2 conectado · esperando estado…");
                            } else if (type == 'E') {
                                host.status("👥 " + in.readUTF());
                            } else if (type == 'I') {
                                peerSeen = true; lastPeer = System.currentTimeMillis();
                                host.remoteMask(in.readInt());
                            } else if (type == 'Q') {
                                pingMs = Math.max(0, System.currentTimeMillis() - in.readLong());
                            }
                        }
                    } catch (Exception e) { sleep(2000); }
                }
            } catch (Exception e) { if (alive) host.status("👥 Multijugador falló: " + e.getMessage()); }
        }).start();
    }

    void broadcastLoop() {
        try {
            DatagramSocket bs = new DatagramSocket(); bs.setBroadcast(true);
            byte[] msg = ("ORANGE1|" + code + "|" + game + "|" + UDP_PORT).getBytes(StandardCharsets.UTF_8);
            InetAddress all = InetAddress.getByName("255.255.255.255");
            while (alive) {
                try { bs.send(new DatagramPacket(msg, msg.length, all, DISCOVERY_PORT)); } catch (Exception ignored) {}
                sleep(1000);
            }
            bs.close();
        } catch (Exception ignored) {}
    }

    void recvLoop() {
        byte[] buf = new byte[2048];
        while (alive) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udp.receive(p);
                lastPeer = System.currentTimeMillis();
                byte type = p.getData()[0];
                if (type == 'H' && isHost) {
                    String body = new String(p.getData(), 1, p.getLength() - 1, StandardCharsets.UTF_8);
                    String[] parts = body.split("\\|", 2);
                    if (!code.isEmpty() && parts.length > 0 && !parts[0].isEmpty() && !parts[0].equals(code)) {
                        sendTextTo("E|código de sala incorrecto", p.getAddress(), p.getPort()); continue;
                    }
                    if (parts.length > 1 && !parts[1].equals(game)) {
                        sendTextTo("E|el anfitrión juega " + game + ", abre ese mismo juego",
                                p.getAddress(), p.getPort()); continue;
                    }
                    peer = p.getAddress(); peerPort = p.getPort();
                    if (!peerSeen) { peerSeen = true; host.status("👥 P2 conectado · ¡a jugar!"); sendSnapshot(); }
                    sendText("W");
                } else if (type == 'W' && !isHost) {
                    if (!peerSeen) { peerSeen = true; host.status("👥 P2 conectado · esperando estado…"); }
                } else if (type == 'E') {
                    host.status("👥 " + new String(p.getData(), 1, p.getLength() - 1, StandardCharsets.UTF_8));
                } else if (type == 'I' && p.getLength() >= 5) {
                    if (isHost) { peer = p.getAddress(); peerPort = p.getPort(); }
                    peerSeen = true;
                    int mask = ((p.getData()[1] & 255) << 24) | ((p.getData()[2] & 255) << 16)
                             | ((p.getData()[3] & 255) << 8) | (p.getData()[4] & 255);
                    host.remoteMask(mask);
                } else if (type == 'F' && p.getLength() >= 6) {
                    peerSeen = true; int count = p.getData()[1] & 255;
                    for (int i = 0; i < count && 2 + i * 8 + 8 <= p.getLength(); i++) {
                        int off = 2 + i * 8, fr = 0, mk = 0;
                        for (int j = 0; j < 4; j++) fr = (fr << 8) | (p.getData()[off + j] & 255);
                        for (int j = 0; j < 4; j++) mk = (mk << 8) | (p.getData()[off + 4 + j] & 255);
                        host.remoteFrameInput(fr, mk);
                    }
                } else if (type == 'P' && p.getLength() >= 9) {
                    byte[] pong = new byte[9]; pong[0] = 'Q';
                    System.arraycopy(p.getData(), 1, pong, 1, 8);
                    sendRawTo(pong, p.getAddress(), p.getPort());
                } else if (type == 'Q' && p.getLength() >= 9) {
                    long t = 0; for (int i = 1; i < 9; i++) t = (t << 8) | (p.getData()[i] & 255L);
                    pingMs = Math.max(0, System.currentTimeMillis() - t);
                } else if (type == 'R' && isHost) {
                    sendSnapshot();
                }
            } catch (Exception e) { if (!alive) return; sleep(100); }
        }
    }

    void sendLoop() {
        int tick = 0;
        while (alive) {
            try {
                if (peer != null && peerSeen) {
                    int mask = host.localMask();
                    byte[] pkt = {(byte) 'I', (byte) (mask >> 24), (byte) (mask >> 16),
                                  (byte) (mask >> 8), (byte) mask};
                    sendRaw(pkt);
                    sendFrameInputs();
                    if (++tick % 30 == 0) { // ping cada ~1 s
                        long t = System.currentTimeMillis(); byte[] ping = new byte[9]; ping[0] = 'P';
                        for (int i = 8; i >= 1; i--) { ping[i] = (byte) t; t >>= 8; }
                        sendRaw(ping);
                    }
                    if (System.currentTimeMillis() - lastPeer > 6000 && peerSeen) {
                        peerSeen = false; host.remoteMask(0);
                        host.status(isHost ? "👥 P2 se desconectó · sala " + code + " sigue abierta"
                                           : "👥 Sin respuesta del anfitrión…");
                    }
                }
            } catch (Exception ignored) {}
            sleep(33);
        }
    }

    void syncLoop() { // anfitrión: foto de estado periódica anti-desync
        while (alive) { sleep(20000); if (alive && peerSeen) sendSnapshot(); }
    }

    public void requestResync() {
        if (isHost) sendSnapshot();
        else { sendText("R");
            try { synchronized (this) { if (tcpOut != null) {
                DataOutputStream o = new DataOutputStream(tcpOut);
                o.writeByte('R'); o.flush(); } } } catch (Exception ignored) {} }
    }

    /** Anfitrión: lee saludo/entradas/resync del invitado por TCP. */
    void tcpGuestReader(Socket s) {
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            while (alive) {
                int type = in.readByte();
                lastPeer = System.currentTimeMillis();
                if (type == 'H') {
                    String[] parts = in.readUTF().split("\\|", 2);
                    if (!code.isEmpty() && parts.length > 0 && !parts[0].isEmpty() && !parts[0].equals(code)) {
                        tcpWrite('E', "código de sala incorrecto"); continue;
                    }
                    if (parts.length > 1 && !parts[1].equals(game)) {
                        tcpWrite('E', "el anfitrión juega " + game + ", abre ese mismo juego"); continue;
                    }
                    if (!peerSeen) { peerSeen = true; host.status("👥 P2 conectado · ¡a jugar!"); }
                    tcpWrite('W', null); sendSnapshot();
                } else if (type == 'I') {
                    peerSeen = true; host.remoteMask(in.readInt());
                } else if (type == 'R') {
                    sendSnapshot();
                } else if (type == 'P') {
                    long t = in.readLong();
                    synchronized (this) { if (tcpOut != null) {
                        DataOutputStream o = new DataOutputStream(tcpOut);
                        o.writeByte('Q'); o.writeLong(t); o.flush(); } }
                }
            }
        } catch (Exception ignored) {}
    }
    void tcpWrite(int type, String msg) {
        try { synchronized (this) { if (tcpOut == null) return;
            DataOutputStream o = new DataOutputStream(tcpOut);
            o.writeByte(type); if (msg != null) o.writeUTF(msg); o.flush(); } }
        catch (Exception ignored) {}
    }
    /** Invitado: entradas por TCP (respaldo de UDP) + ping. */
    void tcpSendLoop() {
        int tick = 0;
        while (alive && tcp != null && !tcp.isClosed()) {
            try {
                synchronized (this) {
                    if (tcpOut == null) return;
                    DataOutputStream o = new DataOutputStream(tcpOut);
                    o.writeByte('I'); o.writeInt(host.localMask());
                    if (++tick % 30 == 0) { o.writeByte('P'); o.writeLong(System.currentTimeMillis()); }
                    o.flush();
                }
            } catch (Exception e) { return; }
            sleep(33);
        }
    }
    /** Anfitrión: también manda sus entradas por TCP como respaldo. */
    void tcpHostInputLoop() {
        while (alive) {
            if (peerSeen && tcpOut != null) {
                try { synchronized (this) {
                    DataOutputStream o = new DataOutputStream(tcpOut);
                    o.writeByte('I'); o.writeInt(host.localMask()); o.flush(); } }
                catch (Exception ignored) {}
            }
            sleep(33);
        }
    }

    void sendFrameInputs() {
        try {
            int cur = host.localFrame(); if (cur <= 0) return;
            int count = Math.min(12, cur);
            byte[] pkt = new byte[2 + count * 8]; pkt[0] = 'F'; pkt[1] = (byte) count;
            for (int i = 0; i < count; i++) {
                int fr = cur - count + 1 + i, mk = host.localMaskAt(fr), off = 2 + i * 8;
                for (int j = 3; j >= 0; j--) { pkt[off + j] = (byte) fr; fr >>= 8; }
                for (int j = 3; j >= 0; j--) { pkt[off + 4 + j] = (byte) mk; mk >>= 8; }
            }
            sendRaw(pkt);
        } catch (Exception ignored) {}
    }
    void sendSnapshot() {
        new Thread(() -> {
            try {
                byte[] state = host.snapshot();
                if (state == null || state.length == 0) return;
                synchronized (this) {
                    if (tcpOut == null) return;
                    DataOutputStream out = new DataOutputStream(tcpOut);
                    out.writeByte('S'); out.writeInt(host.snapshotFrame());
                    out.writeInt(state.length); out.write(state); out.flush();
                }
            } catch (Exception ignored) {}
        }).start();
    }

    void sendText(String s) { if (peer != null) sendTextTo(s, peer, peerPort); }
    void sendTextTo(String s, InetAddress a, int port) {
        sendRawTo(s.getBytes(StandardCharsets.UTF_8), a, port);
    }
    void sendRaw(byte[] b) { if (peer != null) sendRawTo(b, peer, peerPort); }
    void sendRawTo(byte[] b, InetAddress a, int port) {
        try { if (udp != null) udp.send(new DatagramPacket(b, b.length, a, port)); }
        catch (Exception ignored) {}
    }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (Exception ignored) {} }

    public String statusLine() {
        String who = isHost ? "P1 (anfitrión) · sala " + code : "P2 (invitado)";
        return "👥 " + who + (peerSeen ? " · conectado" + (pingMs >= 0 ? " · " + pingMs + " ms" : "")
                                       : " · esperando…");
    }

    public void stop() {
        alive = false;
        try { if (udp != null) udp.close(); } catch (Exception ignored) {}
        try { if (tcp != null) tcp.close(); } catch (Exception ignored) {}
        try { if (tcpServer != null) tcpServer.close(); } catch (Exception ignored) {}
    }

    /** Busca una sala por código en la WiFi local. Devuelve {ip, juego} o null. */
    public static String[] discover(String wantCode, int timeoutMs) {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket(null); s.setReuseAddress(true);
            s.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), DISCOVERY_PORT));
            s.setSoTimeout(1000);
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    s.receive(p);
                    String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                    String[] parts = msg.split("\\|");
                    if (parts.length >= 3 && parts[0].equals("ORANGE1") && parts[1].equals(wantCode))
                        return new String[]{p.getAddress().getHostAddress(), parts[2]};
                } catch (SocketTimeoutException ignored) {}
            }
        } catch (Exception ignored) {
        } finally { if (s != null) s.close(); }
        return null;
    }
}
