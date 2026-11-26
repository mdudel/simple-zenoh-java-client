/*
 * Copyright 2026 the java-zenoh-publisher-pure contributors.
 * Licensed under the Apache License, Version 2.0. See LICENSE.
 */
package io.mdudel.zenoh.purejava.transport;

import io.mdudel.zenoh.purejava.PureJavaZenohPublisher;
import io.mdudel.zenoh.purejava.PureJavaZenohSubscriber;
import io.mdudel.zenoh.purejava.connection.ZenohConnection;

import org.junit.jupiter.api.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TlsConfigTrustAllTest {

    @Test
    void trustAllServersMutuallyExclusiveWithExplicitTrustStores() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        X509Certificate cert = PemLoaderTest.SelfSignedCerts.rsaSelfSigned(kp, "CN=some-ca");
        Path caPem = writeTempPem("ca-", "CERTIFICATE", cert.getEncoded());

        // Calling trustAllServers(true) after trustStorePem triggers mutual exclusion on build().
        TlsConfig.Builder b = TlsConfig.builder()
                .trustStorePem(caPem)
                .trustAllServers(true);
        assertThrows(IllegalStateException.class, b::build);

        // Calling trustStorePem after trustAllServers() clears trustAllServers cleanly.
        TlsConfig cleared = TlsConfig.builder()
                .trustAllServers()
                .trustStorePem(caPem)
                .build();
        assertFalse(cleared.trustAllServers());
    }

    @Test
    void facadesRejectCombiningTrustAllServersWithRootCaPath() throws Exception {
        KeyPair kp = generateRsaKeyPair();
        X509Certificate cert = PemLoaderTest.SelfSignedCerts.rsaSelfSigned(kp, "CN=ca");
        Path caPem = writeTempPem("ca-facade-", "CERTIFICATE", cert.getEncoded());

        PureJavaZenohPublisher pub = PureJavaZenohPublisher.builder()
                .connectEndpoint("tls/127.0.0.1:1")
                .rootCaCertPath(caPem.toString())
                .trustAllServers(true)
                .build();
        IOException pubEx = assertThrows(IOException.class, pub::start);
        assertTrue(pubEx.getMessage().contains("trustAllServers"));

        PureJavaZenohSubscriber sub = PureJavaZenohSubscriber.builder()
                .connectEndpoint("tls/127.0.0.1:1")
                .rootCaCertPath(caPem.toString())
                .trustAllServers(true)
                .build();
        IOException subEx = assertThrows(IOException.class, sub::start);
        assertTrue(subEx.getMessage().contains("trustAllServers"));

        ZenohConnection conn = ZenohConnection.builder()
                .connectEndpoint("tls/127.0.0.1:1")
                .rootCaCertPath(caPem.toString())
                .trustAllServers(true)
                .build();
        IOException connEx = assertThrows(IOException.class, conn::start);
        assertTrue(connEx.getMessage().contains("trustAllServers"));
    }

    @Test
    void mtlsHandshakeSucceedsWithoutServerCaOverTlsTransport() throws Exception {
        // Server identity: completely independent self-signed cert unknown to the client.
        KeyPair serverKp = generateRsaKeyPair();
        X509Certificate serverCert = PemLoaderTest.SelfSignedCerts.rsaSelfSigned(
                serverKp, "CN=untrusted-router.internal");

        // Client identity: separate keypair/cert trusted by the server for mTLS.
        KeyPair clientKp = generateRsaKeyPair();
        X509Certificate clientCert = PemLoaderTest.SelfSignedCerts.rsaSelfSigned(
                clientKp, "CN=enrolled-client");

        Path clientCertPem = writeTempPem("client-cert-", "CERTIFICATE", clientCert.getEncoded());
        Path clientKeyPem = writeTempPem("client-key-", "PRIVATE KEY", clientKp.getPrivate().getEncoded());

        // Server SSLContext presents serverCert and requires client authentication against clientCert.
        SSLContext serverCtx = buildServerMtlsContext(serverKp, serverCert, clientCert);
        AtomicReference<X509Certificate> observedPeerClientCert = new AtomicReference<>();

        try (SSLServerSocket serverSocket = (SSLServerSocket) serverCtx
                .getServerSocketFactory()
                .createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            serverSocket.setNeedClientAuth(true);
            int port = serverSocket.getLocalPort();

            CompletableFuture<byte[]> serverReceived = CompletableFuture.supplyAsync(() -> {
                try (SSLSocket accepted = (SSLSocket) serverSocket.accept()) {
                    accepted.startHandshake();
                    Certificate[] peerCerts = accepted.getSession().getPeerCertificates();
                    observedPeerClientCert.set((X509Certificate) peerCerts[0]);
                    byte[] inbound = StreamFramer.readFrame(accepted.getInputStream());
                    StreamFramer.writeFrame(accepted.getOutputStream(), new byte[] { 0x5A, 0x5B });
                    accepted.getOutputStream().flush();
                    return inbound;
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });

            // Client has NO root CA for serverCert, connects by IP 127.0.0.1 (mismatching CN),
            // and presents its mTLS client cert + key.
            TlsConfig clientTls = TlsConfig.builder()
                    .trustAllServers()
                    .keyStorePem(clientCertPem, clientKeyPem)
                    .build();
            assertTrue(clientTls.trustAllServers());
            assertFalse(clientTls.verifyHostname());

            try (TlsTransport transport = new TlsTransport("127.0.0.1", port, clientTls)) {
                transport.connect();
                byte[] hello = "mtls-without-ca".getBytes(StandardCharsets.UTF_8);
                transport.send(hello);

                assertArrayEquals(hello, serverReceived.get(5, TimeUnit.SECONDS));
                byte[] reply = transport.receive(5, TimeUnit.SECONDS);
                assertArrayEquals(new byte[] { 0x5A, 0x5B }, reply);
            }

            assertNotNull(observedPeerClientCert.get(), "server must receive client certificate");
            assertEquals(
                    clientCert.getSubjectX500Principal(),
                    observedPeerClientCert.get().getSubjectX500Principal());
        }
    }

    @Test
    void sslEngineWithHttpsEndpointAlgorithmStillAcceptsUntrustedServerWhenTrustAllEnabled() throws Exception {
        // Simulates java.net.http.HttpClient (WsTransport over wss://), which sets
        // EndpointIdentificationAlgorithm("HTTPS") on its internal SSLEngine.
        KeyPair serverKp = generateRsaKeyPair();
        X509Certificate serverCert = PemLoaderTest.SelfSignedCerts.rsaSelfSigned(
                serverKp, "CN=wrong-hostname.local");

        SSLContext serverCtx = buildServerMtlsContext(serverKp, serverCert, serverCert);
        TlsConfig clientTls = TlsConfig.builder().trustAllServers().build();

        SSLEngine clientEngine = clientTls.sslContext().createSSLEngine("127.0.0.1", 8443);
        clientEngine.setUseClientMode(true);
        SSLParameters params = clientEngine.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        clientEngine.setSSLParameters(params);

        SSLEngine serverEngine = serverCtx.createSSLEngine();
        serverEngine.setUseClientMode(false);

        runEngineHandshake(clientEngine, serverEngine);
        assertEquals("CN=wrong-hostname.local",
                ((X509Certificate) clientEngine.getSession().getPeerCertificates()[0])
                        .getSubjectX500Principal().getName());

        // Also confirm the trust manager refuses accidental server-side checkClientTrusted use.
        TrustManager tm = extractTrustAllManager();
        assertThrows(CertificateException.class, () ->
                ((X509ExtendedTrustManager) tm).checkClientTrusted(
                        new X509Certificate[] { serverCert }, "RSA"));
    }

    // ---- helpers -------------------------------------------------------

    private static TrustManager extractTrustAllManager() throws Exception {
        var field = TlsConfig.class.getDeclaredField("TRUST_ALL_SERVERS_MANAGER");
        field.setAccessible(true);
        return (TrustManager) field.get(null);
    }

    private static void runEngineHandshake(SSLEngine client, SSLEngine server) throws Exception {
        client.beginHandshake();
        server.beginHandshake();

        int appCap = Math.max(
                client.getSession().getApplicationBufferSize(),
                server.getSession().getApplicationBufferSize());
        int netCap = Math.max(
                client.getSession().getPacketBufferSize(),
                server.getSession().getPacketBufferSize());

        java.nio.ByteBuffer cToS = java.nio.ByteBuffer.allocate(netCap * 2);
        java.nio.ByteBuffer sToC = java.nio.ByteBuffer.allocate(netCap * 2);
        java.nio.ByteBuffer empty = java.nio.ByteBuffer.allocate(0);
        java.nio.ByteBuffer sink = java.nio.ByteBuffer.allocate(appCap);

        for (int step = 0; step < 64; step++) {
            var cs = client.getHandshakeStatus();
            var ss = server.getHandshakeStatus();
            if (cs == javax.net.ssl.SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING
                    && ss == javax.net.ssl.SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
                return;
            }
            stepEngine(client, empty, cToS, sToC, sink);
            stepEngine(server, empty, sToC, cToS, sink);
        }
        throw new AssertionError("SSLEngine handshake did not converge");
    }

    private static void stepEngine(SSLEngine engine,
                                   java.nio.ByteBuffer appOut,
                                   java.nio.ByteBuffer netOut,
                                   java.nio.ByteBuffer netIn,
                                   java.nio.ByteBuffer appSink) throws Exception {
        switch (engine.getHandshakeStatus()) {
            case NEED_WRAP -> engine.wrap(appOut, netOut);
            case NEED_UNWRAP -> {
                netIn.flip();
                if (netIn.hasRemaining()) {
                    appSink.clear();
                    engine.unwrap(netIn, appSink);
                }
                netIn.compact();
            }
            case NEED_TASK -> {
                Runnable task;
                while ((task = engine.getDelegatedTask()) != null) {
                    task.run();
                }
            }
            default -> { }
        }
    }

    private static SSLContext buildServerMtlsContext(
            KeyPair serverKp, X509Certificate serverCert, X509Certificate trustedClientCert)
            throws Exception {
        char[] pw = "testpw".toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("server", serverKp.getPrivate(), pw, new Certificate[] { serverCert });
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);

        KeyStore ts = KeyStore.getInstance("PKCS12");
        ts.load(null, null);
        ts.setCertificateEntry("trusted-client", trustedClientCert);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ts);

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), new SecureRandom());
        return ctx;
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private static Path writeTempPem(String prefix, String label, byte[] der) throws IOException {
        Path p = Files.createTempFile(prefix, ".pem");
        p.toFile().deleteOnExit();
        String b64 = Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(der);
        String pem = "-----BEGIN " + label + "-----\n" + b64 + "\n-----END " + label + "-----\n";
        Files.writeString(p, pem, StandardCharsets.US_ASCII);
        return p;
    }
}
