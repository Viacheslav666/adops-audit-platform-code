package ru.adops.domain.http.transport;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DnsWireCodecTest {
    static final int FLAGS=0x8180;
    static final String HOST="www.example.com.",TXT_HOST="_adops-verify.example.com.";
    static byte[] hex(String s){return HexFormat.of().parseHex(s);}
    static DnsWireCodec.Query q(int type){return DnsWireCodec.query(0x1234,type==DnsWireCodec.TXT?TXT_HOST:HOST,type);}
    static void u16(ByteArrayOutputStream out,int v){out.write(v>>>8);out.write(v);}
    static byte[] concat(byte[]... parts){var out=new ByteArrayOutputStream();for(byte[] p:parts)out.writeBytes(p);return out.toByteArray();}
    static byte[] name(String absolute){var out=new ByteArrayOutputStream();if(!absolute.equals(".")){
        for(String l:absolute.substring(0,absolute.length()-1).split("\\.")){out.write(l.length());out.writeBytes(l.getBytes(java.nio.charset.StandardCharsets.US_ASCII));}}
        out.write(0);return out.toByteArray();}
    static byte[] rr(byte[] owner,int type,int clazz,byte[] rdata){
        var out=new ByteArrayOutputStream();out.writeBytes(owner);u16(out,type);u16(out,clazz);out.writeBytes(hex("0000003c"));u16(out,rdata.length);out.writeBytes(rdata);return out.toByteArray();
    }
    static byte[] rr(int type,byte[] rdata){return rr(hex("c00c"),type,1,rdata);}
    static byte[] txt(String... chunks){var out=new ByteArrayOutputStream();for(String chunk:chunks){byte[] b=chunk.getBytes(java.nio.charset.StandardCharsets.US_ASCII);out.write(b.length);out.writeBytes(b);}return out.toByteArray();}
    static byte[] response(DnsWireCodec.Query q,int flags,int an,int ns,int ar,byte[]... records){
        var out=new ByteArrayOutputStream();u16(out,q.id());u16(out,flags);u16(out,1);u16(out,an);u16(out,ns);u16(out,ar);
        byte[] raw=q.bytes();out.write(raw,12,raw.length-12);for(byte[] record:records)out.writeBytes(record);return out.toByteArray();
    }
    static byte[] replace(byte[] input,int pos,int value){byte[] copy=input.clone();copy[pos]=(byte)value;return copy;}

    @Test void exactQueryWireAndDefensiveBytes(){
        var query=q(DnsWireCodec.A);
        assertArrayEquals(hex("12340100000100000000000003777777076578616d706c6503636f6d0000010001"),query.bytes());
        query.bytes()[0]=0;assertEquals(0x12,query.bytes()[0]);
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.query(1,"example.com",1));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.query(1,"Example.COM.",1));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.query(1,"example.com.",255));
    }
    @Test void compressedOwnerAndLiteralPrefixToKnownSuffix(){
        var query=q(DnsWireCodec.A);
        var first=rr(DnsWireCodec.A,hex("08080808"));
        // Question suffix example.com begins at offset 16; a literal www label may point there.
        var second=rr(hex("03777777c010"),DnsWireCodec.A,1,hex("01010101"));
        var result=DnsWireCodec.parse(response(query,FLAGS,2,0,0,first,second),query,10);
        assertTrue(result.complete());assertEquals(2,result.addresses().size());
        assertArrayEquals(hex("08080808"),result.addresses().getFirst().address());
        assertArrayEquals(hex("01010101"),result.addresses().get(1).address());
    }
    @Test void rawMappedAaaaPreservedNotCoerced(){
        var query=q(DnsWireCodec.AAAA);byte[] mapped=hex("00000000000000000000ffff08080808");
        var result=DnsWireCodec.parse(response(query,FLAGS,1,0,0,rr(DnsWireCodec.AAAA,mapped)),query,10);
        assertTrue(result.complete());assertArrayEquals(mapped,result.addresses().getFirst().address());
        assertFalse(new PublicAddress(result.addresses().getFirst().address()).isPublic());
        assertEquals(ControlledRawDnsResolver.Type.AAAA,result.addresses().getFirst().type());
    }
    @Test void txtChunksAndUnrelatedOwnerPreservedAsSeparateRecords(){
        var query=q(DnsWireCodec.TXT);
        var result=DnsWireCodec.parse(response(query,FLAGS,2,0,0,
            rr(DnsWireCodec.TXT,txt("ab","","cd")),rr(name("_other.example.com."),DnsWireCodec.TXT,1,txt("unrelated"))),query,64);
        assertTrue(result.complete());assertEquals(2,result.txt().size());assertEquals(TXT_HOST,result.txt().getFirst().absoluteOwner());
        assertEquals(3,result.txt().getFirst().chunks().size());assertArrayEquals(new byte[]{'a','b'},result.txt().getFirst().chunks().getFirst());
        assertEquals("_other.example.com.",result.txt().get(1).absoluteOwner());
    }
    @Test void strictIdQuestionClassFlagsAndTrailingBytes(){
        var query=q(DnsWireCodec.A);byte[] valid=response(query,FLAGS,0,0,0);
        int qtype=valid.length-4,qclass=valid.length-2;
        for(byte[] malformed:List.of(replace(valid,0,0),replace(valid,2,0x01),replace(valid,2,0x89),
            replace(valid,2,0x80),replace(valid,3,0xc0),replace(valid,5,0),replace(valid,5,2),
            replace(valid,13,'x'),replace(valid,qtype+1,28),replace(valid,qclass+1,3),
            concat(valid,new byte[]{0}),Arrays.copyOf(valid,valid.length-1))){
            assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(malformed,query,10));
        }
    }
    @Test void invalidCompressionNeverChasesUnknownOrForwardOffsets(){
        var query=q(DnsWireCodec.A);int ownerOffset=query.bytes().length;
        for(byte[] owner:List.of(hex("c000"),hex("c00d"),hex("c0ff"),
            new byte[]{(byte)0xc0,(byte)ownerOffset},new byte[]{(byte)0xc0,(byte)(ownerOffset+2)},
            hex("4000"),hex("8000"),hex("c0"))){
            var invalid=response(query,FLAGS,1,0,0,rr(owner,DnsWireCodec.A,1,hex("08080808")));
            assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(invalid,query,10));
        }
        // Never allow pointer to unknown opaque RDATA that happens to look like a prior name.
        byte[] unknown=rr(hex("c00c"),99,1,name(HOST));
        int opaqueOffset=ownerOffset+12;
        var bad=response(query,FLAGS,2,0,0,unknown,rr(new byte[]{(byte)0xc0,(byte)opaqueOffset},DnsWireCodec.A,1,hex("08080808")));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(bad,query,10));
    }
    @Test void malformedRdataAndCountsRejected(){
        var a=q(DnsWireCodec.A);var txt=q(DnsWireCodec.TXT);
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(a,FLAGS,1,0,0,rr(DnsWireCodec.A,hex("080808"))),a,10));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(a,FLAGS,1,0,0,rr(hex("c00c"),1,3,hex("08080808"))),a,10));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(txt,FLAGS,1,0,0,rr(DnsWireCodec.TXT,hex("036162"))),txt,64));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(txt,FLAGS,1,0,0,rr(DnsWireCodec.TXT,new byte[0])),txt,64));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(txt,FLAGS,1,0,0,rr(DnsWireCodec.TXT,new byte[65])),txt,64));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(a,FLAGS,11,0,0),a,10));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(a,FLAGS,0,65,0),a,10));
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(a,FLAGS,1,0,0),a,10));
    }
    @Test void rcodeTruncationReferralAliasUnexpectedAndNodata(){
        var query=q(DnsWireCodec.A);
        var truncated=DnsWireCodec.parse(response(query,FLAGS|0x0200,100,100,100),query,10);
        assertTrue(truncated.truncated());assertFalse(truncated.complete());assertTrue(truncated.addresses().isEmpty());
        var nx=DnsWireCodec.parse(response(query,FLAGS|3,0,0,0),query,10);assertEquals(3,nx.rcode());assertTrue(nx.complete());
        assertFalse(DnsWireCodec.parse(response(query,0x8100,0,0,0),query,10).complete());
        for(int aliasType:List.of(5,39)){
            var alias=DnsWireCodec.parse(response(query,FLAGS,1,0,0,rr(aliasType,name("alias.example.com."))),query,10);
            assertTrue(alias.aliasEncountered());assertFalse(alias.complete());
        }
        var referral=DnsWireCodec.parse(response(query,FLAGS,0,1,0,rr(2,name("ns.example.com."))),query,10);
        assertFalse(referral.complete());
        var unexpected=DnsWireCodec.parse(response(query,FLAGS,1,0,0,rr(16,txt("not an address"))),query,10);
        assertFalse(unexpected.complete());
        byte[] soa=concat(name("ns.example.com."),name("hostmaster.example.com."),new byte[20]);
        var nodata=DnsWireCodec.parse(response(query,FLAGS,0,1,0,rr(6,soa)),query,10);
        assertTrue(nodata.complete());assertTrue(nodata.addresses().isEmpty());
        assertFalse(DnsWireCodec.parse(response(query,FLAGS,0,2,0,rr(2,name("ns.example.com.")),rr(6,soa)),query,10).complete());
        var glue=DnsWireCodec.parse(response(query,FLAGS,0,0,1,rr(1,hex("08080808"))),query,10);
        assertTrue(glue.complete());assertTrue(glue.addresses().isEmpty());
        assertThrows(IllegalArgumentException.class,()->DnsWireCodec.parse(response(query,FLAGS,0,0,1,rr(41,new byte[0])),query,10));
    }
}
