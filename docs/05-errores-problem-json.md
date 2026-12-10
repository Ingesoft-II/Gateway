# Errores: application/problem+json — Gateway

Toda respuesta de error del Gateway sigue el contrato **RFC 7807**
(`application/problem+json`). Este documento especifica el formato, el catálogo
completo de errores, el mapeo de excepciones y el fallback del circuit breaker.

## 1. Formato

Todas las respuestas de error del Gateway se emiten como
`application/problem+json` (RFC 7807): **nunca** un HTML de error del servidor ni
un stack trace al cliente.

La serialización la centraliza
[`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java)
(única forma de escribir errores en el proyecto; ver
[docs/10-guia-contribucion.md](10-guia-contribucion.md)):

- `escribir(exchange, status)` construye el `ProblemDetail` y escribe el cuerpo.
- `problemDetail(status, exchange)` rellena `title`, `detail` e `instance` a
  partir del estado y la ruta solicitada.

Campos estándar presentes en cada error:

| Campo | Significado | Origen |
|---|---|---|
| `type` | URI que identifica el tipo de problema. `ProblemDetail.forStatus()` lo fija como `about:blank` | RFC 7807 |
| `title` | Resumen breve en español | `titleFor()` del handler |
| `status` | Código HTTP del problema | Estado resuelto por `resolveStatus()` o el filtro que responde |
| `detail` | Explicación legible en español | `detailFor()` del handler |
| `instance` | La ruta solicitada por el cliente | `exchange.getRequest().getURI().getRawPath()` |

Detalles de la serialización:

- El `ObjectMapper` del handler se construye con
  `JsonInclude.Include.NON_NULL`: **los campos nulos se omiten** del JSON.
- Si Jackson llegara a fallar al serializar, se emite como mínimo
  `{"status":N}` (fallback codificado a mano en `escribir()`).
- El método `escribir()` acepta cabeceras extra (usado por el 429 para
  `Retry-After`) y no escribe nada si la respuesta ya está comprometida
  (`response.isCommitted()`).

## 2. Catálogo de errores

Subsección por código. Los ejemplos de cuerpo usan los `title`/`detail`
**exactos** del switch de `ProblemErrorHandler`. El campo `type` es
`about:blank` porque todos los errores se construyen con
`ProblemDetail.forStatus()`.

### 401 No autenticado

Cuándo: la petición va a una ruta protegida (fuera de `RUTAS_PUBLICAS`) sin JWT,
con token expirado, mal firmado, o con `issuer`/`audience` incorrectos.
Componente: entry point de Spring Security (configurado en
[`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java)),
que responde 401; `resolveStatus()` también mapea cualquier
`AuthenticationException` a 401.

```json
{
  "type": "about:blank",
  "title": "No autenticado",
  "status": 401,
  "detail": "Se requiere una identidad válida",
  "instance": "/api/v1/accounts/perfil"
}
```

### 404 No encontrado

