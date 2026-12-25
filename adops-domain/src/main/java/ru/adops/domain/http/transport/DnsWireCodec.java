package ru.adops.domain.http.transport;

import ru.adops.domain.scope.OwnershipVerificationPolicy.TxtRecord;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded, deliberately conservative DNS subset for single-question IN A/AAAA/TXT over TLS.
 * RFC1035 framing/records/names, RFC7858 transport; no EDNS, DNSSEC interpretation, aliases or fallback.
 */
final class DnsWireCodec {
    static final int A=1, AAAA=28, TXT=16, IN=1;
    private static final int CNAME=5, DNAME=39, NS=2, SOA=6, OPT=41;
    static final int MAX_FRAME=65_535, MAX_RECORDS=192, MAX_ANSWERS=64;
    private static final int MAX_SECTION_RECORDS=64;

    record Query(int id,String absoluteName,int type,byte[] bytes) {
        Query{bytes=bytes.clone();}
        @Override public byte[] bytes(){return bytes.clone();}
    }
    record Parsed(int rcode,boolean complete,boolean truncated,boolean aliasEncountered,
                  List<ControlledRawDnsResolver.Record> addresses,List<TxtRecord> txt){
        Parsed{addresses=List.copyOf(addresses);txt=List.copyOf(txt);}
    }

    static Query query(int id,String absoluteName,int type){
        if(id<0||id>65535||(type!=A&&type!=AAAA&&type!=TXT)||!queryName(absoluteName))
            throw invalid();
        var out=new ByteArrayOutputStream(280);
        u16(out,id);u16(out,0x0100);u16(out,1);u16(out,0);u16(out,0);u16(out,0); // RD, one IN Q
        String[] labels=absoluteName.substring(0,absoluteName.length()-1).split("\\.",-1);
        for(String label:labels){
            out.write(label.length());
            for(int i=0;i<label.length();i++)out.write(label.charAt(i));
        }
        out.write(0);u16(out,type);u16(out,IN);
        return new Query(id,absoluteName,type,out.toByteArray());
    }
    private static boolean queryName(String name){
        if(name==null||name.length()<2||name.length()>254||!name.endsWith(".")||
            !name.equals(name.toLowerCase(Locale.ROOT)))return false;
        String[] labels=name.substring(0,name.length()-1).split("\\.",-1);
        for(String l:labels)if(l.length()<1||l.length()>63||!l.matches("[a-z0-9_-]+"))return false;
        return true;
    }

    static Parsed parse(byte[] packet,Query expected,int maxAnswers){
        if(packet==null||packet.length<12||packet.length>MAX_FRAME||expected==null||
            maxAnswers<1||maxAnswers>MAX_ANSWERS)throw invalid();
        var c=new Cursor(packet);
        int id=c.u16(),flags=c.u16(),qd=c.u16(),an=c.u16(),ns=c.u16(),ar=c.u16();
        // QR response, standard QUERY opcode, RD echoed, reserved Z bit zero, exact single question.
        if(id!=expected.id()||(flags&0x8000)==0||(flags&0x7800)!=0||(flags&0x0100)==0||
            (flags&0x0040)!=0||qd!=1)throw invalid();
        String question=c.name(packet.length);int qt=c.u16(),qc=c.u16();
        if(!expected.absoluteName().equals(question)||qt!=expected.type()||qc!=IN)throw invalid();
        int rcode=flags&15;boolean truncated=(flags&0x0200)!=0;
        // A truncated response may have incomplete RR sections; never infer answers in it.
        if(truncated)return new Parsed(rcode,false,true,false,List.of(),List.of());
        if(an>maxAnswers||ns>MAX_SECTION_RECORDS||ar>MAX_SECTION_RECORDS||
            an+ns+ar>MAX_RECORDS)throw invalid();
        boolean alias=false,unexpected=false,authorityNs=false;
        var addresses=new ArrayList<ControlledRawDnsResolver.Record>();
        var txt=new ArrayList<TxtRecord>();
        for(int i=0;i<an+ns+ar;i++){
            boolean answer=i<an,authority=i>=an&&i<an+ns;
            String owner=c.name(packet.length);int type=c.u16(),clazz=c.u16();
            c.skip(4); // TTL; this observation does not promote proof or assign validity.
            int rdlength=c.u16(),end=c.end(rdlength);
            // No EDNS request and no extended RCODE support; unsolicited OPT fails closed.
            if(type==OPT)throw invalid();
            if(answer&&clazz!=IN)throw invalid();
            if(type==CNAME||type==DNAME){
                if(clazz!=IN)throw invalid();
                c.name(end);if(c.pos!=end)throw invalid();
                alias=true;continue;
            }
            if(type==NS){
                if(clazz!=IN)throw invalid();
                c.name(end);if(c.pos!=end)throw invalid();
                if(authority)authorityNs=true;
                if(answer)unexpected=true;
                continue;
            }
            if(type==SOA){
                if(clazz!=IN)throw invalid();
                c.name(end);c.name(end);
                if(c.pos+20!=end)throw invalid();
                c.skip(20);
                if(answer)unexpected=true;
                continue;
            }
            if(!answer){
                // Authority/additional RRs are never address/challenge evidence. Unknown RDATA
                // is length-skipped; later compression pointers cannot enter it unless names
                // have been independently parsed above.
                c.pos=end;continue;
            }
            if(type!=expected.type()){
                unexpected=true;c.pos=end;continue;
            }
            if(type==TXT){
                if(rdlength==0)throw invalid();
                var chunks=new ArrayList<byte[]>();
                while(c.pos<end){
                    if(chunks.size()>=64)throw invalid();
                    int bytes=c.u8(end);
                    if(bytes>end-c.pos)throw invalid();
                    chunks.add(c.bytes(bytes));
                }
                // Unrelated TXT owner is retained as unrelated metadata for pure exact-owner policy.
                txt.add(new TxtRecord(owner,chunks));
            }else if(type==A||type==AAAA){
                if(rdlength!=(type==A?4:16))throw invalid();
                byte[] raw=c.bytes(rdlength);
                if(!owner.equals(expected.absoluteName())){unexpected=true;continue;}
                addresses.add(new ControlledRawDnsResolver.Record(type==A?ControlledRawDnsResolver.Type.A:ControlledRawDnsResolver.Type.AAAA,raw));
            }else throw invalid();
            if(c.pos!=end)throw invalid();
        }
        if(c.pos!=packet.length)throw invalid();
        // Recursive resolver expected: absence of RA or a referral (NS authority, conservative first profile)
        // cannot establish complete target answers. Alias/unexpected answer never becomes proof.
        boolean complete=(flags&0x0080)!=0&&!alias&&!unexpected&&!authorityNs;
        return new Parsed(rcode,complete,false,alias,addresses,txt);
    }

