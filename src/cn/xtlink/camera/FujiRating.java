package cn.xtlink.camera;

import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/** Read only the prefix of a JPEG, or the JPEG embedded in a RAF. Unknown and zero are distinct. */
final class FujiRating {
    static final int MAX_PREFIX=160*1024;
    private static final Pattern XMP=Pattern.compile(
            "(?:xmp|xap):Rating\\s*(?:=\\s*[\"']\\s*|>\\s*)([0-5])\\s*(?:[\"']|<)");
    private final byte[] b;
    private int limit;
    private FujiRating(byte[] data){b=data;limit=b.length;}
    static int read(byte[] data){
        if(data==null || data.length<4)return -1;
        return new FujiRating(data).jpeg();
    }
    private boolean at(int start,String text){
        if(start<0 || start>limit-text.length())return false;
        for(int i=0;i<text.length();i++)if((b[start+i]&255)!=text.charAt(i))return false;
        return true;
    }
    private int word(int i,boolean le){
        return le?(b[i]&255)|((b[i+1]&255)<<8):((b[i]&255)<<8)|(b[i+1]&255);
    }
    private int integer(int i,boolean le){
        return le?word(i,true)|(word(i+2,true)<<16):(word(i,false)<<16)|word(i+2,false);
    }
    private int jpeg(){
        int pos=0;
        if(at(0,"FUJIFILMCCD-RAW ")){
            if(limit<92)return -1;
            pos=integer(84,false);
            if(pos<92 || pos>limit-2)return -1;
        }
        if(word(pos,false)!=0xffd8)return -1;
        pos+=2;
        int result=-1;
        while(pos<=b.length-4 && (b[pos++]&255)==255){
            while(pos<b.length && (b[pos]&255)==255)pos++;
            if(pos>b.length-3)break;
            int type=b[pos++]&255;
            if(type==0xda || type==0xd9)break;
            int size=word(pos,false);
            if(size<2 || size>b.length-pos)break;
            limit=pos+size;
            if(type==0xe1){
                int start=pos+2;
                if(at(start,"Exif\0\0")){
                    int value=exif(start+6);
                    if(value>=0)result=value;
                }else if(at(start,"http://ns.adobe.com/xap/1.0/\0")){
                    Matcher m=XMP.matcher(new String(b,start,size-2,StandardCharsets.UTF_8));
                    if(m.find())return m.group(1).charAt(0)-'0';
                }
            }
            pos=limit;
        }
        return result;
    }
    private int entry(int base,int offset,int tag,boolean le){
        if(offset<0 || offset>limit-base-2)return -1;
        int p=base+offset,n=word(p,le);p+=2;
        if(n>(limit-p)/12)return -1;
        for(int i=0;i<n;i++,p+=12)if(word(p,le)==tag)return p;
        return -1;
    }
    private int value(int p,boolean le){
        if(p<0 || integer(p+4,le)!=1)return -1;
        int type=word(p+2,le);
        int v=type==3?word(p+8,le):type==4?integer(p+8,le):-1;
        return v>=0 && v<=5?v:-1;
    }
    private int exif(int t){
        if(t>limit-8)return -1;
        boolean le=at(t,"II");
        if(!le && !at(t,"MM") || word(t+2,le)!=42)return -1;
        int root=integer(t+4,le);
        int star=value(entry(t,root,0x4746,le),le);
        if(star>=0)return star;
        int ex=entry(t,root,0x8769,le);
        if(ex<0 || word(ex+2,le)!=4 || integer(ex+4,le)!=1)return -1;
        int m=entry(t,integer(ex+8,le),0x927c,le);
        if(m<0)return -1;
        int offset=integer(m+8,le),size=integer(m+4,le);
        if(offset<0 || size<12 || offset>limit-t-size)return -1;
        int maker=t+offset;
        if(!at(maker,"FUJIFILM"))return -1;
        int end=limit;
        limit=maker+size;
        int v=value(entry(maker,integer(maker+8,true),0x1431,true),true);
        limit=end;
        return v;
    }
}
