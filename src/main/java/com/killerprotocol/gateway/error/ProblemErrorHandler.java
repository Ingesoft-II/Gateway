package com.killerprotocol.gateway.error;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ProblemErrorHandler implements ErrorWebExceptionHandler {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        HttpStatus status = resolveStatus(ex);
        return escribir(exchange, status);
    }

    public static Mono<Void> escribir(ServerWebExchange exchange, HttpStatus status) {
        return escribir(exchange, status, problemDetail(status, exchange), null);
    }

    public static Mono<Void> escribir(ServerWebExchange exchange, HttpStatus status, ProblemDetail problem,
                                      org.springframework.http.HttpHeaders cabeceras) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }

        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (cabeceras != null) {
            cabeceras.forEach((nombre, valores) -> response.getHeaders().put(nombre, valores));
        }

        byte[] body;
        try {
            body = OBJECT_MAPPER.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            body = ("{\"status\":" + status.value() + "}").getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = new DefaultDataBufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }

    public static ProblemDetail problemDetail(HttpStatus status, ServerWebExchange exchange) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setTitle(titleFor(status));
        problem.setDetail(detailFor(status));
        problem.setInstance(URI.create(exchange.getRequest().getURI().getRawPath()));
        return problem;
    }

    private HttpStatus resolveStatus(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            return HttpStatus.valueOf(rse.getStatusCode().value());
        }
        if (ex instanceof AuthenticationException) {
            return HttpStatus.UNAUTHORIZED;
        }
        if (ex instanceof AccessDeniedException) {
            return HttpStatus.FORBIDDEN;
        }
        if (esTimeoutDelDestino(ex)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    private static boolean esTimeoutDelDestino(Throwable ex) {
        if (ex instanceof TimeoutException) {
            return true;
        }
        Throwable causa = ex.getCause();
        return causa != null && causa != ex && esTimeoutDelDestino(causa);
    }

    private static String titleFor(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "Solicitud inválida";
            case UNAUTHORIZED -> "No autenticado";
            case FORBIDDEN -> "Acceso denegado";
            case NOT_FOUND -> "No encontrado";
            case METHOD_NOT_ALLOWED -> "Método no permitido";
            case CONFLICT -> "Conflicto de estado";
            case UNPROCESSABLE_ENTITY -> "Entidad no procesable";
            case TOO_MANY_REQUESTS -> "Demasiadas solicitudes";
            case SERVICE_UNAVAILABLE -> "Servicio no disponible";
            case GATEWAY_TIMEOUT -> "Tiempo de espera agotado";
            default -> "Error interno";
        };
    }

    private static String detailFor(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "La solicitud no pasó la validación";
            case UNAUTHORIZED -> "Se requiere una identidad válida";
            case FORBIDDEN -> "No tiene permiso para este recurso";
            case NOT_FOUND -> "Ruta o recurso no encontrado";
            case METHOD_NOT_ALLOWED -> "El método no está permitido para esta ruta";
            case CONFLICT -> "El estado del recurso impide la operación";
            case UNPROCESSABLE_ENTITY -> "Una regla de negocio impide la operación";
            case TOO_MANY_REQUESTS -> "Límite de solicitudes excedido";
            case SERVICE_UNAVAILABLE -> "Servicio no disponible";
            case GATEWAY_TIMEOUT -> "El servicio tardó demasiado en responder";
            default -> "Ocurrió un error interno; inténtelo de nuevo";
        };
    }
}