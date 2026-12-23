package cn.xtlink.camera;

import java.io.*;
import java.net.*;
import java.util.*;

/** Length-delimited Fujifilm JPEG stream, independent of the serialized command channel. */
final class LiveView {
    private static final int MAX=2*1024*1024;
    private final DataInputStream video;
    private final InputStream events;
    private final byte[] discard=new byte[8192];
    private int stale;
    private volatile boolean stopped;
    private byte[] data=new byte[128*1024];
    private int offset,length;

    LiveView(Socket view,Socket event,int queuedBytes)throws IOException{
        view.setSoTimeout(500);
        video=new DataInputStream(view.getInputStream());
        events=event.getInputStream();stale=queuedBytes;
    }
    void stop(){stopped=true;}
    byte[] bytes(){return data;}
    int offset(){return offset;}
    int length(){return length;}

    /** Caller decodes before requesting the next frame. Avoid an unbounded queue when the UI is busy. */
    boolean next()throws IOException{
        for(int attempt=0;attempt<64 && !stopped;attempt++){
            int first;
            try{first=video.read();}
            catch(SocketTimeoutException idle){continue;}
            if(first<0)throw new EOFException();
            int total=first | video.readUnsignedByte()<<8 | video.readUnsignedByte()<<16 | video.readUnsignedByte()<<24;
            if(total<8 || total>MAX)throw new IOException("取景数据长度异常，已停止读取");
            int n=total-4;
            if(data.length<n)data=new byte[n];
            video.readFully(data,0,n);
            // Drain asynchronous status notifications. Commands read authoritative properties via D212.
            int ready=events.available();
            if(ready>0)events.read(discard,0,Math.min(ready,discard.length));
            if(stale>0){stale-=total;continue;}
            int i=0,end=n;
            while(i<Math.min(256,n-2) && (data[i]!=(byte)255 || data[i+1]!=(byte)216 ||
                    data[i+2]!=(byte)255))i++;
            if(i>=Math.min(256,n-2))continue;
            while(end>i+4 && (data[end-1]!=(byte)217 || data[end-2]!=(byte)255))end--;
            if(end<=i+4)continue;
            offset=i;length=end-i;
            return !stopped;
        }
        if(stopped)return false;
        throw new IOException("没有收到有效的取景画面");
    }

    // Fuji 902B supplies length-delimited PTP property descriptors. Accept only fixed,
    // explicitly writable ISO choices. An unknown layout simply offers no ISO picker.
    static int[] sensitivity(byte[] blob){
        java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(blob).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if(b.remaining()<4)return new int[0];
        int count=b.getInt();
        if(count<1 || count>1024)return new int[0];
        for(int i=0;i<count;i++){
            int pos=b.position();
            if(b.remaining()<9)return new int[0];
            int size=b.getInt();
            if(size<9 || size>blob.length-pos)return new int[0];
            if((b.getShort()&65535)==0xd02a && b.getShort()==6 && b.get()==1 &&
                    size>=20 && b.get(pos+17)==2){
                int n=b.getShort(pos+18)&65535;
                if(n>128 || n*4>size-20)return new int[0];
                int[] result=new int[n];int used=0;
                for(int j=0;j<n;j++){
                    int iso=b.getInt(pos+20+j*4);
                    if(iso>=50 && iso<=204800)result[used++]=iso;
                }
                return Arrays.copyOf(result,used);
            }
            b.position(pos+size);
        }
        return new int[0];
    }

    static final class Exposure {
        private int aperture=-1,shutter=-1,iso=-1,ev=Integer.MIN_VALUE;
        void change(int property,int value){
            switch(property){
                case 0x5007:aperture=value&65535;break;
                case 0xd240:shutter=value;break;
                case 0xd02a:iso=value;break;
                case 0x5010:ev=(short)value;break;
            }
        }
        private static String decimal(double x){
            return String.format(Locale.ROOT,"%.1f",x).replaceAll("\\.0$","");
        }
        String label(){
            List<String> parts=new ArrayList<>();
            if(aperture>=0 && aperture<65535)parts.add(aperture==0?"F AUTO":"F"+decimal(aperture/100d));
            if(shutter!=-1 && (shutter&0x0fffffff)>0)
                parts.add((shutter<0?"1/":"")+decimal((shutter&0x0fffffff)/1000d)+"s");
            if(iso!=-1 && (iso&0xffffff)>0)parts.add("ISO "+(iso&0xffffff));
            if(ev!=Integer.MIN_VALUE && Math.abs(ev)<=6000)
                parts.add((ev>0?"+":"")+decimal(ev/1000d)+" EV");
            return String.join("    ",parts);
        }
    }
}
