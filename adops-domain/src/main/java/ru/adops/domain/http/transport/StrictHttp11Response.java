package ru.adops.domain.http.transport;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Conservative single-response parser, no pooling or protocol upgrade, bounded before app allocation. */
final class StrictHttp11Response {
    private static final Pattern NAME=Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final Pattern STATUS=Pattern.compile("HTTP/1\\.[01] ([2-5][0-9]{2})(?: [ -~]*)?");
    private static final int MAX_CHUNKS=4096;
    record Parsed(int status,List<Header> headers,byte[] body,boolean completeBody){}

    static Parsed read(Socket socket,PinnedGet request,long deadline) throws IOException {
        var input=new TimedInput(socket,request.readTimeoutMs(),deadline);
        var control=new Control(input,request.maxHeaderBytes());
        String statusLine=control.line();var matcher=STATUS.matcher(statusLine);
        // 1xx/101/invalid protocol are unsupported and fail closed.
        if(!matcher.matches())throw malformed();
        int status=Integer.parseInt(matcher.group(1));var headers=new ArrayList<Header>();
        for(;;){
            String line=control.line();
            if(line.isEmpty())break;
            if(headers.size()>=request.maxHeaderValues())throw malformed();
            int colon=line.indexOf(':');
            if(colon<=0||!NAME.matcher(line.substring(0,colon)).matches())throw malformed();
            String value=line.substring(colon+1);
            if(value.chars().anyMatch(c->(c<32&&c!=9)||c>126))throw malformed();
            headers.add(new Header(line.substring(0,colon),stripOws(value)));
        }
        var ce=values(headers,"content-encoding");var cl=values(headers,"content-length");
        var te=values(headers,"transfer-encoding");
        if(ce.size()>1||(!ce.isEmpty()&&!ce.getFirst().equalsIgnoreCase("identity")))throw malformed();
        if((statusLine.startsWith("HTTP/1.0")&&!te.isEmpty())||cl.size()>1||te.size()>1||(!te.isEmpty()&&(!te.getFirst().equalsIgnoreCase("chunked")||!cl.isEmpty())))
            throw malformed();
        // Unprocessed trailers could carry semantics; reject advertised/actual trailers.
        if(!values(headers,"trailer").isEmpty())throw malformed();
        long length=-1;
        if(!cl.isEmpty()){
            String n=cl.getFirst();if(!n.matches("[0-9]{1,19}"))throw malformed();
            try{length=Long.parseLong(n);}catch(NumberFormatException e){throw malformed();}
        }
        if(status==204){
            if(length!=-1||!te.isEmpty())throw malformed();
            return new Parsed(status,List.copyOf(headers),new byte[0],true);
        }
        if(status==304){
            if(!te.isEmpty())throw malformed();
            return new Parsed(status,List.copyOf(headers),new byte[0],true);
        }
        if(status==205){
            if(length>0||!te.isEmpty())throw malformed();
            // If not explicitly framed, require EOF and reject any body below.
            if(length==0)return new Parsed(status,List.copyOf(headers),new byte[0],true);
        }
        int cap=request.maxBodyBytes();
        var body=new BoundedBody(length>=0?(int)Math.min(length,cap):cap);
        boolean complete;
        if(length>=0){
            int n=(int)Math.min(length,cap);
            input.exact(body,n);
            complete=length<=cap;
        }else if(!te.isEmpty()){
            complete=chunks(input,control,body,cap);
        }else{
            // Close-delimited body: at exact cap conservatively incomplete rather than reading a
            // byte beyond allowance to determine EOF.
            complete=input.untilEof(body,cap);
        }
        if(status==205&&(!complete||body.size()!=0))throw malformed();
        return new Parsed(status,List.copyOf(headers),body.toByteArray(),complete);
    }

    private static boolean chunks(TimedInput in,Control control,BoundedBody body,int cap) throws IOException {
        int count=0;
        for(;;){
            if(++count>MAX_CHUNKS)throw malformed();
            String size=control.line();
            // Extensions are unsupported; don't silently accept unbounded metadata.
            if(!size.matches("[0-9A-Fa-f]{1,16}"))throw malformed();
            long n;try{n=Long.parseLong(size,16);}catch(NumberFormatException e){throw malformed();}
            if(n==0){if(!control.line().isEmpty())throw malformed();return true;}
            int remaining=cap-body.size();
            int take=(int)Math.min(n,remaining);in.exact(body,take);
            if(n>remaining)return false;
            control.crlf();
        }
    }
    private static List<String> values(List<Header> h,String name){
        return h.stream().filter(x->x.name().equalsIgnoreCase(name)).map(Header::value).toList();
    }
    private static String stripOws(String value){
        int from=0,to=value.length();
        while(from<to&&(value.charAt(from)==' '||value.charAt(from)=='\t'))from++;
        while(to>from&&(value.charAt(to-1)==' '||value.charAt(to-1)=='\t'))to--;
        return value.substring(from,to);
    }
    private static IOException malformed(){return new IOException("Invalid HTTP framing");}

    /** One shared control-byte cap for status line, header block and chunk framing. */
    private static final class Control{
        final TimedInput in;int remaining;final byte[] lineBuffer;
        Control(TimedInput in,int budget){this.in=in;this.remaining=budget;this.lineBuffer=new byte[budget];}
        int next() throws IOException{
            if(remaining<=0)throw malformed();
            remaining--;int c=in.one();if(c<0)throw malformed();return c;
        }
        String line() throws IOException{
            int length=0;
            for(;;){
                int c=next();
                if(c=='\r'){if(next()!='\n')throw malformed();return new String(lineBuffer,0,length,StandardCharsets.US_ASCII);}
                if(c=='\n'||(c<32&&c!='\t')||c>126)throw malformed();
                lineBuffer[length++]=(byte)c;
            }
        }
        void crlf()throws IOException{if(next()!='\r'||next()!='\n')throw malformed();}
    }
    /** Exact allocated capacity: no doubling beyond cap. */
    private static final class BoundedBody {
        final byte[] bytes;int length;
        BoundedBody(int cap){bytes=new byte[cap];}
        int size(){return length;}
        byte[] toByteArray(){return java.util.Arrays.copyOf(bytes,length);}
    }
    private static final class TimedInput{
        final Socket socket;final InputStream in;final int readMs;final long deadline;
        TimedInput(Socket socket,int readMs,long deadline)throws IOException{
            this.socket=socket;this.in=socket.getInputStream();this.readMs=readMs;this.deadline=deadline;
        }
        void timeout()throws IOException{
            socket.setSoTimeout(Math.min(readMs,PinnedSocketHttp11Connector.remainingMs(deadline)));
        }
        int one()throws IOException{timeout();return in.read();}
        int many(BoundedBody out,int n)throws IOException{
            if(n<1||n>out.bytes.length-out.length)throw malformed();
            timeout();int count=in.read(out.bytes,out.length,n);
            if(count==0||count>n)throw malformed();if(count>0)out.length+=count;return count;
        }
        void exact(BoundedBody out,int n)throws IOException{
            int left=n;while(left>0){int read=many(out,Math.min(8192,left));if(read<0)throw malformed();left-=read;}
        }
        boolean untilEof(BoundedBody out,int cap)throws IOException{
            while(out.size()<cap){if(many(out,Math.min(8192,cap-out.size()))<0)return true;}
            return false;
        }
    }
}
