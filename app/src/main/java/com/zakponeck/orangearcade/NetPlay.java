package com.zakponeck.orangearcade;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * Multijugador WiFi/VPN de 2 a 4 jugadores, sin servidor central.
 * Cada teléfono simula el mismo juego con su propio ZIP. El anfitrión (P1)
 * reparte los puestos P2-P4, reenvía las entradas de cada invitado a los
 * demás y manda fotos de estado por TCP al entrar/reconectar, cada 20 s y
 * al pedir resync. Entradas con frame + predicción + re-simulación local
 * (rollback propio de Orange Arcade, no GGPO). Misma ROM y versión en todos.
 * Por internet solo con VPN (misma red virtual) o puertos reenviados;
 * CGNAT puede impedir la conexión directa.
 */
public class NetPlay {
    public interface Host {
        int localMask();
        void remoteMask(int player, int mask);
        byte[] snapshot();
        void applySnapshot(byte[] state);
        void status(String text);
        default int localFrame(){ return 0; }
        default int localMaskAt(int frame){ return localMask(); }
        default void remoteFrameInput(int player,int frame,int mask){}
        default int snapshotFrame(){ return 0; }
        default void applySnapshotFrame(byte[] state,int frame){ applySnapshot(state); }
        default void assignedPlayer(int player){}
        default void chat(int player,String text){}
    }
    public static final int UDP_PORT=47777, DISCOVERY_PORT=47778, TCP_PORT=47779;
    public static final int PROTOCOL=3; // 3: salas con nombre y contraseña
    public static final String APP_VERSION="1.6.0"; // informativa en invitaciones; compatibilidad = PROTOCOL

    static class Peer{
        int player; InetAddress addr; int udpPort=UDP_PORT;
        Socket tcp; OutputStream out;
        volatile long last=0, ping=-1; volatile boolean seen=false;
        Peer(int p,InetAddress a){player=p;addr=a;}
    }

