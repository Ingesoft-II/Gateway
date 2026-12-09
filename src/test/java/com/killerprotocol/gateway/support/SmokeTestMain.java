package com.killerprotocol.gateway.support;

import java.nio.file.Files;
import java.nio.file.Path;

import com.nimbusds.jose.jwk.RSAKey;

public final class SmokeTestMain {

    private static final int INTENTOS = 60;
    private static final int PAUSA_MS = 2000;

    private SmokeTestMain() {
    }

    public static void main(String[] argumentos) throws Exception {
        if (argumentos.length < 2) {
            System.err.println("Uso: SmokeTestMain <ruta-del-jar> <puerto>");
            System.exit(2);
        }

        Path jar = Path.of(argumentos[0]);
        int puerto = Integer.parseInt(argumentos[1]);

        if (!Files.isRegularFile(jar)) {
            System.err.println("No existe el JAR: " + jar.toAbsolutePath());
            System.exit(2);
        }

        RSAKey clave = MockJwt.generarRsaKey();

        try (JwksMockServer jwks = JwksMockServer.iniciar(clave)) {
            System.out.println("JWKS mock en " + jwks.uriJwks());

            ProcessBuilder lanzador = new ProcessBuilder("java", "-jar", jar.toAbsolutePath().toString());
            lanzador.environment().put("JWKS_URI", jwks.uriJwks());
            lanzador.environment().put("SERVER_PORT", String.valueOf(puerto));
            lanzador.redirectErrorStream(true);
            lanzador.inheritIO();

            Process gateway = lanzador.start();
            Runtime.getRuntime().addShutdownHook(new Thread(gateway::destroy));

            String url = "http://127.0.0.1:" + puerto + "/actuator/health";
            for (int intento = 1; intento <= INTENTOS; intento++) {
                if (responde(url)) {
                    System.out.println("Gateway arriba tras " + intento + " intentos.");
                    gateway.waitFor();
                    return;
                }
                if (!gateway.isAlive()) {
                    System.err.println("El proceso del Gateway terminó antes de estar listo.");
                    System.exit(1);
                }
                Thread.sleep(PAUSA_MS);
            }

            System.err.println("El Gateway no respondió en " + (INTENTOS * PAUSA_MS / 1000) + " s.");
            System.exit(1);
        }
    }

    private static boolean responde(String url) {
        try {
            java.net.HttpURLConnection conexion = (java.net.HttpURLConnection) java.net.URI.create(url)
                    .toURL()
                    .openConnection();
            conexion.setConnectTimeout(2000);
            conexion.setReadTimeout(2000);
            int codigo = conexion.getResponseCode();
            conexion.disconnect();
            return codigo == 200;
        } catch (Exception e) {
            return false;
        }
    }
}