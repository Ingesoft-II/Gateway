package com.killerprotocol.gateway.filter;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.killerprotocol.gateway.config.RutasBlancasProperties;
import com.killerprotocol.gateway.error.ProblemErrorHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class BlockInternalFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(BlockInternalFilter.class);

    private static final String ACTUATOR = "/actuator";
    private static final String ACTUATOR_PERMITIDO = "/actuator/health";

    private final List<String> permitidas;
    private final List<String> bloqueadas;

    public BlockInternalFilter(RutasBlancasProperties rutasBlancas) {
        this.permitidas = normalizarPatrones(rutasBlancas.rutas());
        this.bloqueadas = normalizarPatrones(rutasBlancas.bloqueadas());
        if (this.permitidas.isEmpty()) {
            log.warn("gateway.whitelist.rutas está vacío: se bloqueará toda petición hasta configurarlo.");
        }
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (esPreFlight(exchange)) {
            return chain.filter(exchange);
        }

        String ruta = normalizarRuta(rutaCruda(exchange));

        if (rutaBloqueada(ruta)) {
            log.debug("Petición bloqueada por la lista blanca: {} {}",
                    exchange.getRequest().getMethod(), ruta);
            return ProblemErrorHandler.escribir(exchange, HttpStatus.NOT_FOUND);
        }
        return chain.filter(exchange);
    }

    private static boolean esPreFlight(ServerWebExchange exchange) {
        HttpMethod metodo = exchange.getRequest().getMethod();
        if (metodo != HttpMethod.OPTIONS) {
            return false;
        }
        return exchange.getRequest().getHeaders().getOrigin() != null
                && exchange.getRequest().getHeaders().getFirst("Access-Control-Request-Method") != null;
    }

    private boolean rutaBloqueada(String ruta) {
        if (ruta == null) {
            return true;
        }
        return !coincideConAlguna(ruta, permitidas) || esActuatorNoPermitido(ruta);
    }

    private static boolean esActuatorNoPermitido(String ruta) {
        if (!ruta.equals(ACTUATOR) && !ruta.startsWith(ACTUATOR + "/")) {
            return false;
        }
        return !ruta.equals(ACTUATOR_PERMITIDO);
    }

    private static boolean coincideConAlguna(String ruta, List<String> patrones) {
        for (String patron : patrones) {
            if (coincide(ruta, patron)) {
                return true;
            }
        }
        return false;
    }

    private static boolean coincide(String ruta, String patron) {
        if (patron.endsWith("/**")) {
            String prefijo = patron.substring(0, patron.length() - 3);
            return ruta.equals(prefijo) || ruta.startsWith(prefijo + "/");
        }
        return ruta.equals(patron);
    }

    private static String rutaCruda(ServerWebExchange exchange) {
        URI uri = exchange.getRequest().getURI();
        return uri == null ? null : uri.getRawPath();
    }

    static String normalizarRuta(String rutaCruda) {
        if (rutaCruda == null) {
            return "";
        }
        if (rutaCruda.contains("..")) {
            return null;
        }

        StringBuilder normalizada = new StringBuilder(rutaCruda.length());
        for (String segmento : rutaCruda.toLowerCase(Locale.ROOT).split("/")) {
            String limpio = segmento.split(";", 2)[0];
            if (limpio.isEmpty() || ".".equals(limpio)) {
                continue;
            }
            normalizada.append('/').append(limpio);
        }
        return normalizada.isEmpty() ? "/" : normalizada.toString();
    }

    private static List<String> normalizarPatrones(List<String> patrones) {
        List<String> normalizados = new ArrayList<>(patrones.size());
        for (String patron : patrones) {
            String normalizado = normalizarRuta(patron);
            if (normalizado != null && !normalizado.isEmpty()) {
                normalizados.add(normalizado);
            }
        }
        return List.copyOf(normalizados);
    }

    List<String> rutasBloqueadasDeclaradas() {
        return List.copyOf(bloqueadas);
    }
}