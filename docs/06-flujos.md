# Flujos — Gateway

Flujos principales del Gateway (API Gateway de Killer Protocol): un diagrama
Mermaid `sequenceDiagram` por flujo, los pasos en el **orden real del pipeline**
(ver [`docs/02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md)) y la respuesta
final esperada. Los errores coinciden con
[`docs/05-errores-problem-json.md`](05-errores-problem-json.md).

Participantes: `Cliente`, `GW` (Gateway), `JWT` (Spring Security) y `Destino` (microservicio).

## 1. Petición autenticada exitosa

`GET /api/v1/accounts/perfil` con `Authorization: Bearer <token>`.

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant JWT
    participant Destino
    Cliente->>GW: GET /api/v1/accounts/perfil (Bearer JWT)
    GW->>GW: RequestId / CORS (pasan)
    GW->>GW: BlockInternal (whitelist OK) / Timeout (5 s)
    GW->>JWT: Spring Security (valida JWT RS256 contra JWKS)
    JWT-->>GW: autenticado
    GW->>GW: IdentityHeadersFilter (inyecta X-Player-Id y X-Player-Roles)
    GW->>GW: RateLimitFilter (consume cubeta player:sub)
    GW->>Destino: ruta cuentas-autenticado (identidad inyectada)
    Destino-->>GW: 200 + cuerpo
    GW-->>Cliente: 200 + X-Request-Id
```

1. [`RequestIdFilter`](../src/main/java/com/killerprotocol/gateway/filter/RequestIdFilter.java) reusa el `X-Request-Id` recibido si cumple `[A-Za-z0-9-]{1,64}` o genera un `UUID`; lo escribe en petición y respuesta.
2. `CorsWebFilter` resuelve CORS y añade `Access-Control-*` (incluido `Expose-Headers: X-Request-Id`).
3. `BlockInternalFilter`: la ruta está en la whitelist, continúa.
4. [`TimeoutFilter`](../src/main/java/com/killerprotocol/gateway/filter/TimeoutFilter.java) arranca el cronómetro de `gateway.resiliencia.timeout` (5 s).
5. Spring Security valida el JWT (RS256 contra el JWKS de Cuentas, `issuer` `killer-cuentas`, `audience` `killer-api`) y autoriza la ruta.
6. [`IdentityHeadersFilter`](../src/main/java/com/killerprotocol/gateway/filter/IdentityHeadersFilter.java) elimina del cliente `X-Player-Id`, `X-Player-Roles` y `X-Internal-Token`, e inyecta `X-Player-Id` = `sub` y `X-Player-Roles` = claim `roles` (o las *authorities* del token).
7. [`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java) consume un token de la cubeta `player:<sub>` (general, 120/ventana).
8. El enrutado `cuentas-autenticado` reenvía al destino, que responde 200.

**Respuesta final:** `200 OK` con el cuerpo del destino y `X-Request-Id` devuelta.

## 2. Login con Google (ruta pública)

`POST /api/v1/auth/google` **sin** token.

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant Destino
    Cliente->>GW: POST /api/v1/auth/google (sin JWT)
    GW->>GW: RequestId / CORS (pasan)
    GW->>GW: BlockInternal (whitelist OK) / Timeout (5 s)
    GW->>GW: Spring Security (ruta pública, no exige JWT)
    GW->>GW: IdentityHeadersFilter (solo ELIMINA headers sensibles)
    GW->>GW: RateLimitFilter (cubeta auth, clave ip:addr, 10/ventana)
    GW->>Destino: ruta cuentas-auth-publico
    Destino-->>GW: 200 + challengeId
    GW-->>Cliente: 200 + X-Request-Id
```

1. `RequestIdFilter` y `CorsWebFilter` como en el flujo 1.
2. `BlockInternalFilter`: la ruta está en `gateway.whitelist.rutas`, pasa.
3. `TimeoutFilter` inicia el cronómetro.
4. Spring Security no exige JWT: la ruta está en `RUTAS_PUBLICAS` de
   [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java).
5. `IdentityHeadersFilter` **solo elimina** las cabeceras sensibles: el destino
   recibe la petición sin `X-Player-Id` ni `X-Player-Roles`.
6. `RateLimitFilter` aplica la **cubeta cerrada de auth**
   (`/api/v1/auth/**` en `gateway.rate-limit.rutas-cerradas`, 10/ventana). Sin
   JWT, la clave es `ip:<dirección>` (reserva: `X-Forwarded-For` y
   `"desconocida"`).
7. Enrutado a `cuentas-auth-publico` → Cuentas, que responde el `challengeId`.

**Respuesta final:** `200 OK` con `{"challengeId":"c-1"}`, `X-Request-Id` y sus
cabeceras CORS si hubo pre-vuelo. Verificado por
[`IdentidadHeadersTest.rutaPublicaPasaSinJwtYLlegaSinPlayerId`](../src/test/java/com/killerprotocol/gateway/IdentidadHeadersTest.java)
y [`LimiteUsoTest`](../src/test/java/com/killerprotocol/gateway/LimiteUsoTest.java).

## 3. JWT ausente o inválido

Ruta protegida sin token, o con token expirado / mal firmado / `issuer` o
`audience` incorrectos.

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant JWT
    Cliente->>GW: GET /api/v1/accounts/perfil (sin JWT o inválido)
    GW->>GW: RequestId / CORS / BlockInternal (pasa)
    GW->>GW: TimeoutFilter (inicia timeout)
    GW->>JWT: Spring Security (rechaza: token ausente o inválido)
    JWT-->>GW: AuthenticationException
    GW-->>Cliente: 401 problem+json "Se requiere una identidad válida"
```

1. La petición pasa `RequestIdFilter`, `CorsWebFilter`, `BlockInternalFilter` y
   `TimeoutFilter` (la ruta sí está en la whitelist).
2. Spring Security rechaza la petición **antes** de que `IdentityHeadersFilter`
   y `RateLimitFilter` se ejecuten (ambos van tras `AUTHORIZATION`).
3. El entry point `problemAuthenticationEntryPoint` de
   [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java)
   llama a `ProblemErrorHandler.escribir(exchange, UNAUTHORIZED)`.

**Respuesta final:** `401 Unauthorized`:

```json
{
  "type": "about:blank",
  "title": "No autenticado",
  "status": 401,
  "detail": "Se requiere una identidad válida",
  "instance": "/api/v1/accounts/perfil"
}
```

## 4. Rate limit excedido

El cliente agota su cubeta (120/min general o 10/min en `/api/v1/auth/**`).

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant Destino
    Cliente->>GW: petición (cubeta ya agotada)
    GW->>GW: pipeline completo (flujo 1)
    GW->>GW: RateLimit (sonda no consumida)
    GW-->>Cliente: 429 problem+json + Retry-After + retryAfterSec
```

1. La petición atraviesa el pipeline completo (flujo 1) hasta
   `RateLimitFilter`, con la identidad ya inyectada.
2. `RateLimitFilter.consumir()` obtiene la cubeta (`player:<sub>` o `ip:<addr>`)
   y `tryConsumeAndReturnRemaining(1)` devuelve `isConsumed() == false`.
3. `excedido()` calcula `retryAfterSec` (mínimo 1, redondeo hacia arriba del
   `nanosToWaitForRefill`), añade la propiedad `retryAfterSec` al
   `ProblemDetail` y la cabecera `Retry-After`.
4. La petición **no llega al destino**.

**Respuesta final:** `429 Too Many Requests`:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 37
```

```json
{
  "type": "about:blank",
  "title": "Demasiadas solicitudes",
  "status": 429,
  "detail": "Límite de solicitudes excedido",
  "instance": "/api/v1/auth/google",
  "retryAfterSec": 37
}
```

Verificado por [`LimiteUsoTest`](../src/test/java/com/killerprotocol/gateway/LimiteUsoTest.java).

## 5. Circuit breaker abierto

El destino viene fallando (≥50 % de fallos en la ventana de resiliencia).

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant Destino
    Note over Destino: destino caído o fallando
    GW->>GW: CircuitBreaker abierto → forward /fallback
    GW->>GW: FallbackController lanza ResponseStatusException(503)
    GW->>GW: ProblemErrorHandler → 503 problem+json
    GW-->>Cliente: 503 "Servicio no disponible"
```

1. El CircuitBreaker de la ruta (p. ej. `progreso`, en
   [`application.yml`](../src/main/resources/application.yml)) detecta fallos y
   pasa a **abierto**.
2. Las nuevas peticiones no se reenvían al destino: el filtro `CircuitBreaker`
   hace `forward` interno a `/fallback` (`fallbackUri: forward:/fallback`).
3. [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java)
   lanza `ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)`.
4. `ProblemErrorHandler.resolveStatus()` respeta el `statusCode` y `escribir()`
   emite el problem+json.
5. A los `waitDurationInOpenState` (60 s) el circuito pasa a **half-open** y
   permite `permittedNumberOfCallsInHalfOpenState` (10) llamadas de prueba: si
   tienen éxito, se cierra.

**Respuesta final:** `503 Service Unavailable`:

```json
{
  "type": "about:blank",
  "title": "Servicio no disponible",
  "status": 503,
  "detail": "Servicio no disponible",
  "instance": "/fallback"
}
```

`instance` refleja la ruta interna `/fallback`. Verificado por
[`ResilienciaTest.destinoCaidoResponde503ProblemJson`](../src/test/java/com/killerprotocol/gateway/ResilienciaTest.java).
Detalle en [docs/05-errores-problem-json.md §5](05-errores-problem-json.md).

## 6. Timeout del destino

El destino acepta la conexión pero no responde dentro del plazo.

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    participant Destino
    Cliente->>GW: GET /api/v1/progress/me (JWT válido)
    GW->>GW: pipeline completo hasta RateLimitFilter (pasa)
    GW->>Destino: reenvío de la petición
    Note over Destino: no responde
    GW->>GW: TimeoutFilter detecta TimeoutException a los 5 s
    GW-->>Cliente: 504 problem+json "El servicio tardó demasiado en responder"
```

1. La petición pasa todo el pipeline (flujo 1) y `RateLimitFilter` consume su
   token; el `TimeoutFilter` ya tenía el cronómetro de 5 s iniciado al entrar.
2. El destino no responde y, al cabo de `gateway.resiliencia.timeout`
   (`GATEWAY_TIMEOUT`, 5 s por defecto), la operación reactiva se completa con
   `TimeoutException`.
3. `TimeoutFilter.onErrorResume(TimeoutException.class, ...)` cancela la
   llamada, registra `warn` con método y ruta (`Tiempo de espera agotado hacia
   el destino: {método} {ruta}`) y escribe el 504.

**Respuesta final:** `504 Gateway Timeout`:

```json
{
  "type": "about:blank",
  "title": "Tiempo de espera agotado",
  "status": 504,
  "detail": "El servicio tardó demasiado en responder",
  "instance": "/api/v1/progress/me"
}
```

Verificado por
[`ResilienciaTest.destinoLentoResponde504ProblemJson`](../src/test/java/com/killerprotocol/gateway/ResilienciaTest.java)
(destino mock que tarda 2 s con timeout ajustado a 2 s).

## 7. Ruta no listada

`GET /api/v1/players/1` (fuera de la whitelist).

```mermaid
sequenceDiagram
    participant Cliente
    participant GW
    Cliente->>GW: GET /api/v1/players/1
    GW->>GW: RequestId / CORS (pasan)
    GW->>GW: BlockInternal (normaliza, NO coincide)
    GW-->>Cliente: 404 "Ruta o recurso no encontrado"
```

1. `RequestIdFilter` genera el `X-Request-Id` y `CorsWebFilter` resuelve CORS.
2. `BlockInternalFilter.normalizarRuta()` convierte la ruta a minúsculas,
   colapsa segmentos vacíos y `.` y rechaza `..` (`null` → bloqueada).
3. La ruta normalizada no coincide con ningún patrón de
   `gateway.whitelist.rutas` → `ProblemErrorHandler.escribir(exchange, NOT_FOUND)`.
4. **No se valida el JWT** ni se llega al enrutado: se ahorra trabajo
   criptográfico y se responde 404 (no 403) para no revelar si la ruta existe.

**Respuesta final:** `404 Not Found`:

```json
{
  "type": "about:blank",
  "title": "No encontrado",
  "status": 404,
  "detail": "Ruta o recurso no encontrado",
  "instance": "/api/v1/players/1"
}
```

Verificado por
[`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java)
(rutas desconocidas, `/internal/...` y `/actuator/env`).

---

Ver también: [`docs/01-arquitectura.md`](01-arquitectura.md),
[`docs/02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md),
[`docs/05-errores-problem-json.md`](05-errores-problem-json.md).