    private static final class Cursor{
        final byte[] b;int pos;
        // Previously parsed literal label boundaries -> fully resolved canonical suffix.
        // No recursive pointer traversal, no pointer into opaque RDATA/header/label contents,
        // no forward/self pointer. A pointer to a previously compressed suffix is safe only
        // via a known literal boundary already resolved. Pointer-only offsets not cached.
        final Map<Integer,String> suffixes=new HashMap<>();
        Cursor(byte[] b){this.b=Objects.requireNonNull(b);}
        int u8(int limit){if(limit<0||limit>b.length||pos<0||pos>=limit)throw invalid();return b[pos++]&255;}
        int u16(){return u8(b.length)*256+u8(b.length);}
        int end(int n){if(n<0||n>b.length-pos)throw invalid();return pos+n;}
        void skip(int n){pos=end(n);}
        byte[] bytes(int n){int end=end(n);byte[] result=java.util.Arrays.copyOfRange(b,pos,end);pos=end;return result;}
        String name(int limit){
            var positions=new ArrayList<Integer>();var starts=new ArrayList<Integer>();
            StringBuilder name=new StringBuilder(254);
            for(;;){
                int offset=pos,length=u8(limit);
                if(length==0){
                    remember(offset,".");
                    if(name.length()==0)name.append('.');
                    break;
                }
                if((length&0xc0)==0xc0){
                    int target=((length&63)<<8)|u8(limit);
                    String suffix=suffixes.get(target);
                    if(target>=offset||suffix==null)throw invalid();
                    if(name.length()==0||!suffix.equals("."))name.append(suffix);
                    break;
                }
                if((length&0xc0)!=0||length>63||length>limit-pos||name.length()+length+1>254)throw invalid();
                positions.add(offset);starts.add(name.length());
                for(int i=0;i<length;i++){
                    int ch=u8(limit);
                    if(ch>='A'&&ch<='Z')ch+=32;
                    if(!(ch>='a'&&ch<='z'||ch>='0'&&ch<='9'||ch=='_'||ch=='-'))throw invalid();
                    name.append((char)ch);
                }
                name.append('.');
            }
            if(name.length()>254||name.length()==0)throw invalid();
            String full=name.toString();
            for(int i=0;i<positions.size();i++)remember(positions.get(i),full.substring(starts.get(i)));
            return full;
        }
        void remember(int offset,String name){
            String old=suffixes.putIfAbsent(offset,name);
            if(old!=null&&!old.equals(name))throw invalid();
        }
    }
    private static void u16(ByteArrayOutputStream out,int value){out.write(value>>>8);out.write(value);}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid bounded DNS message");}
}
