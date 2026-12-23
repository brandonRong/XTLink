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
            if(!raw && (stream.width()!=120 || stream.height()!=80))throw new AssertionError("wrong JPEG dimensions");
            if(!valid || !Arrays.equals(data,out.toByteArray()))throw new AssertionError("unexpected file accepted/altered");
        }catch(IOException e){if(valid)throw e;}
    }
    public static void main(String[]args)throws Exception{
        BufferedImage image=new BufferedImage(120,80,BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        ImageIO.write(image,"jpeg",out);byte[] jpg=out.toByteArray();
        for(int chunk:new int[]{1,2,111,128*1024,jpg.length-1})
            verify(jpg,chunk,jpg.length,false,true);
        // An embedded thumbnail can contain a SOF and EOI of its own.
        byte[] decorated=new byte[16+jpg.length];
        byte[] app={(byte)255,(byte)216,(byte)255,(byte)225,0,14,(byte)255,(byte)192,0,8,8,0,2,0,3,3,(byte)255,(byte)217};
        System.arraycopy(app,0,decorated,0,app.length);
        System.arraycopy(jpg,2,decorated,app.length,jpg.length-2);
        verify(decorated,3,0,false,true);
        verify(Arrays.copyOf(decorated,decorated.length-2),3,0,false,false);
        verify(app,1,0,false,false);
        verify(Arrays.copyOf(jpg,jpg.length-1),1024,0,false,false);
        verify(jpg,128,jpg.length+153,false,false);
        verify(new byte[256],23,256,false,false);
        byte[] raf="FUJIFILMCCD-RAW 0201original".getBytes("US-ASCII");
        verify(raf,1,raf.length,true,true);verify(jpg,128,jpg.length,true,false);
        byte[] stock=java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("res/drawable-nodpi/xt3_silver.jpg"));
        try(CheckedPhoto stream=new CheckedPhoto(new ByteArrayOutputStream(),n->{})){
            for(int i=0;i<stock.length;i+=37)stream.write(stock,i,Math.min(37,stock.length-i));
            stream.finish(stock.length,false);
            if(stream.width()!=1280 || stream.height()!=854)throw new AssertionError("photo asset dimensions");
        }
        System.out.println("PASS JPEG "+jpg.length+" bytes; marker splits, embedded EOI, truncation, real 1280x854, length, RAF header, original bytes");
    }
}
