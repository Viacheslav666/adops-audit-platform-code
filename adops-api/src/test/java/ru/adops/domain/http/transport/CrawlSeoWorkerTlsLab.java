package ru.adops.domain.http.transport;

import ru.adops.app.connector.crawlseo.CrawlSeoConnector;
import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only loopback TLS mapping; production never supplies this socket constructor. */
public final class CrawlSeoWorkerTlsLab implements AutoCloseable {
    private final SSLServerSocket server;private final SSLContext trust;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();private final Future<String> observed;
    private final AtomicInteger dials=new AtomicInteger();
    private static final byte[] PIN=HexFormat.of().parseHex("0a010203");
    private static final String HOST="crawlseo.internal";
    private static final char[] PASSWORD="fixture-only".toCharArray();
    public CrawlSeoWorkerTlsLab(Path dir,String json)throws Exception{
        Path ks=dir.resolve("crawlseo-worker.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN="+HOST,"-ext","SAN=dns:"+HOST,"-validity","30","-storetype","PKCS12","-keystore",ks.toString(),
            "-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("test certificate timeout");}
        if(p.exitValue()!=0)throw new IllegalStateException("test certificate failed");
        KeyStore keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PASSWORD);}
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        var srv=SSLContext.getInstance("TLS","SunJSSE");srv.init(km.getKeyManagers(),null,null);
        var ts=KeyStore.getInstance("PKCS12");ts.load(null,null);ts.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(ts);trust=SSLContext.getInstance("TLS","SunJSSE");trust.init(new KeyManager[0],tm.getTrustManagers(),null);
        server=(SSLServerSocket)srv.getServerSocketFactory().createServerSocket();server.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),0));server.setSoTimeout(12000);
        observed=exec.submit(()->{try(SSLSocket peer=(SSLSocket)server.accept()){
            peer.setSoTimeout(5000);var params=peer.getSSLParameters();params.setApplicationProtocols(new String[]{"http/1.1"});peer.setSSLParameters(params);peer.startHandshake();
            var in=peer.getInputStream();var req=new ByteArrayOutputStream();while(req.size()<8192){int c=in.read();if(c<0)break;req.write(c);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
            byte[] body=json.getBytes(StandardCharsets.UTF_8);peer.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            peer.getOutputStream().write(body);peer.getOutputStream().flush();return req.toString(StandardCharsets.US_ASCII);
        }});
    }
    public CrawlSeoConnector.ReadOnlyTransport transport(){
        var client=new CrawlSeoPinnedHttp11(new CrawlSeoPinnedHttp11.Config(URI.create("https://"+HOST+":8443"),new PublicAddress(PIN),"site1"),()->new Socket(Proxy.NO_PROXY){
            InetSocketAddress requested;
            @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
                requested=(InetSocketAddress)endpoint;if(requested.isUnresolved()||!java.util.Arrays.equals(requested.getAddress().getAddress(),PIN)||requested.getPort()!=8443)throw new AssertionError("Unexpected pinned endpoint");
                dials.incrementAndGet();super.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),server.getLocalPort()),timeout);
            }
            @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
            @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
        },trust.getSocketFactory());
        return g->{if(!g.uri().equals(client.exactUri("crawl1",500)))throw new AssertionError("Unexpected URI");
            char[] key="fixture_key-123".toCharArray();try{var r=client.get("crawl1",500,key,5000,g.maxBytes());return new CrawlSeoConnector.Reply(r.status(),r.mediaType(),r.contentEncoding(),r.body());}
            finally{java.util.Arrays.fill(key,'\0');}
        };
    }
    public int dials(){return dials.get();}
    public String request()throws Exception{return observed.get(10,TimeUnit.SECONDS);}
    @Override public void close()throws IOException{server.close();exec.shutdownNow();}
}
