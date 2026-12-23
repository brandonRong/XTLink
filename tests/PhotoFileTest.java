package cn.xtlink.camera;
import java.io.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import javax.imageio.ImageIO;

public final class PhotoFileTest {
    static void verify(byte[] data,int chunk, long expected,boolean raw,boolean valid) throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(CheckedPhoto stream=new CheckedPhoto(out,n->{})){
            for(int offset=0;offset<data.length; offset+=chunk)
                stream.write(data,offset,Math.min(chunk,data.length-offset));
            stream.finish(expected,raw);
            if(!valid || !Arrays.equals(data,out.toByteArray()))throw new AssertionError("unexpected file accepted/altered");
        }catch(IOException e){if(valid)throw e;}
    }
    public static void main(String[]args)throws Exception{
        BufferedImage image=new BufferedImage(120,80,BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        ImageIO.write(image,"jpeg",out);byte[] jpg=out.toByteArray();
        for(int chunk:new int[]{1,2,111,128*1024,jpg.length-1})
            verify(jpg,chunk,jpg.length,false,true);
        verify(Arrays.copyOf(jpg,jpg.length-1),1024,0,false,false);
        verify(jpg,128,jpg.length+153,false,false);
        verify(new byte[256],23,256,false,false);
        byte[] raf="FUJIFILMCCD-RAW 0201original".getBytes("US-ASCII");
        verify(raf,1,raf.length,true,true);verify(jpg,128,jpg.length,true,false);
        System.out.println("PASS JPEG "+jpg.length+" bytes; single and split markers, truncation, length, RAF header, original bytes");
    }
}
