package com.killerprotocol.gateway.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jose.jwk.RSAKey;

public final class JwksMockServer implements AutoCloseable {

    private final HttpServer servidor;

    private JwksMockServer(HttpServer servidor) {
        this.servidor = servidor;
    }

    public static JwksMockServer iniciar(RSAKey rsaKey) throws IOException {
        HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String cuerpo = MockJwt.jwksJson(rsaKey);

        servidor.createContext("/.well-known/jwks.json", interc -> responder(interc, 200, cuerpo));
        servidor.setExecutor(null);
        servidor.start();
        return new JwksMockServer(servidor);
    }

    private static void responder(HttpExchange intercambio, int codigo, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        intercambio.getResponseHeaders().add("Content-Type", "application/json");
        intercambio.sendResponseHeaders(codigo, bytes.length);
        try (OutputStream salida = intercambio.getResponseBody()) {
            salida.write(bytes);
        }
    }

    public String uriJwks() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/.well-known/jwks.json";
    }

    @Override
    public void close() {
        servidor.stop(0);
    }
}