package com.killerprotocol.gateway.filter;

import java.net.InetSocketAddress;

import com.killerprotocol.gateway.config.RateLimitProperties;
import com.killerprotocol.gateway.config.RutasBlancasProperties;
import com.killerprotocol.gateway.error.ProblemErrorHandler;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

public class RateLimitFilter implements WebFilter {

    private static final String ACTUATOR = "/actuator";

    private static final String ATRIBUTO_APLICADO = RateLimitFilter.class.getName() + ".aplicado";

    private final RateLimitProperties propiedades;
    private final CubetasTokens cubetas;
    private final LimiteRutas rutas;
    private final RutasBlancasProperties rutasBlancas;

    public RateLimitFilter(RateLimitProperties propiedades,
                           CubetasTokens cubetas,
                           LimiteRutas rutas,
                           RutasBlancasProperties rutasBlancas) {
        this.propiedades = propiedades;
        this.cubetas = cubetas;
        this.rutas = rutas;
        this.rutasBlancas = rutasBlancas;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!propiedades.enabled()) {
            return chain.filter(exchange);
        }

        if (Boolean.TRUE.equals(exchange.getAttributes().get(ATRIBUTO_APLICADO))) {
            return chain.filter(exchange);
        }
        exchange.getAttributes().put(ATRIBUTO_APLICADO, Boolean.TRUE);

        String ruta = LimiteRutas.normalizarRuta(rutaCruda(exchange));
        if (ruta == null || !LimiteRutas.dentroDeListaBlanca(ruta, rutasBlancas) || esActuator(ruta)) {
            return chain.filter(exchange);
        }

        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(jwt -> jwt.getToken().getSubject())
                .filter(sub -> sub != null && !sub.isBlank())
                .map(sub -> "player:" + sub)
                .defaultIfEmpty("ip:" + ipDe(exchange))
                .flatMap(clave -> consumir(exchange, ruta, clave, chain));
    }

    private Mono<Void> consumir(ServerWebExchange exchange, String ruta, String clave, WebFilterChain chain) {
        boolean cerrada = rutas.esCerrada(ruta);

        Bucket cubeta = cubetas.para(clave, cerrada);
        ConsumptionProbe sonda = cubeta.tryConsumeAndReturnRemaining(1);
        return sonda.isConsumed()
                ? chain.filter(exchange)
                : excedido(exchange, ruta, clave, sonda);
    }

    private static String ipDe(ServerWebExchange exchange) {
        InetSocketAddress origen = exchange.getRequest().getRemoteAddress();
        if (origen != null && origen.getAddress() != null) {
            return origen.getAddress().getHostAddress();
        }
        String reenviada = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (reenviada != null && !reenviada.isBlank()) {
            return reenviada.split(",")[0].trim();
        }
        return "desconocida";
    }

    private Mono<Void> excedido(ServerWebExchange exchange, String ruta, String clave, ConsumptionProbe sonda) {
        long retryAfter = Math.max(1, (sonda.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L);

        ProblemDetail problem = ProblemErrorHandler.problemDetail(HttpStatus.TOO_MANY_REQUESTS, exchange);
        problem.setProperty("retryAfterSec", retryAfter);

        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));

        return ProblemErrorHandler.escribir(exchange, HttpStatus.TOO_MANY_REQUESTS, problem, cabeceras);
    }

    private static boolean esActuator(String ruta) {
        return ruta.equals(ACTUATOR) || ruta.startsWith(ACTUATOR + "/");
    }

    private static String rutaCruda(ServerWebExchange exchange) {
        return exchange.getRequest().getURI() == null ? null : exchange.getRequest().getURI().getRawPath();
    }
}
