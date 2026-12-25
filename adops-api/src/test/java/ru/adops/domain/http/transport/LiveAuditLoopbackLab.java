package ru.adops.domain.http.transport;

import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Test-local HTTP and HTTPS fixture. Maps only expected numeric endpoint to loopback. */
public final class LiveAuditLoopbackLab implements AutoCloseable {
    private static final char[] PASSWORD="fixture-only".toCharArray();
    private static final byte[] PIN={8,8,8,8},LOOP={127,0,0,1};
    private final ServerSocket http;private final SSLServerSocket https;private final SSLContext trust;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();private final Future<String> plain,secure;
    private final AtomicInteger dials=new AtomicInteger();
    public LiveAuditLoopbackLab(Path temp)throws Exception{
        this(temp,"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 2\r\n\r\nok".getBytes(StandardCharsets.US_ASCII));
    }
    /** Explicit test-only TLS response (including malformed/partial bodies); maps only numeric pin to loopback. */
    public LiveAuditLoopbackLab(Path temp,byte[] secureResponse)throws Exception{
        if(secureResponse==null||secureResponse.length>1_100_000)throw new IllegalArgumentException("Invalid bounded fixture response");
        byte[] response=secureResponse.clone();
        Path ks=temp.resolve("live-v2.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN=example.com","-ext","SAN=dns:example.com","-validity","30","-storetype","PKCS12",
            "-keystore",ks.toString(),"-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("Lab certificate timeout");}
        if(p.exitValue()!=0)throw new IllegalStateException("Lab certificate failure");
        var keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PASSWORD);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        var srv=SSLContext.getInstance("TLS","SunJSSE");srv.init(km.getKeyManagers(),null,null);
        var ts=KeyStore.getInstance("PKCS12");ts.load(null,null);ts.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(ts);
        trust=SSLContext.getInstance("TLS","SunJSSE");trust.init(new KeyManager[0],tm.getTrustManagers(),null);
        http=new ServerSocket();https=(SSLServerSocket)srv.getServerSocketFactory().createServerSocket();
        for(ServerSocket server:new ServerSocket[]{http,https}){server.bind(new InetSocketAddress(InetAddress.getByAddress(LOOP),0));server.setSoTimeout(10000);}
        plain=exec.submit(()->serve(http,"HTTP/1.1 301 Moved\r\nLocation: https://example.com/\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII)));
        secure=exec.submit(()->serve(https,response));
    }
    private static String serve(ServerSocket server,byte[] response)throws Exception{
        try(Socket peer=server.accept()){
            peer.setSoTimeout(4000);
            if(peer instanceof SSLSocket tls){var params=tls.getSSLParameters();params.setApplicationProtocols(new String[]{"http/1.1"});tls.setSSLParameters(params);tls.startHandshake();}
            var in=peer.getInputStream();var req=new ByteArrayOutputStream();while(req.size()<8192){int c=in.read();if(c<0)break;req.write(c);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
            peer.getOutputStream().write(response);peer.getOutputStream().flush();return req.toString(StandardCharsets.US_ASCII);
        }
    }
    public PinnedConnector connector(){return new PinnedSocketHttp11Connector(()->new Socket(Proxy.NO_PROXY){
        InetSocketAddress requested;
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
            requested=(InetSocketAddress)endpoint;int port=requested.getPort();
            if(requested.isUnresolved()||!java.util.Arrays.equals(requested.getAddress().getAddress(),PIN)||(port!=80&&port!=443))throw new AssertionError("Unexpected lab endpoint");
            dials.incrementAndGet();super.connect(new InetSocketAddress(InetAddress.getByAddress(LOOP),port==80?http.getLocalPort():https.getLocalPort()),timeout);
        }
        @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
        @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
    },trust.getSocketFactory());}
    public int dials(){return dials.get();}
    public String plain()throws Exception{return plain.get(5,TimeUnit.SECONDS);}
    public String secure()throws Exception{return secure.get(5,TimeUnit.SECONDS);}
    @Override public void close()throws IOException{http.close();https.close();exec.shutdownNow();}
}
