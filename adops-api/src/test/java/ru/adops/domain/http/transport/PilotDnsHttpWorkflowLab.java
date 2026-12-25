package ru.adops.domain.http.transport;

import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Test-local mapped DNS-over-TLS and HTTPS endpoints, actual wire and TLS, never external I/O. */
public final class PilotDnsHttpWorkflowLab implements AutoCloseable {
    private static final char[] PW="fixture-only".toCharArray();
    private static final String HOST="example.com";
    private static final PublicAddress PIN=new PublicAddress(new byte[]{8,8,8,8});
    private static final byte[] LOOP={127,0,0,1};
    private final SSLServerSocket dns,http;
    private final SSLContext trust;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();
    private final Future<Integer> dnsReads,httpReads;
    private final AtomicInteger dnsDials=new AtomicInteger(),httpDials=new AtomicInteger();
    public PilotDnsHttpWorkflowLab(Path temp,String token,int dnsCount,int httpCount)throws Exception{
        Path ks=temp.resolve("pilot-live.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN="+HOST,"-ext","SAN=dns:"+HOST,
            "-validity","30","-storetype","PKCS12","-keystore",ks.toString(),"-storepass",new String(PW),"-keypass",new String(PW)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("Lab certificate timeout");}
        if(p.exitValue()!=0)throw new IllegalStateException("Lab certificate invalid");
        var keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PW);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PW);
        var srv=SSLContext.getInstance("TLS","SunJSSE");srv.init(km.getKeyManagers(),null,null);
        var ts=KeyStore.getInstance("PKCS12");ts.load(null,null);ts.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(ts);trust=SSLContext.getInstance("TLS","SunJSSE");trust.init(new KeyManager[0],tm.getTrustManagers(),null);
        dns=(SSLServerSocket)srv.getServerSocketFactory().createServerSocket();http=(SSLServerSocket)srv.getServerSocketFactory().createServerSocket();
        for(var server:List.of(dns,http)){server.bind(new InetSocketAddress(InetAddress.getByAddress(LOOP),0));server.setSoTimeout(10000);}
        dnsReads=exec.submit(()->{int n=0;for(;n<dnsCount;n++)try(SSLSocket peer=(SSLSocket)dns.accept()){
            handshake(peer,"dot");var in=new DataInputStream(peer.getInputStream());int len=in.readUnsignedShort();byte[] raw=in.readNBytes(len);
            int type=n==0&&token!=null?DnsWireCodec.TXT:n==(token==null?0:1)?DnsWireCodec.A:DnsWireCodec.AAAA;
            String name=type==DnsWireCodec.TXT?"_adops-verify."+HOST+".":HOST+".";
            var q=DnsWireCodec.query((raw[0]&255)*256+(raw[1]&255),name,type);
            if(!Arrays.equals(q.bytes(),raw))throw new AssertionError("Unexpected local DNS question");
            byte[] data=type==DnsWireCodec.TXT?txt(token):type==DnsWireCodec.A?PIN.bytes():null;
            byte[] response=response(raw,type,data);var out=new DataOutputStream(peer.getOutputStream());out.writeShort(response.length);out.write(response);out.flush();
        }return n;});
        httpReads=exec.submit(()->{int n=0;for(;n<httpCount;n++)try(SSLSocket peer=(SSLSocket)http.accept()){
            handshake(peer,"http/1.1");var in=peer.getInputStream();var req=new ByteArrayOutputStream();while(req.size()<8192){int c=in.read();if(c<0)break;req.write(c);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
            String raw=req.toString(StandardCharsets.US_ASCII);if(!raw.startsWith("GET /missing HTTP/1.1\r\nHost: "+HOST+"\r\n")||raw.contains("Authorization:"))throw new AssertionError("Unexpected local HTTPS request");
            peer.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Type: text/html\r\nContent-Length: 7\r\n\r\nmissing".getBytes(StandardCharsets.US_ASCII));peer.getOutputStream().flush();
        }return n;});
    }
    private static void handshake(SSLSocket peer,String protocol)throws IOException{
        peer.setSoTimeout(5000);var params=peer.getSSLParameters();params.setApplicationProtocols(new String[]{protocol});peer.setSSLParameters(params);peer.startHandshake();
        if(((ExtendedSSLSession)peer.getSession()).getRequestedServerNames().stream().noneMatch(n->n instanceof SNIHostName sh&&HOST.equals(sh.getAsciiName())))throw new AssertionError("Wrong local TLS SNI");
    }
    private static byte[] txt(String token)throws IOException{byte[] value=token.getBytes(StandardCharsets.US_ASCII);var out=new ByteArrayOutputStream();out.write(value.length);out.write(value);return out.toByteArray();}
    private static byte[] response(byte[] q,int type,byte[] data)throws IOException{
        byte[] raw=q.clone();raw[2]=(byte)0x81;raw[3]=(byte)0x80;raw[6]=0;raw[7]=(byte)(data==null?0:1);
        var bytes=new ByteArrayOutputStream();bytes.write(raw);
        if(data!=null)try(var out=new DataOutputStream(bytes)){out.writeShort(0xc00c);out.writeShort(type);out.writeShort(1);out.writeInt(60);out.writeShort(data.length);out.write(data);}
        return bytes.toByteArray();
    }
    private Socket socket(int port){return new Socket(Proxy.NO_PROXY){
        InetSocketAddress requested;
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
            requested=(InetSocketAddress)endpoint;if(requested.isUnresolved()||!Arrays.equals(requested.getAddress().getAddress(),PIN.bytes())||requested.getPort()!=port)throw new AssertionError("Unexpected logical pin");
            (port==853?dnsDials:httpDials).incrementAndGet();super.connect(new InetSocketAddress(InetAddress.getByAddress(LOOP),port==853?dns.getLocalPort():http.getLocalPort()),timeout);
        }
        @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
        @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
    };}
    public AuthenticatedDnsOverTls dns(Runnable hook){return new AuthenticatedDnsOverTls(new AuthenticatedDnsOverTls.Config(PIN,HOST,"pilot-resolver","v1"),()->socket(853),trust.getSocketFactory(),Clock.systemUTC(),hook);}
    public PinnedConnector http(Runnable hook){return new PinnedSocketHttp11Connector(()->socket(443),trust.getSocketFactory(),hook);}
    public int dnsDials(){return dnsDials.get();}public int httpDials(){return httpDials.get();}
    public int dnsReads()throws Exception{return dnsReads.get(5,TimeUnit.SECONDS);}public int httpReads()throws Exception{return httpReads.get(5,TimeUnit.SECONDS);}
    @Override public void close()throws IOException{dns.close();http.close();exec.shutdownNow();}
}
