package ru.adops.domain.http.transport;

import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual TLS fixture with loopback-only sockets and exact mapped administrative pin. */
public final class OpenSeoWorkflowTlsLab implements AutoCloseable {
    private static final char[] PASSWORD="fixture-only".toCharArray();
    private static final byte[] PIN=HexFormat.of().parseHex("08080808"),LOOP={127,0,0,1};
    private final SSLServerSocket server;private final SSLContext trust;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();private final Future<List<String>> observed;
    private final AtomicInteger dials=new AtomicInteger();
    public OpenSeoWorkflowTlsLab(Path temp,List<String> expected,List<String> bodies)throws Exception{
        if(expected.size()!=bodies.size()||bodies.isEmpty())throw new IllegalArgumentException("Invalid lab fixture");
        Path ks=temp.resolve("openseo-worker.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN=openseo.internal","-ext","SAN=dns:openseo.internal","-validity","30","-storetype","PKCS12","-keystore",ks.toString(),
            "-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("Lab certificate timeout");}
        if(p.exitValue()!=0)throw new IllegalStateException("Lab certificate failure");
        var keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PASSWORD);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        var srv=SSLContext.getInstance("TLS","SunJSSE");srv.init(km.getKeyManagers(),null,null);
        var ts=KeyStore.getInstance("PKCS12");ts.load(null,null);ts.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(ts);
        trust=SSLContext.getInstance("TLS","SunJSSE");trust.init(new KeyManager[0],tm.getTrustManagers(),null);
        server=(SSLServerSocket)srv.getServerSocketFactory().createServerSocket();server.bind(new InetSocketAddress(InetAddress.getByAddress(LOOP),0));server.setSoTimeout(10000);
        observed=exec.submit(()->{var requests=new ArrayList<String>();for(int i=0;i<bodies.size();i++)try(SSLSocket peer=(SSLSocket)server.accept()){
            peer.setSoTimeout(5000);var params=peer.getSSLParameters();params.setApplicationProtocols(new String[]{"http/1.1"});peer.setSSLParameters(params);peer.startHandshake();
            var in=peer.getInputStream();var req=new ByteArrayOutputStream();while(req.size()<8192){int c=in.read();if(c<0)break;req.write(c);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
            String raw=req.toString(StandardCharsets.US_ASCII);
            if(!raw.startsWith("POST /mcp HTTP/1.1\r\nHost: openseo.internal:8443\r\n")||!raw.contains("Authorization: Bearer oseo_fixture-key123\r\n"))throw new AssertionError("Unexpected local fixture request");
            int len=0;for(String line:raw.split("\r\n"))if(line.startsWith("Content-Length: "))len=Integer.parseInt(line.substring(16));
            String wire=new String(in.readNBytes(len),StandardCharsets.US_ASCII);if(!expected.get(i).equals(wire))throw new AssertionError("Unexpected exact body");requests.add(wire);byte[] body=bodies.get(i).getBytes(StandardCharsets.UTF_8);
            peer.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+body.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            peer.getOutputStream().write(body);peer.getOutputStream().flush();
        }return List.copyOf(requests);});
    }
    public OpenSeoPinnedHttp11 adapter(OpenSeoPinnedHttp11.Config config){
        return new OpenSeoPinnedHttp11(config,()->new Socket(Proxy.NO_PROXY){
            InetSocketAddress requested;
            @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
                requested=(InetSocketAddress)endpoint;if(requested.isUnresolved()||!Arrays.equals(requested.getAddress().getAddress(),PIN)||requested.getPort()!=8443)throw new AssertionError("Unexpected pinned fixture endpoint");
                dials.incrementAndGet();super.connect(new InetSocketAddress(InetAddress.getByAddress(LOOP),server.getLocalPort()),timeout);
            }
            @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
            @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
        },trust.getSocketFactory());
    }
    public int dials(){return dials.get();}
    public List<String> requests()throws Exception{return observed.get(10,TimeUnit.SECONDS);}
    @Override public void close()throws IOException{server.close();exec.shutdownNow();}
}
