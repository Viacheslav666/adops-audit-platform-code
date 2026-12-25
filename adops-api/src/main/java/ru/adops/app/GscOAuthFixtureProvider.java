package ru.adops.app;

import ru.adops.app.connector.gsc.GscOAuthSafety;
import java.net.URI;

/** Test-only local mock OAuth seam. No implementation/bean in application source.
 * Implementations must not use a real provider, redirect or network outside a local lab.
 * Every synthetic physical call executes the supplied current-attempt fence immediately before dispatch.
 * Caller owns and wipes reply bytes; never return a token through MVC. */
interface GscOAuthFixtureProvider {
    URI authorizationEndpoint();
    String clientId();
    byte[] exchange(String code,GscOAuthSafety.Secret verifier,URI redirectUri,Runnable beforeDial);
    byte[] property(String exactPropertyId,GscOAuthSafety.Secret accessToken,Runnable beforeDial);
}
