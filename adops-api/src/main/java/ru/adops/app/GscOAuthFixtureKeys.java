package ru.adops.app;

/** Test-only server key-material seam; separate from mock provider. No application bean.
 * Return fresh owned copies, exactly 32 bytes each; caller wipes. */
interface GscOAuthFixtureKeys {
    String keyId();
    byte[] sessionHmacKey();
    byte[] encryptionKey();
}
