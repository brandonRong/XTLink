package cn.xtlink.camera;

import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;

/** Feed boundaries unrelated to atom/IFD boundaries, including memory-hostile length fields. */
public final class MediaTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static byte[] join(byte[]... parts)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        for(byte[] p:parts)bytes.write(p);
        return bytes.toByteArray();
    }
    static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    static byte[] atom(String name,int size,byte[] data)throws Exception{
        return join(ByteBuffer.allocate(8).putInt(size).put(ascii(name)).array(),data);
    }
    static void movie(byte[] b,int block,boolean valid)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(CheckedMovie m=new CheckedMovie(out,n->{})){
            for(int i=0;i<b.length;i+=block)m.write(b,i,Math.min(block,b.length-i));
            m.finish(b.length);
            check(valid && Arrays.equals(b,out.toByteArray()) && m.bytes()==b.length);
        }catch(IOException err){if(valid)throw err;}
        if(valid){
            try(CheckedMovie m=new CheckedMovie(out,n->{})){
                m.write(b);m.finish((1L<<32)+b.length);throw new AssertionError("wrong length");
            }catch(IOException expected){}
        }
    }
    static byte[] app(byte[] data)throws Exception{
        return join(new byte[]{-1,-31},ByteBuffer.allocate(2).putShort((short)(data.length+2)).array(),data);
    }
    static byte[] rated(int stars,ByteOrder order)throws Exception{
        ByteBuffer t=ByteBuffer.allocate(76).order(order);
        t.put(ascii(order==ByteOrder.BIG_ENDIAN?"MM":"II")).putShort((short)42).putInt(8);
        t.putShort((short)1).putShort((short)0x8769).putShort((short)4).putInt(1).putInt(26).putInt(0);
        t.putShort((short)1).putShort((short)0x927c).putShort((short)7).putInt(32).putInt(44).putInt(0);
        t.put(ascii("FUJIFILM")).order(ByteOrder.LITTLE_ENDIAN).putInt(12).putShort((short)1)
                .putShort((short)0x1431).putShort((short)4).putInt(1).putInt(stars).putInt(0);
        return join(new byte[]{-1,-40},app(join(ascii("Exif\0\0"),t.array())),new byte[]{-1,-39});
    }
    public static void main(String[] args)throws Exception{
        byte[] file=atom("ftyp",16,ascii("qt  2026")),moov=atom("moov",16,ascii("abcdefgh"));
        byte[] media=atom("mdat",12,ascii("abcd"));
        byte[] ext=atom("mdat",1,ByteBuffer.allocate(11).putLong(19).put(new byte[3]).array());
        for(int size:new int[]{1,3,7,8,16,65536}){
            movie(join(file,media,moov),size,true);
            movie(join(moov,ext),size,true);
            movie(join(file,moov,atom("mdat",0,ascii("xyz"))),size,true);
            movie(join(file,moov,Arrays.copyOf(media,11)),size,false);
            movie(join(file,moov,atom("mdat",1,ByteBuffer.allocate(8).putLong(0x100000005L).array())),size,false);
            movie(join(file,moov,atom("mdat",1,ByteBuffer.allocate(8).putLong(-1).array())),size,false);
            movie(join(file,media),size,false);
            movie(join(file,moov,media,new byte[]{1,2}),size,false);
            movie(join(file,moov,atom("mdat",7,new byte[0])),size,false);
        }
        // Exercise the entire 64-bit boundary through a discard sink, with a fixed 128 KiB block.
        byte[] block=new byte[128*1024];
        long size=(1L<<32)+block.length;
        byte[] wide=atom("mdat",1,ByteBuffer.allocate(8).putLong(16+size).array());
        try(CheckedMovie m=new CheckedMovie(new OutputStream(){
            @Override public void write(int b){}
            @Override public void write(byte[] b,int off,int length){}
        },n->{})){
            m.write(moov);m.write(wide);
            for(long pos=0;pos<size;pos+=block.length)m.write(block);
            m.finish(moov.length+wide.length+size);check(m.bytes()>0xffffffffL);
        }
        for(ByteOrder order:new ByteOrder[]{ByteOrder.BIG_ENDIAN,ByteOrder.LITTLE_ENDIAN}){
            byte[] jpg=rated(4,order);check(FujiRating.read(jpg)==4);
            check(FujiRating.read(rated(0,order))==0 && FujiRating.read(rated(6,order))==-1);
            byte[] raf=ByteBuffer.allocate(112).put(ascii("FUJIFILMCCD-RAW ")).putInt(84,112).array();
            check(FujiRating.read(join(raf,jpg))==4);
            for(int i=0;i<jpg.length-2;i++)check(FujiRating.read(Arrays.copyOf(jpg,i))==-1);
            byte[] xmp=app(ascii("http://ns.adobe.com/xap/1.0/\0<xmp:Rating>3</xmp:Rating>"));
            check(FujiRating.read(join(Arrays.copyOf(jpg,jpg.length-2),xmp))==3);
            for(int i=0;i<jpg.length;i++){
                byte[] corrupt=jpg.clone();Arrays.fill(corrupt,i,Math.min(i+4,jpg.length),(byte)255);
                FujiRating.read(corrupt);
            }
        }
        System.out.println("PASS MOV/MP4 boundary, 64-bit sizes, truncation, Fuji EXIF/RAF/XMP and malformed ratings");
    }
}
