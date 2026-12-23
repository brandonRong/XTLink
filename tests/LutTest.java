package cn.xtlink.camera;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class LutTest {
    private static CubeLut parse(String cube)throws Exception{
        return CubeLut.parse(new ByteArrayInputStream(cube.getBytes(StandardCharsets.UTF_8)));
    }
    private static void expect(boolean ok){if(!ok)throw new AssertionError();}
    private static String cube(int n,boolean swap){
        StringBuilder text=new StringBuilder("\ufeff# sample\r\nTITLE \"Swap\"\nLUT_3D_SIZE "+n+"\n");
        for(int b=0;b<n;b++)for(int g=0;g<n;g++)for(int r=0;r<n;r++){
            float d=n-1;
            text.append((swap?b:r)/d).append(' ').append(g/d).append(' ').append((swap?r:b)/d).append('\n');
        }
        return text.toString();
    }
    public static void main(String[] args)throws Exception{
        String swap=cube(2,true);
        CubeLut lut=parse(swap);
        int[] pixel={0xff102030};lut.apply(pixel,1,100);expect(pixel[0]==0xff302010);
        lut.apply(pixel,1,50);expect(pixel[0]==0xff202020);
        pixel[0]=0x7f112233;lut.apply(pixel,1,0);expect(pixel[0]==0x7f112233);
        CubeLut identity=parse(cube(33,false));
        Random rnd=new Random(27);
        int[] colors=new int[4096];
        for(int i=0;i<colors.length;i++)colors[i]=rnd.nextInt();
        int[] control=colors.clone();identity.apply(colors,colors.length,100);expect(Arrays.equals(control,colors));
        CubeLut.preset(3).apply(colors,colors.length,100);
        for(int p:colors)expect((p&255)==((p>>8)&255) && (p&255)==((p>>16)&255));
        for(int i=1;i<CubeLut.NAMES.length;i++){
            colors=control.clone();CubeLut.preset(i).apply(colors,colors.length,85);expect(!Arrays.equals(control,colors));
        }
        CubeLut narrow=parse("DOMAIN_MIN 0.25 0.25 0.25\nDOMAIN_MAX 0.75 0.75 0.75\n"+cube(2,false).substring(1));
        int[] p={0xff2040ff};narrow.apply(p,1,100);expect(p[0]==0xff0000ff || p[0]==0xff0001ff);
        for(String bad:new String[]{"",swap+"0 0 0",swap.substring(0,swap.length()-7),
                "LUT_3D_SIZE 66","LUT_3D_SIZE -1",swap.replaceFirst("0[.]0","NaN"),
                "LUT_1D_SIZE 1024\n1 1 1",swap+"DOMAIN_MAX 0 0 0","LUT_3D_SIZE 2\n"+swap}){
            try{parse(bad);throw new AssertionError("bad cube accepted");}catch(IOException expected){}
        }
        System.out.println("PASS .cube RGB order, domains, interpolation, identity, intensity, built-in looks and invalid tables");
    }
}
