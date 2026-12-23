package cn.xtlink.camera;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Standard RGB .cube tables, red varying fastest. No GPU or network dependencies. */
final class CubeLut {
    static final String[] NAMES={"原色","暖阳","青岚","银盐","柔雾"};
    final String name;
    private final float[] table;
    private final int green,blue;
    private final int[][] index=new int[3][256];
    private final float[][] mix=new float[3][256];
    private CubeLut(String name,int n,float[] data,float[] low,float[] high){
        this.name=name;table=data;green=n*3;blue=n*n*3;
        for(int channel=0;channel<3;channel++){
            for(int x=0;x<256;x++){
                float v=(x/255f-low[channel])/(high[channel]-low[channel]);
                float coord=Math.max(0,Math.min(1,v))*(n-1);
                int at=Math.min((int)coord,n-2);
                mix[channel][x]=coord-at;
                index[channel][x]=at*(channel==0?3:channel==1?green:blue);
            }
        }
    }
    private static float number(String s)throws IOException{
        if(s.length()>32)throw new IOException("LUT 数值过长");
        try{
            float n=Float.parseFloat(s);
            if(!Float.isFinite(n) || Math.abs(n)>65536)throw new IOException("LUT 数值无效");
            return n;
        }catch(NumberFormatException e){throw new IOException("无法识别 LUT 数值");}
    }
    private static void triple(StringTokenizer tokens,float[] output,int pos)throws IOException{
        if(tokens.countTokens()!=3)throw new IOException("LUT 每行需要三个颜色数值");
        for(int i=0;i<3;i++)output[pos+i]=number(tokens.nextToken());
    }
    static CubeLut parse(InputStream bytes)throws IOException{
        // Cap both a single line and the whole stream, even for pipe-backed document providers.
        BufferedReader in=new BufferedReader(new InputStreamReader(bytes,StandardCharsets.UTF_8),32768);
        int n=0,pos=0,total=0;
        float[] table=null,low={0,0,0},high={1,1,1};
        String name="自定义";
        StringBuilder line=new StringBuilder();
        for(int ch;;){
            ch=in.read();
            if(++total>24*1024*1024)throw new IOException("LUT 文件过大");
            if((total&65535)==0 && Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            if(total==1 && ch==0xfeff)continue;
            if(ch!='\n' && ch!='\r' && ch!=-1){
                if(line.length()>=2048)throw new IOException("LUT 行过长");
                line.append((char)ch);continue;
            }
            int comment=line.indexOf("#");
            if(comment>=0)line.setLength(comment);
            String s=line.toString().trim();line.setLength(0);
            if(!s.isEmpty()){
                StringTokenizer t=new StringTokenizer(s);
                String field=t.nextToken();
                if("TITLE".equals(field)){
                    String title=s.substring(5).replace("\"","").replaceAll("\\p{C}","").trim();
                    if(!title.isEmpty())name=title.substring(0,Math.min(28,title.length()));
                }else if("LUT_3D_SIZE".equals(field)){
                    if(n!=0 || t.countTokens()!=1)throw new IOException("LUT 尺寸声明重复或不完整");
                    try{n=Integer.parseInt(t.nextToken());}catch(NumberFormatException invalid){throw new IOException("LUT 尺寸无效");}
                    if(n<2 || n>65)throw new IOException("支持 2 到 65 阶 3D LUT");
                    table=new float[n*n*n*3];
                }else if("DOMAIN_MIN".equals(field) || "DOMAIN_MAX".equals(field)){
                    if(pos!=0)throw new IOException("颜色范围应位于表格之前");
                    triple(t,"DOMAIN_MIN".equals(field)?low:high,0);
                }else if("LUT_3D_INPUT_RANGE".equals(field)){
                    if(t.countTokens()!=2 || pos!=0)throw new IOException("LUT 输入范围无效");
                    Arrays.fill(low,number(t.nextToken()));Arrays.fill(high,number(t.nextToken()));
                }else{
                    if(table==null || t.countTokens()!=2)throw new IOException("请选择标准 3D .cube 文件，不支持 1D 或组合表");
                    if(pos>=table.length)throw new IOException("LUT 数据行过多");
                    table[pos++]=number(field);table[pos++]=number(t.nextToken());table[pos++]=number(t.nextToken());
                }
            }
            if(ch==-1)break;
        }
        if(table==null || pos!=table.length)throw new IOException("LUT 数据不完整");
        for(int i=0;i<3;i++)if(!(high[i]>low[i]))throw new IOException("LUT 颜色范围无效");
        return new CubeLut(name,n,table,low,high);
    }

    /** Original baked-in looks sampled on a 17³ lattice, not camera maker profiles. */
    static CubeLut preset(int style){
        if(style==0)return null;
        int n=17,pos=0;
        float[] samples=new float[n*n*n*3];
        for(int b=0;b<n;b++)for(int g=0;g<n;g++)for(int r=0;r<n;r++){
            double x=r/16.0,y=g/16.0,z=b/16.0;
            double l=.25*x+.65*y+.1*z,dark=(1-l)*(1-l),bright=l*l;
            switch(style){
                case 1:
                    x=1.06*x+.04*y+.018-.08*bright;
                    y=1.01*y+.01*x+.009-.017*bright;
                    z=.91*z+.045*dark+.016*bright;break;
                case 2:
                    x=1.07*x-.055+.04*bright+.027*dark;
                    y=.97*y+.055*dark+.005;
                    z=.94*z+.092*dark+.032*y;break;
                case 3:
                    double v=.29*x+.59*y+.12*z;
                    v=.02+.96*(v+.40*v*(1-v)*(2*v-1));
                    x=y=z=v;break;
                case 4:
                    x=.78*x+.13*l+.09;y=.77*y+.14*l+.079;z=.80*z+.11*l+.082;break;
                default:throw new IllegalArgumentException();
            }
            samples[pos++]=(float)x;samples[pos++]=(float)y;samples[pos++]=(float)z;
        }
        return new CubeLut(NAMES[style],n,samples,new float[3],new float[]{1,1,1});
    }

    private float plane(int i,float x,float y){
        float a=table[i]+(table[i+3]-table[i])*x;
        i+=green;
        return a+(table[i]+(table[i+3]-table[i])*x-a)*y;
    }
    private int channel(int p,float x,float y,float z,int base,float weight){
        float a=plane(p,x,y);
        float target=(a+(plane(p+blue,x,y)-a)*z)*255;
        return Math.min(255,Math.max(0,Math.round(base+(target-base)*weight)));
    }
    void apply(int[] argb,int count,int strength){
        if(strength<=0)return;
        float weight=Math.min(strength,100)/100f;
        for(int i=0;i<count;i++){
            int v=argb[i],r=(v>>>16)&255,g=(v>>>8)&255,b=v&255;
            int p=index[0][r]+index[1][g]+index[2][b];
            float x=mix[0][r],y=mix[1][g],z=mix[2][b];
            argb[i]=(v&0xff000000)|(channel(p,x,y,z,r,weight)<<16)|
                    (channel(p+1,x,y,z,g,weight)<<8)|channel(p+2,x,y,z,b,weight);
        }
    }
}
