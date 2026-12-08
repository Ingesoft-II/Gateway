package com.killerprotocol.gateway.filter;

import java.time.Duration;
import java.util.List;

import com.killerprotocol.gateway.config.RateLimitProperties;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CubetasTokensUnitTest {

    private static RateLimitProperties propiedades(int general, int auth, Duration ventana, int maxClaves) {
        return new RateLimitProperties(true, general, auth, ventana, List.of("/api/v1/auth/**"),
                maxClaves, Duration.ofMinutes(10));
    }

    private static LimiteRutas rutas(List<String> rutasCerradas) {
        return new LimiteRutas(rutasCerradas);
    }

    @Test
    void laRutaDeAuthEsCerradaYElRestoNo() {
        LimiteRutas limiteRutas = rutas(List.of("/api/v1/auth/**"));

        assertThat(limiteRutas.esCerrada("/api/v1/auth/google")).isTrue();
        assertThat(limiteRutas.esCerrada("/api/v1/auth/2fa/verify")).isTrue();
        assertThat(limiteRutas.esCerrada("/API/V1/AUTH/REFRESH")).isTrue();
        assertThat(limiteRutas.esCerrada("/api/v1/auth/google/")).isTrue();
        assertThat(limiteRutas.esCerrada("/api/v1/authx/google")).isFalse();
        assertThat(limiteRutas.esCerrada("/api/v1/progress/me")).isFalse();
        assertThat(limiteRutas.esCerrada("/api/v1/auth/../progress/me")).isFalse();
    }

    @Test
    void normalizarRutaCierraLosHuecosDeSorteo() {
        assertThat(LimiteRutas.normalizarRuta("//api//v1//auth//google//")).isEqualTo("/api/v1/auth/google");
        assertThat(LimiteRutas.normalizarRuta("/api/v1/auth/google;x=1")).isEqualTo("/api/v1/auth/google");
        assertThat(LimiteRutas.normalizarRuta("/api/v1/./auth/./google")).isEqualTo("/api/v1/auth/google");
        assertThat(LimiteRutas.normalizarRuta("/api/v1/auth/../..")).isNull();
        assertThat(LimiteRutas.normalizarRuta(null)).isEmpty();
    }

    @Test
    void cubetaAuthPermiteDiezYSepultadaEnLaOnceava() {
        CubetasTokens cubetas = new CubetasTokens(propiedades(120, 10, Duration.ofMinutes(1), 100));

        for (int i = 0; i < 10; i++) {
            assertThat(consumir(cubetas, "ip:10.0.0.1", true).isConsumed()).isTrue();
        }

        ConsumptionProbe onceava = consumir(cubetas, "ip:10.0.0.1", true);
        assertThat(onceava.isConsumed()).isFalse();
        assertThat(onceava.getNanosToWaitForRefill()).isPositive();
    }

    @Test
    void otraIpTieneSuPropiaCubeta() {
        CubetasTokens cubetas = new CubetasTokens(propiedades(120, 10, Duration.ofMinutes(1), 100));

        for (int i = 0; i < 10; i++) {
            consumir(cubetas, "ip:10.0.0.1", true);
        }

        assertThat(consumir(cubetas, "ip:10.0.0.2", true).isConsumed()).isTrue();
        assertThat(consumir(cubetas, "ip:10.0.0.1", true).isConsumed()).isFalse();
    }

    @Test
    void jugadorAutenticadoNoPuedeRepartirseElLimiteCambiandoSuClaveDeIp() {
        CubetasTokens cubetas = new CubetasTokens(propiedades(120, 10, Duration.ofMinutes(1), 100));

        for (int i = 0; i < 120; i++) {
            assertThat(consumir(cubetas, "player:p-1", false).isConsumed()).isTrue();
        }

        assertThat(consumir(cubetas, "player:p-1", false).isConsumed()).isFalse();
        assertThat(consumir(cubetas, "player:p-2", false).isConsumed()).isTrue();
    }

    @Test
    void cubetasAuthYGeneralSonIndependientes() {
        CubetasTokens cubetas = new CubetasTokens(propiedades(120, 10, Duration.ofMinutes(1), 100));

        for (int i = 0; i < 10; i++) {
            consumir(cubetas, "ip:10.0.0.3", true);
        }

        assertThat(consumir(cubetas, "ip:10.0.0.3", true).isConsumed()).isFalse();
        assertThat(consumir(cubetas, "ip:10.0.0.3", false).isConsumed()).isTrue();
    }

    @Test
    void maxClavesEvitaQueLasCubetasCrecanSinLimite() {
        CubetasTokens cubetas = new CubetasTokens(propiedades(120, 10, Duration.ofMinutes(1), 2));

        for (int i = 0; i < 10; i++) {
            consumir(cubetas, "ip:10.0.0." + i, false);
        }
        cubetas.limpiarSiProcede();

        assertThat(cubetas.clavesActivas()).isLessThanOrEqualTo(3);
    }

    private static ConsumptionProbe consumir(CubetasTokens cubetas, String clave, boolean cerrada) {
        Bucket cubeta = cubetas.para(clave, cerrada);
        return cubeta.tryConsumeAndReturnRemaining(1);
    }
}
