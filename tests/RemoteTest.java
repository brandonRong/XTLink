package cn.xtlink.camera;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.SocketFactory;

/** A scripted camera exposing separate PTP, event, and framed live JPEG sockets on localhost. */
public final class RemoteTest {
    static void check(boolean yes){if(!yes)throw new AssertionError("unexpected remote operation");}
    static ByteBuffer le(int size){return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);}
    static final InetAddress LOCAL=InetAddress.getLoopbackAddress();
    static ServerSocket listener()throws IOException{
        ServerSocket s=new ServerSocket(0,1,LOCAL);s.setSoTimeout(10000);return s;
    }
    static ByteBuffer packet(DataInputStream in)throws IOException{
        int size=Integer.reverseBytes(in.readInt());check(size>=8 && size<=192);
        ByteBuffer message=le(size-4);in.readFully(message.array());return message;
    }
    static void write(OutputStream o,byte[] bytes)throws IOException{
        for(int i=0;i<bytes.length;i+=71)o.write(bytes,i,Math.min(71,bytes.length-i));
    }
    static byte[] iso(){
        return le(36).putInt(1).putInt(32).putShort((short)0xd02a).putShort((short)6).put((byte)1)
                .putInt(160).putInt(640).put((byte)2).putShort((short)3).putInt(160).putInt(640).putInt(1250).array();
    }
    static final class Peer extends SocketFactory implements AutoCloseable {
        final ServerSocket command=listener(),event=listener(),video=listener();
        final ExecutorService io=Executors.newSingleThreadExecutor();
        final Future<?> task;
        volatile Socket input,videoOut,eventOut;
        volatile int state,slot=1,calls,appliedIso,steps,locked,unlocked,opened,closed,focus,info,thumb,downloads,count=1;
        volatile boolean busy,failSlot,corruptFrame,rejectSlot,dropShutter;
        final boolean extended;
        byte[] jpg={-1,-40,-1,1,2,3,-1,-39};
        byte[] prefix;
        Peer(boolean xapp,int mode)throws IOException{
            extended=xapp;state=mode;
            task=io.submit(()->{serve();return null;});
        }
        FujiWifi connect()throws IOException{
            FujiWifi c=new FujiWifi(new Socket(LOCAL,command.getLocalPort()),this,extended);
            c.open(s->{});return c;
        }
        @Override public Socket createSocket(){
            return new Socket(){
                @Override public void connect(SocketAddress addr,int timeout)throws IOException{
                    int port=((InetSocketAddress)addr).getPort();check(port==55741 || port==55742);
                    super.connect((port==55741?event:video).getLocalSocketAddress(),timeout);
                }
            };
        }
        public Socket createSocket(String h,int p){throw new AssertionError();}
        public Socket createSocket(String h,int p,InetAddress l,int t){throw new AssertionError();}
        public Socket createSocket(InetAddress h,int p){throw new AssertionError();}
        public Socket createSocket(InetAddress h,int p,InetAddress l,int t){throw new AssertionError();}
        synchronized void frame(boolean malformed)throws IOException{
            byte[] b=le(18+jpg.length+2).putInt(malformed?Integer.MAX_VALUE:18+jpg.length+2)
                    .put(new byte[14]).put(jpg).putShort((short)0).array();
            OutputStream output=videoOut.getOutputStream();output.write(b,0,3);output.write(b,3,b.length-3);
        }
        byte[] object(int h,int size){
            ByteBuffer b=le(142).putInt(0x10000001).putShort((short)0x3801).putShort((short)1).putInt(size);
            b.position(52);
            String name=String.format(Locale.ROOT,"DSCF%04d.JPG",h);
            for(String s:new String[]{name,"20260609T150003"})
                b.put((byte)(s.length()+1)).put((s+"\0").getBytes(StandardCharsets.UTF_16LE));
            return b.array();
        }
        void serve()throws Exception{
            input=command.accept();input.setSoTimeout(30000);input.setTcpNoDelay(true);
            DataInputStream in=new DataInputStream(input.getInputStream());
            OutputStream out=input.getOutputStream();
            check(packet(in).getInt()==1);out.write(le(28).putInt(28).putInt(2).array());
            int live=-1;
            for(;;){
                ByteBuffer c=packet(in);check(c.getShort()==1);
                int op=c.getShort()&65535,id=c.getInt(),arg=c.hasRemaining()?c.getInt():0;
                int rc=0x2001;byte[] data=null;
                switch(op){
                    case 0x1002:check(arg==1);break;
                    case 0x1016:{
                        ByteBuffer value=packet(in);
                        check(value.getShort()==2 && value.getShort()==op && value.getInt()==id);
                        int width=value.remaining();
                        int v=width==1?value.get()&255:width==2?value.getShort()&65535:value.getInt();
                        if(arg==0xdf00){check(v==6);state=6;}
                        else if(arg==0xdf01){
                            check(v==1 || v==5 || v==20 || v==11 || v==22);
                            if(v==22 || v==20)check(extended);
                            state=v;
                        }else if(arg==0xd244){
                            check(width==1 && (v==1 || v==2));
                            if(rejectSlot)rc=0x201d;
                            else if(!failSlot)slot=v;
                        }else if(arg==0xd02a){check(live>0 && width==4);appliedIso=v;}
                        else check(arg==0xdf24 || arg==0xdf25 || arg==0xdf28 || arg==0xdf2a ||
                                arg==0xd226 || arg==0xd227);
                        break;
                    }
                    case 0x1015:
                        if(arg==0xd212)data=le(38).putShort((short)6).putShort((short)0xdf00).putInt(state)
                            .putShort((short)0xd222).putInt(count).putShort((short)0x5007).putInt(280)
                            .putShort((short)0xd240).putInt(0x80000000|250000)
                            .putShort((short)0x5010).putInt(-1000).putShort((short)0xd02a).putInt(640).array();
                        else if(arg==0xd244)data=new byte[]{(byte)slot};
                        else if(arg==0xd621){ByteBuffer b=le(4+4*count).putInt(count);for(int h=1;h<=count;h++)b.putInt(h);data=b.array();}
                        else if(arg==0xdf24)data=le(4).putInt(0x2000c).array();
                        else if(arg==0xd620 || arg==0xd222)data=le(4).putInt(count).array();
                        else if(arg==0xdf25 || arg==0xdf28 || arg==0xdf2a || arg==0xd22b)data=le(4).putInt(1).array();
                        else throw new AssertionError("property "+Integer.toHexString(arg));
                        break;
                    case 0x902b:data=iso();break;
                    case 0x9054:case 0x9055:case 0x9050:case 0x9053:break;
                    case 0x101c:
                        check(live<0 && arg==0 && c.getInt()==0 && (state==5 || state==22));
                        live=id;opened++;break;
                    case 0x1018:check(live==arg);closed++;live=-1;break;
                    case 0x9026:check(live>0);focus=arg;locked++;break;
                    case 0x9027:check(live>0);unlocked++;break;
                    case 0x902c:case 0x902d:case 0x902e:
                        check(live>0 && (arg==0 || arg==1));steps++;break;
                    case 0x100e:
                        check(live>0 && arg==0 && c.getInt()==0);calls++;
                        if(dropShutter){input.close();return;}
                        if(busy)rc=0x2019;else count++;
                        break;
                    case 0x1008:info++;data=object(arg,prefix!=null?prefix.length:jpg.length);break;
                    case 0x100a:thumb++;data=jpg;break;
                    case 0x101b:
                        int start=c.getInt(),ask=c.getInt();downloads++;
                        byte[] file=prefix!=null?prefix:jpg;
                        data=Arrays.copyOfRange(file,start,Math.min(start+ask,file.length));break;
                    case 0x1003:check(live<0);break;
                    default:throw new AssertionError("op "+Integer.toHexString(op));
                }
                if(data!=null)out.write(le(data.length+12).putInt(data.length+12).putShort((short)2)
                        .putShort((short)op).putInt(id).put(data).array());
                out.write(le(12).putInt(12).putShort((short)3).putShort((short)rc).putInt(id).array());
                if(op==0x1003){check(packet(in).getInt()==-1);return;}
                if(live>=0 && op==0x1015 && arg==0xd212 && (videoOut==null || extended || opened>1)){
                    if(videoOut==null){
                        eventOut=event.accept();videoOut=video.accept();videoOut.setTcpNoDelay(true);
                    }
                    if(extended || opened>=2)frame(corruptFrame);
                }
            }
        }
        @Override public void close()throws Exception{
            try{task.get(4,TimeUnit.SECONDS);}
            finally{
                for(Closeable c:new Closeable[]{command,event,video,input,videoOut,eventOut})if(c!=null)c.close();
                io.shutdownNow();
            }
        }
    }
    static void remote(boolean extended)throws Exception{
        try(Peer peer=new Peer(extended,6);FujiWifi camera=peer.connect()){
            check(camera.list().size()==1 && camera.slot()==1 && camera.supportsLive());
            try{camera.shutter();throw new AssertionError();}catch(IOException expected){}
            if(extended){
                check(camera.switchSlot(2).size()==1 && peer.slot==2 && camera.slot()==2);
                peer.prefix=MediaTest.rated(5,ByteOrder.BIG_ENDIAN);
                Photo photo=camera.list().get(0);camera.inspect(photo);
                check(photo.protectedFile && photo.slot==2 && FujiRating.read(camera.header(photo,160*1024))==5);
            }
            LiveView stream=camera.startLive();
            check(stream.next() && Arrays.equals(peer.jpg,Arrays.copyOfRange(stream.bytes(),stream.offset(),stream.offset()+stream.length())));
            check(camera.statusLive().equals("F2.8    1/250s    ISO 640    -1 EV"));
            try{camera.focus(0,0);throw new AssertionError();}catch(IllegalArgumentException expected){}
            camera.focus(7,4);check(peer.focus==0x03020704);camera.unlockFocus();camera.focus(13,7);
            for(FujiWifi.Control control:FujiWifi.Control.values())camera.adjust(control,true);
            check(Arrays.equals(camera.availableIso(),new int[]{160,640,1250}));
            try{camera.setIso(999);throw new AssertionError();}catch(IOException expected){}
            check(peer.appliedIso==0);camera.setIso(1250);check(peer.appliedIso==1250);
            peer.busy=true;try{camera.shutter();throw new AssertionError();}
            catch(FujiWifi.Refused err){check(err.code==0x2019 && peer.calls==1);}
            peer.busy=false;camera.shutter();
            check(camera.endLive().size()==2 && peer.calls==2 && peer.steps==3 && peer.unlocked==2);
            check(peer.opened==peer.closed && peer.count==2);
            peer.count=3;check(camera.refresh().size()==3);
            try{camera.shutter();throw new AssertionError();}catch(IOException expected){}
            check(peer.calls==2);
        }
    }
    public static void main(String[] args)throws Exception{
        for(int n=0;n<iso().length;n++)check(LiveView.sensitivity(Arrays.copyOf(iso(),n)).length==0);
        byte[] readOnly=iso();readOnly[12]=0;
        check(LiveView.sensitivity(readOnly).length==0);
        remote(true);remote(false);
        try(Peer p=new Peer(true,6);FujiWifi c=p.connect()){
            p.failSlot=true;try{c.switchSlot(2);throw new AssertionError();}catch(IOException ok){check(c.slot()==1);}
            p.corruptFrame=true;LiveView v=c.startLive();
            try{v.next();throw new AssertionError();}catch(IOException ok){check(p.calls==0);}
        }
        try(Peer p=new Peer(false,1);FujiWifi c=p.connect()){
            check(c.onCameraQueue() && !c.supportsLive() && c.list().size()==1);
            p.state=2;check(c.refresh().isEmpty());check(p.downloads==0);
        }
        System.out.println("PASS dual slot confirmation, queue-only, two remote profiles, JPEG frame, focus, step, busy shutter exactly once, corrupt frame, refresh");
    }
}
