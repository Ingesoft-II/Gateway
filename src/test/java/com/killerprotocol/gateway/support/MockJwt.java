package com.killerprotocol.gateway.support;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

public final class MockJwt {

    public static final String ISSUER = "killer-cuentas";
    public static final String AUDIENCE = "killer-api";

    private MockJwt() {
    }

    public static RSAKey generarRsaKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("mock-key-1").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("No se pudo generar la clave RSA de prueba", e);
        }
    }

    public static String jwksJson(RSAKey rsaKey) {
        return new JWKSet(rsaKey.toPublicJWK()).toString();
    }

    public static String jwt(RSAKey rsaKey, String playerId, List<String> roles) {
        return jwt(rsaKey, playerId, roles, ISSUER, AUDIENCE);
    }

    public static String jwt(RSAKey rsaKey, String playerId, List<String> roles, String issuer, String audience) {
        try {
            Instant ahora = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(audience)
                    .subject(playerId)
                    .claim("roles", roles)
                    .claim("jti", UUID.randomUUID().toString())
                    .issueTime(Date.from(ahora))
                    .expirationTime(Date.from(ahora.plusSeconds(900)))
                    .build();

            JWSSigner signer = new RSASSASigner((RSAPrivateKey) rsaKey.toRSAPrivateKey());
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("No se pudo firmar el JWT de prueba", e);
        }
    }

    public static RSAPublicKey publicKey(RSAKey rsaKey) {
        try {
            return rsaKey.toRSAPublicKey();
        } catch (JOSEException e) {
            throw new IllegalStateException("No se pudo obtener la clave pública de prueba", e);
        }
    }
}