Cuándo: cualquier ruta fuera de la lista blanca
`gateway.whitelist.rutas` (incluidos `/internal/**` y todo `/actuator/**` salvo
`/actuator/health`). Componente:
[`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java).

Se responde **404 y no 403 a propósito**: un 403 revelaría que la ruta existe,
lo que facilitaría el reconocimiento del sistema. El 404 hace indistinguible
"ruta inexistente" de "ruta bloqueada".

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
(rutas desconocidas, `/internal/...` y `/actuator/env` → 404 problem+json).

### 429 Demasiadas solicitudes

Cuándo: se agota la cubeta de tokens del cliente (límite general 120/ventana o
límite auth 10/ventana en `/api/v1/auth/**`). Componente:
[`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java),
método `excedido()`.

Además del cuerpo estándar, la respuesta incluye:

- La propiedad extra **`retryAfterSec`**: segundos que faltan para la recarga
  (mínimo 1, redondeo hacia arriba del `nanosToWaitForRefill` de Bucket4j).
- La cabecera **`Retry-After`** con el mismo valor.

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

Verificado por [`LimiteUsoTest`](../src/test/java/com/killerprotocol/gateway/LimiteUsoTest.java):
la 11ª llamada a `/api/v1/auth/google` en la ventana responde 429 con
`Retry-After` presente y sin llegar al destino.

### 503 Servicio no disponible

Cuándo: el circuit breaker de la ruta está abierto o el destino falla.
Componente: [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java)
(vía `fallbackUri: forward:/fallback` de cada ruta del
[`application.yml`](../src/main/resources/application.yml)). Lanza
`ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)`, que
`ProblemErrorHandler` traduce a 503 problem+json (mecanismo completo en la
[sección 5](#5-fallback-del-circuit-breaker)).

```json
{
  "type": "about:blank",
  "title": "Servicio no disponible",
  "status": 503,
  "detail": "Servicio no disponible",
  "instance": "/fallback"
}
```

Nota: `instance` refleja la ruta interna `/fallback` porque la petición se
redirige internamente ahí. Verificado por
[`ResilienciaTest`](../src/test/java/com/killerprotocol/gateway/ResilienciaTest.java)
(`destinoCaidoResponde503ProblemJson`).

### 504 Tiempo de espera agotado

Cuándo: el destino no responde dentro de `gateway.resiliencia.timeout`
(5 s por defecto, `GATEWAY_TIMEOUT`). Componente:
[`TimeoutFilter`](../src/main/java/com/killerprotocol/gateway/filter/TimeoutFilter.java),
que además registra un `warn` con método y path.

```json
{
  "type": "about:blank",
  "title": "Tiempo de espera agotado",
  "status": 504,
  "detail": "El servicio tardó demasiado en responder",
  "instance": "/api/v1/progress/me"
}
```

Además, `resolveStatus()` mapea a 504 cualquier `TimeoutException`, incluida
como causa encadenada de otra excepción (ver sección 3). Verificado por
`ResilienciaTest.destinoLentoResponde504ProblemJson` (destino mock que tarda
2 s con timeout configurado en 2 s).

### 500 Error interno

Cuándo: cualquier excepción no mapeada por `resolveStatus()` (ver sección 3).
No expone detalles internos: el `detail` es genérico y no hay stack trace.

```json
{
  "type": "about:blank",
  "title": "Error interno",
  "status": 500,
  "detail": "Ocurrió un error interno; inténtelo de nuevo",
  "instance": "/api/v1/shop/items"
}
```

## 3. Mapeo de excepciones

`resolveStatus()` de
[`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java)
determina el código HTTP de toda excepción que llega al manejador global
(`ErrorWebExceptionHandler` con `@Order(HIGHEST_PRECEDENCE)`). Se evalúa en
orden:

| Orden | Excepción | Código resultante | Origen típico |
|---|---|---|---|
| 1 | `ResponseStatusException` | El `statusCode` que trae la propia excepción | `FallbackController` (503); errores propagados del framework |
| 2 | `AuthenticationException` | 401 `UNAUTHORIZED` | Falla de validación del JWT |
| 3 | `AccessDeniedException` | 403 `FORBIDDEN` | Denegación de acceso en la cadena de seguridad |
| 4 | `TimeoutException` (propia o **como causa encadenada, recursivamente**) | 504 `GATEWAY_TIMEOUT` | Timeout del destino vía Reactor/Netty |
| 5 | Cualquier otra excepción | 500 `INTERNAL_SERVER_ERROR` | Error no previsto |

La detección de timeout (`esTimeoutDelDestino`) es recursiva: revisa la
excepción y desciende por `getCause()` (evitando ciclos `causa != ex`), por lo
que un `TimeoutException` envuelto en cualquier otra excepción igualmente se
reporta como 504 y no como 500.

## 4. Títulos y detalles registrados

Tabla completa de los switches `titleFor()`/`detailFor()`. Incluye los estados
que el Gateway **no genera por sí mismo** pero sí traduce correctamente si
llegan de un `ResponseStatusException` del destino o del framework
(400, 403, 405, 409, 422):

| Status | `title` | `detail` | ¿Lo genera el Gateway? |
|---|---|---|---|
| 400 | Solicitud inválida | La solicitud no pasó la validación | No (mapeado) |
| 401 | No autenticado | Se requiere una identidad válida | Sí (JWT inválido/ausente) |
| 403 | Acceso denegado | No tiene permiso para este recurso | No (mapeado) |
| 404 | No encontrado | Ruta o recurso no encontrado | Sí (`BlockInternalFilter`) |
| 405 | Método no permitido | El método no está permitido para esta ruta | No (mapeado) |
| 409 | Conflicto de estado | El estado del recurso impide la operación | No (mapeado) |
| 422 | Entidad no procesable | Una regla de negocio impide la operación | No (mapeado) |
| 429 | Demasiadas solicitudes | Límite de solicitudes excedido | Sí (`RateLimitFilter`) |
| 500 | Error interno | Ocurrió un error interno; inténtelo de nuevo | Sí (cualquier otra excepción) |
| 503 | Servicio no disponible | Servicio no disponible | Sí (`FallbackController`) |
| 504 | Tiempo de espera agotado | El servicio tardó demasiado en responder | Sí (`TimeoutFilter` / `resolveStatus`) |
| Cualquier otro | Error interno | Ocurrió un error interno; inténtelo de nuevo | Default del switch |

## 5. Fallback del circuit breaker

Mecanismo, paso a paso:

1. Cada ruta de [`application.yml`](../src/main/resources/application.yml)
   declara el filtro `CircuitBreaker` con un nombre propio (p. ej.
   `progreso`) y `fallbackUri: forward:/fallback`.
2. Cuando el circuito de esa ruta está **abierto** (o la llamada al destino
   falla), la petición no se reenvía al destino: Spring Cloud Gateway hace
   `forward` interno a `/fallback`.
3. [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java)
   atiende `/fallback` y lanza
   `ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)`.
4. `ProblemErrorHandler.resolveStatus()` ve un `ResponseStatusException` y usa
   su status (503); `escribir()` emite el problem+json del catálogo.

**Por qué el fallback produce 503 y no 500:** el controlador lanza
explícitamente un `ResponseStatusException(503)`, y la primera regla de
`resolveStatus()` respeta el `statusCode` de ese tipo de excepción. Si el
fallback lanzara una excepción genérica, caería en el default y se reportaría
500; el `ResponseStatusException` es lo que garantiza que el cliente reciba
"Servicio no disponible" — semánticamente correcto cuando un destino está caído
o el circuito está abierto.

**Beneficio:** el cliente nunca ve el error real del destino (ni su HTML, ni su
propio problem+json, ni stack traces): recibe siempre un 503 uniforme del
Gateway, sin filtrar información interna sobre el estado de los
microservicios.

---

Ver también:
[docs/02-filtros-y-pipeline.md](02-filtros-y-pipeline.md) (filtros que generan
errores), [docs/03-seguridad.md](03-seguridad.md) (rutas públicas y JWT),
[docs/06-flujos.md](06-flujos.md) (escenarios de error paso a paso).