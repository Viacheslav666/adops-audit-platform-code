package ru.adops.app;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;

/** Stable authorization identity: exact issuer and sub UTF-8 bytes, length-prefixed. No email or normalization. */
public final class OidcPrincipalIdentity {
    private OidcPrincipalIdentity(){}
    public static String principal(String issuer,String subject){
        byte[] i=bytes(issuer,2048),s=bytes(subject,1024);
        try{
            var b=ByteBuffer.allocate(8+i.length+s.length).putInt(i.length).put(i).putInt(s.length).put(s).array();
            return "oidc:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }
    private static byte[] bytes(String value,int max){
        if(value==null||value.isEmpty()||value.codePoints().allMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c))||value.chars().anyMatch(Character::isISOControl)||!StandardCharsets.UTF_8.newEncoder().canEncode(value))throw new IllegalArgumentException("Invalid OIDC identity");
        byte[] b=value.getBytes(StandardCharsets.UTF_8);if(b.length>max)throw new IllegalArgumentException("OIDC identity limit");return b;
    }
}