    final Host host; final boolean isHost; final String code, game;
    String roomName="", roomPassHash=""; // nombre visible y hash de contraseña (nunca en claro por red)
    public void setRoom(String name,String password){
        roomName=name==null?"":name.replace("|"," ").trim();
        if(roomName.length()>32)roomName=roomName.substring(0,32);
        roomPassHash=hashPass(code,password);
    }
    public boolean locked(){ return !roomPassHash.isEmpty(); }
    public void setSpectator(boolean v){spectator=v;if(v)localPlayer=9;}
    public void setInputDelay(int frames){inputDelay=ArcadePlus.clampDelay(frames);}
    public boolean isSpectator(){return spectator;}
    static String hashPass(String code,String password){
        if(password==null||password.isEmpty())return "";
        try{
            byte[] d=java.security.MessageDigest.getInstance("SHA-256")
                .digest((code+"|orange|"+password).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb=new StringBuilder();
            for(byte b:d)sb.append(String.format(Locale.ROOT,"%02x",b));
            return sb.toString();
        }catch(Exception e){ return ""; }
    }
    volatile int capacity, localPlayer; volatile boolean spectator=false; volatile int inputDelay=2;
    volatile boolean alive=true, peerSeen=false;
    volatile long lastPeer=0, pingMs=-1;
    final Map<Integer,Peer> peers=new ConcurrentHashMap<>();
    final Map<String,Integer> slotByIp=new ConcurrentHashMap<>(); final Set<String> spectatorClients=ConcurrentHashMap.newKeySet();
    final String clientId=UUID.randomUUID().toString().substring(0,8);
    volatile int rosterOccupied=1, rosterSeen=1;
    final long[] rosterPing={-1,-1,-1,-1};
    DatagramSocket udp; ServerSocket tcpServer;
    volatile int tcpGeneration=0;

    public NetPlay(Host h,boolean isHost,String code,String game,int capacity){
        this.host=h; this.isHost=isHost; this.code=code==null?"":code; this.game=game;
        this.capacity=Math.max(2,Math.min(4,capacity));
        this.localPlayer=isHost?0:1;
        if(isHost){rosterOccupied=1;rosterSeen=1;}
    }
    public NetPlay(Host h,boolean isHost,String code,String game){this(h,isHost,code,game,4);}

    public static String localIp(){
        String fallback="—";
        try{
            for(NetworkInterface ni:Collections.list(NetworkInterface.getNetworkInterfaces())){
                if(!ni.isUp()||ni.isLoopback())continue;
                for(InetAddress a:Collections.list(ni.getInetAddresses())){
                    if(a instanceof Inet4Address&&a.isSiteLocalAddress()){
                        String ip=a.getHostAddress();
                        if(ip.startsWith("192.168.")||ip.startsWith("10."))return ip;
                        fallback=ip; // VPN/Tailscale 100.x u otra privada
                    }
                }
            }
        }catch(Exception ignored){}
        return fallback;
    }
    public String inviteText(){
        return "👥 Orange Arcade · Multijugador"
            +(roomName.isEmpty()?"":"\nSala: "+roomName+(locked()?" 🔒 (pide la contraseña al anfitrión)":""))
            +"\nJuego: "+game+"\nCódigo de sala: "+code
            +"\nIP del anfitrión: "+localIp()+"\nJugadores: hasta "+capacity
            +"\nEn Orange Arcade: ☰ → Multijugador WiFi → Buscar salas cercanas o Unirme con código."
            +"\nMisma WiFi o misma VPN, mismo ZIP y misma versión ("+APP_VERSION+"). Sin servidor central.";
    }

    // ---------- arranque ----------
    public void startHost(){
        new Thread(()->{
            try{
                udp=new DatagramSocket(null); udp.setReuseAddress(true);
                udp.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"),UDP_PORT));
                tcpServer=new ServerSocket(TCP_PORT,50,InetAddress.getByName("0.0.0.0"));
                host.status(statusLine());
                new Thread(this::broadcastLoop).start();
                new Thread(this::recvLoop).start();
                new Thread(this::sendLoop).start();
                new Thread(this::syncLoop).start();
                new Thread(this::rosterLoop).start();
                new Thread(this::tcpHostInputLoop).start();
                while(alive){
                    Socket s=tcpServer.accept(); s.setTcpNoDelay(true); s.setSoTimeout(12000);
                    new Thread(()->tcpGuestReader(s)).start();
                }
            }catch(Exception e){ if(alive)host.status("👥 No se pudo abrir la sala: "+friendly(e)); }
        }).start();
    }
    public void startGuest(String ip){
        new Thread(()->{
            try{
                Peer h=new Peer(0,InetAddress.getByName(ip)); peers.put(0,h);
                udp=new DatagramSocket(); udp.setBroadcast(true);
                host.status("👥 Conectando a "+ip+" · sala "+code+"…");
                new Thread(this::recvLoop).start();
                new Thread(this::sendLoop).start();
                new Thread(this::helloLoop).start();
                while(alive){
                    int gen=++tcpGeneration;
                    try{
                        Socket s=new Socket(); s.connect(new InetSocketAddress(h.addr,TCP_PORT),4000);
                        s.setTcpNoDelay(true); s.setSoTimeout(12000);
                        synchronized(h){h.tcp=s;h.out=new BufferedOutputStream(s.getOutputStream());}
                        tcpWrite(h,'H',code+"|"+game+"|"+PROTOCOL+"|"+APP_VERSION+"|"+clientId+"|"+roomPassHash+"|"+(spectator?"1":"0"));
                        new Thread(()->tcpSendLoop(h,gen)).start();
                        DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
                        while(alive&&gen==tcpGeneration){
                            int type=in.readByte(); touch(h);
                            if(type=='S'){
                                int sf=in.readInt(), len=in.readInt();
                                if(len<=0||len>32*1024*1024)break;
                                byte[] data=new byte[len]; in.readFully(data);
                                host.applySnapshotFrame(data,sf);
                                host.status(statusLine()+" · sincronizado ✓");
                            }else if(type=='A'){
                                assign(in.readInt(),in.readInt());
                            }else if(type=='W'){
                                h.seen=true; peerSeen=true; host.status(statusLine());
                            }else if(type=='O'){
                                readRoster(in.readInt(),in.readInt(),in);
                            }else if(type=='E'){
                                host.status("👥 "+in.readUTF());
                            }else if(type=='I'){
                                int p=in.readInt(), m=in.readInt();
                                if(p!=localPlayer)host.remoteMask(p,m);
                            }else if(type=='C'){
                                int p=in.readInt(); host.chat(p,in.readUTF());
                            }else if(type=='Q'){
                                pingMs=Math.max(0,System.currentTimeMillis()-in.readLong());
                                h.ping=pingMs; rosterPing[0]=pingMs;
                            }
                        }
                    }catch(Exception e){
                        if(alive)host.status("👥 Reconectando con el anfitrión… revisa WiFi/VPN; si es internet, CGNAT puede bloquearlo");
                        sleep(2000);
                    }
                }
            }catch(Exception e){ if(alive)host.status("👥 No se pudo conectar: "+friendly(e)); }
        }).start();
    }
    static String friendly(Exception e){
        String m=String.valueOf(e.getMessage());
        if(m.contains("timed out")||m.contains("Timeout"))return "sin respuesta (misma WiFi/VPN, código e IP correctos; CGNAT puede bloquear internet directo)";
        if(m.contains("refused"))return "el anfitrión no acepta la conexión (¿sala abierta y misma versión?)";
        if(m.contains("unreachable"))return "IP inalcanzable (revisa WiFi/VPN)";
        return m;
    }
    void assign(int player,int cap){
        capacity=Math.max(2,Math.min(4,cap));
        if(player>=0&&player<4&&player!=localPlayer){localPlayer=player;host.assignedPlayer(player);}
        else localPlayer=player;
        rosterOccupied|=1<<player;
        host.status(statusLine());
    }
    void touch(Peer p){p.last=System.currentTimeMillis();p.seen=true;lastPeer=p.last;
        if(!isHost)peerSeen=true; else peerSeen=anySeen();}
    boolean anySeen(){for(Peer p:peers.values())if(p.seen)return true;return false;}

    void helloLoop(){
        while(alive){
            Peer h=peers.get(0);
            if(h!=null&&(!peerSeen||System.currentTimeMillis()-h.last>4000))
                sendTextTo("H"+code+"|"+game+"|"+PROTOCOL+"|"+APP_VERSION+"|"+clientId+"|"+roomPassHash+"|"+(spectator?"1":"0"),h.addr,UDP_PORT);
            sleep(900);
        }
    }
    void broadcastLoop(){
        try{
            DatagramSocket bs=new DatagramSocket(); bs.setBroadcast(true);
            InetAddress all=InetAddress.getByName("255.255.255.255");
            while(alive){
                String msg="ORANGE3|"+code+"|"+game+"|"+UDP_PORT+"|"+capacity+"|"
                    +Integer.bitCount(rosterOccupied)+"|"+APP_VERSION+"|"+roomName
                    +"|"+(locked()?"1":"0");
                byte[] b=msg.getBytes(StandardCharsets.UTF_8);
                try{bs.send(new DatagramPacket(b,b.length,all,DISCOVERY_PORT));}catch(Exception ignored){}
                sleep(1000);
            }
            bs.close();
        }catch(Exception ignored){}
    }

    // ---------- puestos (anfitrión) ----------
    synchronized Peer slotFor(InetAddress addr,int udpPort){return slotFor(addr,udpPort,null);}
    synchronized Peer slotFor(InetAddress addr,int udpPort,String client){
        String ip=client!=null&&!client.isEmpty()?client:addr.getHostAddress();
        Integer slot=slotByIp.get(ip);
        if(spectatorClients.contains(ip))slot=9;
        if(slot==null){
            for(int i=1;i<capacity;i++)if(!peers.containsKey(i)){slot=i;break;}
            if(slot==null)return null;
            slotByIp.put(ip,slot);
        }
        int key=slot==9?1000+Math.abs(ip.hashCode()%100000):slot;
        Peer p=peers.get(key);
        if(p==null){p=new Peer(slot,addr);peers.put(key,p);}
        p.addr=addr; if(udpPort>0)p.udpPort=udpPort;
        if(slot<4)rosterOccupied|=1<<slot;
        return p;
    }
    String validate(String[] parts){
        if(parts.length<2)return "invitación incompleta";
        if(!code.isEmpty()&&!parts[0].isEmpty()&&!parts[0].equals(code))return "código de sala incorrecto";
        if(!parts[1].equals(game))return "el anfitrión juega "+game+", abre ese mismo juego";
        if(parts.length>=3){
            try{if(Integer.parseInt(parts[2])!=PROTOCOL)return "versión distinta: actualiza Orange Arcade en ambos teléfonos";}catch(Exception ignored){}
        }
        if(locked()){
            String given=parts.length>5?parts[5]:"";
            if(!roomPassHash.equals(given))return "contraseña de sala incorrecta 🔒";
        }
        return null;
    }
    void welcome(Peer p,boolean reconnect){
        touch(p);
        if(p.player==9)host.status("👁 Espectador conectado · mira sin jugar");
        sendTextTo("A"+p.player+"|"+capacity,p.addr,p.udpPort);
        tcpWriteInts(p,'A',p.player,capacity);
        sendRosterTo(p);
        host.status(statusLine());
        sendSnapshotTo(p);
        if(reconnect)host.status("👥 P"+(p.player+1)+" se reconectó · estado reenviado ✓");
    }

    // ---------- UDP ----------
    void recvLoop(){
        byte[] buf=new byte[4096];
        while(alive){
            try{
                DatagramPacket pkt=new DatagramPacket(buf,buf.length);
                udp.receive(pkt);
                byte[] d=pkt.getData(); int len=pkt.getLength(); byte type=d[0];
                if(type=='H'&&isHost){
                    String body=new String(d,1,len-1,StandardCharsets.UTF_8);
                    String err=validate(body.split("\\|",-1));
                    if(err!=null){sendTextTo("E|"+err,pkt.getAddress(),pkt.getPort());continue;}
                    String[] hp=body.split("\\|",-1);
                    String client=hp.length>4?hp[4]:null;
                    if(hp.length>6&&hp[6].equals("1"))spectatorClients.add(client!=null?client:pkt.getAddress().getHostAddress());
                    boolean known=slotByIp.containsKey(client!=null?client:pkt.getAddress().getHostAddress());
                    Peer p=slotFor(pkt.getAddress(),pkt.getPort(),client);
                    if(p==null){sendTextTo("E|sala llena ("+capacity+" jugadores)",pkt.getAddress(),pkt.getPort());continue;}
                    boolean was=p.seen; welcome(p,known&&!was);
                }else if(type=='A'&&!isHost){
                    String[] parts=new String(d,1,len-1,StandardCharsets.UTF_8).split("\\|");
                    if(parts.length>=2)assign(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]));
                    Peer h=peers.get(0); if(h!=null)touch(h);
                }else if(type=='W'&&!isHost){
                    Peer h=peers.get(0); if(h!=null)touch(h); host.status(statusLine());
                }else if(type=='E'){
                    host.status("👥 "+new String(d,1,len-1,StandardCharsets.UTF_8));
                }else if(type=='O'&&!isHost&&len>=3){
                    rosterOccupied=d[1]&255; rosterSeen=d[2]&255;
                    for(int i=0;i<4&&3+i*2+1<len;i++){
                        int v=((d[3+i*2]&255)<<8)|(d[4+i*2]&255);
                        rosterPing[i]=v==65535?-1:v;
                    }
                    Peer h=peers.get(0); if(h!=null)touch(h);
                }else if(type=='I'&&len>=6){
                    int player=d[1]&255, mask=readInt(d,2);
                    if(isHost){
                        Peer p=peerByIp(pkt.getAddress()); if(p==null||p.player!=player)continue;
                        touch(p); host.remoteMask(player,mask); relayUdp(d,len,player);
                    }else{
                        Peer h=peers.get(0); if(h!=null)touch(h);
                        if(player!=localPlayer)host.remoteMask(player,mask);
                    }
                }else if(type=='F'&&len>=3){
                    int player=d[1]&255, count=d[2]&255;
                    if(isHost){
                        Peer p=peerByIp(pkt.getAddress()); if(p==null||p.player!=player)continue;
                        touch(p); relayUdp(d,len,player);
                    }else{Peer h=peers.get(0); if(h!=null)touch(h);}
                    if(player!=localPlayer)
                        for(int i=0;i<count&&3+i*8+8<=len;i++)
                            host.remoteFrameInput(player,readInt(d,3+i*8),readInt(d,7+i*8));
                }else if(type=='P'&&len>=9){
                    byte[] pong=new byte[9]; pong[0]='Q';
                    System.arraycopy(d,1,pong,1,8);
                    sendRawTo(pong,pkt.getAddress(),pkt.getPort());
                }else if(type=='Q'&&len>=9){
                    long t=0; for(int i=1;i<9;i++)t=(t<<8)|(d[i]&255L);
                    long ping=Math.max(0,System.currentTimeMillis()-t);
                    if(isHost){Peer p=peerByIp(pkt.getAddress()); if(p!=null){p.ping=ping;rosterPing[p.player]=ping;touch(p);}}
                    else{pingMs=ping;rosterPing[0]=ping;Peer h=peers.get(0);if(h!=null){h.ping=ping;touch(h);}}
                }else if(type=='R'&&isHost){
                    Peer p=peerByIp(pkt.getAddress()); if(p!=null)sendSnapshotTo(p);
                }
            }catch(Exception e){if(!alive)return;sleep(80);}
        }
    }
    Peer peerByIp(InetAddress a){
        Integer s=slotByIp.get(a.getHostAddress());
        if(s!=null)return peers.get(s);
        for(Peer p:peers.values())if(p.addr.equals(a))return p;
        return null;
    }
    static int readInt(byte[] d,int o){return ((d[o]&255)<<24)|((d[o+1]&255)<<16)|((d[o+2]&255)<<8)|(d[o+3]&255);}
    static void writeInt(byte[] d,int o,int v){d[o]=(byte)(v>>24);d[o+1]=(byte)(v>>16);d[o+2]=(byte)(v>>8);d[o+3]=(byte)v;}
    void relayUdp(byte[] d,int len,int fromPlayer){
        byte[] copy=Arrays.copyOf(d,len);
        for(Peer p:peers.values())if(p.player!=fromPlayer&&p.seen)sendRawTo(copy,p.addr,p.udpPort);
    }

    void sendLoop(){
        int tick=0;
        while(alive){
            try{
                tick++;
                if(isHost){
                    for(Peer p:new ArrayList<>(peers.values())){
                        if(p.seen&&System.currentTimeMillis()-p.last>6000){
                            p.seen=false; host.remoteMask(p.player,0);
                            host.status("👥 P"+(p.player+1)+" perdió conexión · su puesto queda guardado para reconectar");
                        }
                    }
                    peerSeen=anySeen();
                }else{
                    Peer h=peers.get(0);
                    if(h!=null&&peerSeen&&System.currentTimeMillis()-h.last>6000){
                        peerSeen=false;h.seen=false;
                        for(int i=0;i<4;i++)if(i!=localPlayer)host.remoteMask(i,0);
                        host.status("👥 Sin respuesta del anfitrión · reconectando solo…");
                    }
                }
                boolean canSend=!spectator&&(isHost?anySeen():peerSeen);
                if(canSend){
                    byte[] pkt=new byte[6]; pkt[0]='I'; pkt[1]=(byte)localPlayer;
                    writeInt(pkt,2,host.localMask());
                    if(isHost)for(Peer p:peers.values())if(p.seen)sendRawTo(pkt,p.addr,p.udpPort);
                    else{Peer h=peers.get(0);if(h!=null)sendRawTo(pkt,h.addr,UDP_PORT);}
                    sendFrameInputs();
                    if(tick%30==0){
                        long t=System.currentTimeMillis(); byte[] ping=new byte[9]; ping[0]='P';
                        for(int i=8;i>=1;i--){ping[i]=(byte)t;t>>=8;}
                        if(isHost)for(Peer p:peers.values())if(p.seen)sendRawTo(ping,p.addr,p.udpPort);
                        else{Peer h=peers.get(0);if(h!=null)sendRawTo(ping,h.addr,UDP_PORT);}
                    }
                }
            }catch(Exception ignored){}
            sleep(33);
        }
    }
    void sendFrameInputs(){
        try{
            int cur=host.localFrame(); if(cur<=0)return;
            int count=Math.min(12,cur);
            byte[] pkt=new byte[3+count*8]; pkt[0]='F'; pkt[1]=(byte)localPlayer; pkt[2]=(byte)count;
            for(int i=0;i<count;i++){
                int fr=cur-count+1+i;
                writeInt(pkt,3+i*8,fr); writeInt(pkt,7+i*8,host.localMaskAt(fr));
            }
            if(isHost)for(Peer p:peers.values())if(p.seen)sendRawTo(pkt,p.addr,p.udpPort);
            else{Peer h=peers.get(0);if(h!=null)sendRawTo(pkt,h.addr,UDP_PORT);}
        }catch(Exception ignored){}
    }

    // ---------- roster / estado ----------
    void rosterLoop(){
        while(alive){
            sleep(1000); if(!alive)break;
            rosterSeen=1; rosterPing[0]=-1;
            for(Peer p:peers.values())if(p.seen)rosterSeen|=1<<p.player;
            for(Peer p:new ArrayList<>(peers.values()))sendRosterTo(p);
        }
    }
    void sendRosterTo(Peer p){
        if(p==null)return;
        byte[] b=new byte[11]; b[0]='O'; b[1]=(byte)rosterOccupied; b[2]=(byte)rosterSeen;
        for(int i=0;i<4;i++){long v=i==p.player?-1:rosterPing[i];
            int s=v<0?65535:(int)Math.min(65534,v); b[3+i*2]=(byte)(s>>8); b[4+i*2]=(byte)s;}
        sendRawTo(b,p.addr,p.udpPort);
    }
    void readRoster(int occ,int seen,DataInputStream in)throws IOException{
        rosterOccupied=occ; rosterSeen=seen;
        for(int i=0;i<4;i++){int v=in.readUnsignedShort();rosterPing[i]=v==65535?-1:v;}
    }
    void syncLoop(){while(alive){sleep(20000);if(alive&&isHost&&anySeen())sendSnapshotAll();}}
    public void requestResync(){
        if(isHost)sendSnapshotAll();
        else{
            Peer h=peers.get(0);
            if(h!=null){sendTextTo("R",h.addr,UDP_PORT);tcpWrite(h,'R',null);}
            host.status("👥 Pidiendo resincronización al anfitrión…");
        }
    }
    void sendSnapshotAll(){
        new Thread(()->{
            byte[] state=host.snapshot(); if(state==null||state.length==0)return;
            int frame=host.snapshotFrame();
            for(Peer p:new ArrayList<>(peers.values()))writeSnapshot(p,state,frame);
            host.status(statusLine()+" · resincronizado ✓");
        }).start();
    }
    void sendSnapshotTo(Peer p){
        if(p==null)return;
        new Thread(()->{
            byte[] state=host.snapshot(); if(state==null||state.length==0)return;
            writeSnapshot(p,state,host.snapshotFrame());
        }).start();
    }
    void writeSnapshot(Peer p,byte[] state,int frame){
        try{synchronized(p){if(p.out==null)return;
            DataOutputStream o=new DataOutputStream(p.out);
            o.writeByte('S');o.writeInt(frame);o.writeInt(state.length);o.write(state);o.flush();
        }}catch(Exception ignored){}
    }

    // ---------- TCP ----------
    void tcpGuestReader(Socket s){
        Peer peer=null;
        try{
            DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
            while(alive){
                int type=in.readByte();
                if(type=='H'){
                    String[] parts=in.readUTF().split("\\|",-1);
                    String err=validate(parts);
                    if(err!=null){
                        OutputStream o=new BufferedOutputStream(s.getOutputStream());
                        DataOutputStream d=new DataOutputStream(o);
                        d.writeByte('E');d.writeUTF(err);d.flush(); continue;
                    }
                    String client=parts.length>4?parts[4]:null;
                    if(parts.length>6&&parts[6].equals("1"))spectatorClients.add(client!=null?client:s.getInetAddress().getHostAddress());
                    boolean known=slotByIp.containsKey(client!=null?client:s.getInetAddress().getHostAddress());
                    peer=slotFor(s.getInetAddress(),UDP_PORT,client);
                    if(peer==null){
                        OutputStream o=new BufferedOutputStream(s.getOutputStream());
                        DataOutputStream d=new DataOutputStream(o);
                        d.writeByte('E');d.writeUTF("sala llena ("+capacity+" jugadores)");d.flush(); continue;
                    }
                    boolean was=peer.seen;
                    synchronized(peer){peer.tcp=s;peer.out=new BufferedOutputStream(s.getOutputStream());}
                    welcome(peer,known&&!was);
                }else if(peer==null){
                    // sin saludo no se aceptan entradas
                    if(type=='I'){in.readInt();in.readInt();}
                    else if(type=='P')in.readLong();
                }else{
                    touch(peer);
                    if(type=='I'){
                        int p=in.readInt(), m=in.readInt();
                        if(p==peer.player&&p<4){
                            host.remoteMask(p,m);
                            for(Peer q:peers.values())if(q.player!=p&&q.seen)tcpWriteInts(q,'I',p,m);
                        }
                    }else if(type=='C'){
                        String text=ArcadePlus.cleanChat(in.readUTF());
                        host.chat(peer.player,text);
                        for(Peer q:peers.values())if(q!=peer&&q.seen)tcpWriteChat(q,peer.player,text);
                    }else if(type=='R')sendSnapshotTo(peer);
                    else if(type=='P'){
                        long t=in.readLong();
                        try{synchronized(peer){if(peer.out!=null){
                            DataOutputStream o=new DataOutputStream(peer.out);
                            o.writeByte('Q');o.writeLong(t);o.flush();}}}catch(Exception ignored){}
                    }
                }
            }
        }catch(Exception ignored){
            if(peer!=null&&alive){peer.seen=false;host.remoteMask(peer.player,0);
                host.status("👥 P"+(peer.player+1)+" se desconectó · puede reconectar a la misma sala");}
        }
    }
    void tcpSendLoop(Peer h,int gen){
        int tick=0;
        while(alive&&gen==tcpGeneration&&h.tcp!=null&&!h.tcp.isClosed()){
            try{
                synchronized(h){
                    if(h.out==null)return;
                    DataOutputStream o=new DataOutputStream(h.out);
                    o.writeByte('I');o.writeInt(localPlayer);o.writeInt(host.localMask());
                    if(++tick%30==0){o.writeByte('P');o.writeLong(System.currentTimeMillis());}
                    o.flush();
                }
            }catch(Exception e){return;}
            sleep(33);
        }
    }
    // Anfitrión: entradas por TCP a todos (respaldo si UDP está bloqueado)
    void tcpHostInputLoop(){
        while(alive){
            for(Peer p:new ArrayList<>(peers.values()))
                if(p.seen)tcpWriteInts(p,'I',0,host.localMask());
            sleep(33);
        }
    }
    void tcpWriteChat(Peer p,int player,String text){
        try{synchronized(p){if(p.out==null)return;
            DataOutputStream o=new DataOutputStream(p.out);
            o.writeByte('C');o.writeInt(player);o.writeUTF(ArcadePlus.cleanChat(text));o.flush();
        }}catch(Exception ignored){}
    }
    public void sendChat(String text){
        String clean=ArcadePlus.cleanChat(text); if(clean.isEmpty())return;
        host.chat(localPlayer,clean);
        if(isHost){for(Peer p:peers.values())if(p.seen)tcpWriteChat(p,0,clean);}
        else{Peer h=peers.get(0);if(h!=null)tcpWrite(h,'C',clean);}
    }
    void tcpWrite(Peer p,int type,String msg){
        try{synchronized(p){if(p.out==null)return;
            DataOutputStream o=new DataOutputStream(p.out);
            o.writeByte(type);if(msg!=null)o.writeUTF(msg);o.flush();
        }}catch(Exception ignored){}
    }
    void tcpWriteInts(Peer p,int type,int a,int b){
        try{synchronized(p){if(p.out==null)return;
            DataOutputStream o=new DataOutputStream(p.out);
            o.writeByte(type);o.writeInt(a);o.writeInt(b);o.flush();
        }}catch(Exception ignored){}
    }

    void sendTextTo(String s,InetAddress a,int port){sendRawTo(s.getBytes(StandardCharsets.UTF_8),a,port);}
    void sendRawTo(byte[] b,InetAddress a,int port){
        try{if(udp!=null&&a!=null)udp.send(new DatagramPacket(b,b.length,a,port));}catch(Exception ignored){}
    }
    static void sleep(long ms){try{Thread.sleep(ms);}catch(Exception ignored){}}

    public String statusLine(){
        StringBuilder sb=new StringBuilder("👥 Sala ")
            .append(roomName.isEmpty()?code:roomName+" ("+code+")")
            .append(locked()?" 🔒":"")
            .append(" · Tú P").append(localPlayer+1).append(" · ");
        for(int i=0;i<capacity;i++){
            if(i>0)sb.append("  ");
            sb.append("P").append(i+1);
            boolean occ=(rosterOccupied&(1<<i))!=0;
            boolean seen=isHost?(i==0||(peers.containsKey(i)&&peers.get(i).seen))
                               :((rosterSeen&(1<<i))!=0);
            if(i==localPlayer)sb.append("✓");
            else if(seen){
                sb.append("✓");
                long ping=isHost?(peers.containsKey(i)?peers.get(i).ping:-1):rosterPing[i];
                if(ping>=0)sb.append(ping).append("ms");
            }else sb.append(occ?"…":"○");
        }
        return sb.toString();
    }
    public String playersLine(){
        StringBuilder sb=new StringBuilder();
        sb.append("Sala ").append(roomName.isEmpty()?code:roomName+" ("+code+")")
          .append(locked()?" 🔒 con contraseña":"").append(" · ").append(game)
          .append("\nCapacidad: ").append(capacity).append(" jugadores · Tú eres P")
          .append(localPlayer+1).append(isHost?" (anfitrión)":" (invitado)");
        for(int i=0;i<capacity;i++){
            sb.append("\nP").append(i+1).append(": ");
            if(i==localPlayer)sb.append("tú ✓");
            else{
                boolean occ=(rosterOccupied&(1<<i))!=0;
                boolean seen=isHost?(i==0||(peers.containsKey(i)&&peers.get(i).seen))
                                   :((rosterSeen&(1<<i))!=0);
                long ping=isHost?(peers.containsKey(i)?peers.get(i).ping:-1):rosterPing[i];
                sb.append(seen?"conectado ✓":occ?"desconectado, puesto guardado…":"esperando jugador ○");
                if(seen&&ping>=0)sb.append(" · ping ").append(ping).append(" ms");
            }
        }
        sb.append("\nRetardo de entrada: ").append(inputDelay).append(" frames");
        if(spectator)sb.append("\n👁 Espectador: miras la sala sin ocupar puesto ni enviar controles.");
        sb.append("\n\nMecanismo: cada teléfono simula el juego; el anfitrión reparte puestos,")
          .append(" reenvía entradas y resincroniza estados. Sin servidor central, no es GGPO.")
          .append("\nInternet: misma VPN o puertos UDP ").append(UDP_PORT)
          .append(" y TCP ").append(TCP_PORT).append(" reenviados; CGNAT puede bloquearlo.");
        return sb.toString();
    }
    public void stop(){
        alive=false;
        try{if(udp!=null)udp.close();}catch(Exception ignored){}
        try{if(tcpServer!=null)tcpServer.close();}catch(Exception ignored){}
        for(Peer p:peers.values())try{if(p.tcp!=null)p.tcp.close();}catch(Exception ignored){}
    }

    /** Salas cercanas: {ip,código,juego,capacidad,ocupados,versión,nombre,conContraseña}. */
    public static List<String[]> discoverRooms(int timeoutMs){
        Map<String,String[]> found=new LinkedHashMap<>();
        DatagramSocket s=null;
        try{
            s=new DatagramSocket(null);s.setReuseAddress(true);
            s.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"),DISCOVERY_PORT));
            s.setSoTimeout(700);
            long end=System.currentTimeMillis()+timeoutMs;
            byte[] buf=new byte[2048];
            while(System.currentTimeMillis()<end){
                try{
                    DatagramPacket p=new DatagramPacket(buf,buf.length);s.receive(p);
                    String msg=new String(p.getData(),0,p.getLength(),StandardCharsets.UTF_8);
                    String[] parts=msg.split("\\|",-1);
                    if(parts.length>=3&&(parts[0].equals("ORANGE3")||parts[0].equals("ORANGE2")||parts[0].equals("ORANGE1"))){
                        String[] room={p.getAddress().getHostAddress(),parts[1],parts[2],
                            parts.length>4?parts[4]:"2",parts.length>5?parts[5]:"1",
                            parts.length>6?parts[6]:"anterior",
                            parts.length>7?parts[7]:"",parts.length>8?parts[8]:"0"};
                        found.put(room[0]+"|"+room[1],room);
                    }
                }catch(SocketTimeoutException ignored){}
            }
        }catch(Exception ignored){}finally{if(s!=null)s.close();}
        return new ArrayList<>(found.values());
    }
    public static String[] discover(String wantCode,int timeoutMs){
        for(String[] r:discoverRooms(timeoutMs))if(r[1].equals(wantCode))return r;
        return null;
    }
}
