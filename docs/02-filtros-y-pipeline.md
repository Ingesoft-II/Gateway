# Filtros y pipeline — Gateway

Referencia del pipeline de solicitudes del Gateway (API Gateway de Killer
Protocol, Spring WebFlux). Cada filtro se describe en su **orden real de
ejecución** con un formato uniforme: propósito, orden y porqué, cabeceras,
errores, configuración y enlace a la clase.

Para la vista de alto nivel ver [`01-arquitectura.md`](01-arquitectura.md); para
el contrato de errores, [`05-errores-problem-json.md`](05-errores-problem-json.md).

## 1. Diagrama del pipeline

```mermaid
flowchart TD
    A([Cliente]) --> B["RequestIdFilter<br/>HIGHEST_PRECEDENCE"]
    B --> C["CorsWebFilter<br/>HIGHEST_PRECEDENCE"]
    C --> D["BlockInternalFilter<br/>HIGHEST_PRECEDENCE + 10"]
    D --> E["TimeoutFilter<br/>HIGHEST_PRECEDENCE + 20"]
    E --> F["Spring Security<br/>validación del JWT"]
    F --> G["IdentityHeadersFilter<br/>tras AUTHORIZATION"]
    G --> H["RateLimitFilter<br/>tras AUTHORIZATION"]
    H --> I["RouteGatewayFilter<br/>predicados Path / Method"]
    I --> J(["Microservicio destino"])
```

| # | Filtro | Orden real | Dónde se registra |
|---|---|---|---|
| 1 | `RequestIdFilter` | `HIGHEST_PRECEDENCE` | [`RequestIdFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RequestIdFilterConfig.java) (`@Bean` + `@Order`) |
| 2 | `CorsWebFilter` | `HIGHEST_PRECEDENCE` | [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java) (`@Bean` + `@Order`) |
| 3 | `BlockInternalFilter` | `HIGHEST_PRECEDENCE + 10` | `@Component` + `@Order` en la propia clase |
| 4 | `TimeoutFilter` | `HIGHEST_PRECEDENCE + 20` | [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java) (`@Bean` + `@Order`) |
| 5 | Cadena de Spring Security | fase del framework | [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) |
| 6 | `IdentityHeadersFilter` | tras `AUTHORIZATION` | `addFilterAfter(...)` en [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) |
| 7 | `RateLimitFilter` | tras `AUTHORIZATION` | `addFilterAfter(...)` en [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) |

`RequestIdFilter` y `CorsWebFilter` comparten el mismo orden: CORS resuelve los
pre-vuelos, de modo que un `OPTIONS` no continúa hacia la lista blanca ni hacia
la autenticación.

## 2. RequestIdFilter

- **Propósito.** Reutilizar el `X-Request-Id` recibido o generar uno nuevo, para
  correlaccionar la petición en todo el pipeline y propagarla al destino.
- **Orden y porqué.** `HIGHEST_PRECEDENCE`, registrado como `@Bean` en
  [`RequestIdFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RequestIdFilterConfig.java). Debe ser de los
  primeros para que el identificador exista antes de que cualquier otro
  componente lo registre en logs o respuestas de error.
- **Cabeceras.** Lee `X-Request-Id`; si no cumple `[A-Za-z0-9-]{1,64}` lo
  descarta y genera un `UUID`. Escribe el resultado en la petición (se propaga
  al destino) y en la respuesta.
- **Errores.** Ninguno: nunca rechaza la petición.
- **Configuración.** Ninguna.
- **Clase.** [`RequestIdFilter`](../src/main/java/com/killerprotocol/gateway/filter/RequestIdFilter.java).

## 3. CorsWebFilter

- **Propósito.** Resolver CORS (pre-vuelos y cabeceras de la respuesta real) con
  el `CorsConfigurationSource` de [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java).
- **Orden y porqué.** `HIGHEST_PRECEDENCE`. Antes que la lista blanca para que
  los pre-vuelos `OPTIONS` (sin JWT) reciban respuesta sin pasar por
  `BlockInternalFilter` ni por la seguridad.
- **Cabeceras.** Lee `Origin` y `Access-Control-Request-Method`; escribe las
  cabeceras `Access-Control-Allow-*`; expone `X-Request-Id`
  (`Access-Control-Expose-Headers`). En [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java):
  métodos `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`; cabeceras
  permitidas `Authorization`, `Content-Type`, `Idempotency-Key`, `X-Request-Id`;
  `allowCredentials` false; `maxAge` 3600 s.
- **Errores.** Ninguno propio: un origen no permitido se resuelve sin cabeceras
  CORS habilitantes (la decisión la toma el navegador).
- **Configuración.** `gateway.cors.origenes` (`CORS_ORIGINS`, por defecto
  `http://localhost:5173`), separada por comas y normalizada por
  `CorsConfig.normalizarOrigenes()` (añade `http://` si falta el esquema y
  elimina duplicados).
- **Clase.** [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java) (el `CorsWebFilter` es del framework).

## 4. BlockInternalFilter

- **Propósito.** Aplicar la lista blanca estricta: `404` para toda ruta fuera de
  `gateway.whitelist.rutas`.
- **Orden y porqué.** `HIGHEST_PRECEDENCE + 10`, tras CORS y antes del timeout y
  de la seguridad. Así una ruta no listada recibe `404` **sin procesar el JWT**
  (se evita trabajo criptográfico para peticiones que se descartan) y se
  responde 404 en vez de 403 para no revelar que la ruta existe.
- **Cabeceras.** No lee ni escribe propias; solo usa `Origin` y
  `Access-Control-Request-Method` en `esPreFlight()` para dejar pasar pre-vuelos.
- **Errores.** `404 Not Found` en `application/problem+json` cuando: la ruta
  normalizada no coincide con ningún patrón; la ruta se normalizó a `null`
  (contiene `..`); o es `/actuator/**` distinto de `/actuator/health`.
- **Configuración.** `gateway.whitelist.rutas` y
  `gateway.whitelist.bloqueadas`, vía [`RutasBlancasProperties`](../src/main/java/com/killerprotocol/gateway/config/RutasBlancasProperties.java)
  (los patrones se normalizan en el constructor). `/actuator/health` es la
  única ruta de actuator permitida.
- **Clase.** [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java).

## 5. TimeoutFilter

- **Propósito.** Cortar toda petición que el destino no resuelva a tiempo.
- **Orden y porqué.** `HIGHEST_PRECEDENCE + 20`, tras la lista blanca (no se
  cronometran rutas que se rechazan) y antes de la seguridad (el límite cubre
  también la validación del token y la llamada al destino). Se registra como
  `@Bean` en [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java) porque
  necesita inyectar [`ResilienciaProperties`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaProperties.java).
- **Cabeceras.** Ninguna.
- **Errores.** `504 Gateway Timeout` en `application/problem+json` al producirse
  `TimeoutException`; además registra `warn` con método y ruta (`Tiempo de
  espera agotado hacia el destino: {método} {ruta}`).
- **Configuración.** `gateway.resiliencia.timeout` (`GATEWAY_TIMEOUT`, por
  defecto `5s`; el record fija 5 s si viene nulo).
- **Clase.** [`TimeoutFilter`](../src/main/java/com/killerprotocol/gateway/filter/TimeoutFilter.java).

## 6. Cadena de Spring Security (validación JWT)

- **Propósito.** Autenticar la petición como recurso OAuth2: validar el JWT
  contra el JWKS de Cuentas y autorizar la ruta.
- **Orden y porqué.** Es la fase de seguridad del framework, entre los
  `WebFilter` de aplicación y los filtros registrados con
  `addFilterAfter(..., AUTHORIZATION)`. Así `IdentityHeadersFilter` y
  `RateLimitFilter` siempre actúan sobre una petición ya autenticada.
- **Cabeceras.** Lee `Authorization: Bearer <token>`.
- **Errores.** `401 Unauthorized` en `application/problem+json` (entry point
  `problemAuthenticationEntryPoint`) si el token falta, expiró, tiene firma
  inválida o issuer/audience incorrectos, en una ruta no pública.
- **Configuración.** `spring.security.oauth2.resourceserver.jwt.jwk-set-uri`
  (`JWKS_URI`), `issuer-uri` (`killer-cuentas`), `audiences` (`killer-api`) y
  `jws-algorithms` (`RS256`). Las rutas libres están en `RUTAS_PUBLICAS` de
  [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java); todo `OPTIONS /**` es
  `permitAll`.
- **Clase.** [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java).

## 7. IdentityHeadersFilter

- **Propósito.** Garantizar que los microservicios reciban la identidad **solo**
  del JWT: limpiar las cabeceras de identidad del cliente e inyectar las
  verificadas.
- **Orden y porqué.** `addFilterAfter(new IdentityHeadersFilter(),
  SecurityWebFiltersOrder.AUTHORIZATION)` en [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java).
  Debe ir tras la autorización para leer el `JwtAuthenticationToken` del
  contexto reactivo; si corriera antes, un cliente podría falsificar identidad.
- **Cabeceras.** Elimina del cliente `X-Player-Id`, `X-Player-Roles` y
  `X-Internal-Token`. Inyecta `X-Player-Id` con el `subject` del JWT y
  `X-Player-Roles` con el claim `roles` (unido por comas) o, si no existe, con
  las *authorities* del token. `X-Internal-Token` nunca se reinyecta. Si no hay
  JWT (rutas públicas), **solo limpia** las tres cabeceras y continúa la cadena.
- **Errores.** Ninguno propio.
- **Configuración.** Ninguna: opera siempre que la petición llega a esta fase.
- **Clase.** [`IdentityHeadersFilter`](../src/main/java/com/killerprotocol/gateway/filter/IdentityHeadersFilter.java).

## 8. RateLimitFilter

- **Propósito.** Limitar la tasa de peticiones por jugador o por IP con una
  cubeta de tokens (Bucket4j).
- **Orden y porqué.** También tras `AUTHORIZATION`, con `addFilterAfter(...)` en
  [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java). Necesita la identidad ya
  resuelta para usar `player:<sub>` como clave; sin autenticación no habría
  clave estable por jugador.
- **Clave de la cubeta.** `player:<sub>` si hay JWT; si-no `ip:<dirección>`,
  tomada de la dirección remota, con reserva al primer valor de
  `X-Forwarded-For` y, si tampoco hay, `"desconocida"`.
- **Cabeceras.** Lee `X-Forwarded-For` como reserva de IP; escribe `Retry-After`
  al exceder el límite.
- **Errores.** `429 Too Many Requests` en `application/problem+json` con la
  propiedad extra `retryAfterSec` y la cabecera `Retry-After`. Es **idempotente**:
  marca el exchange con el atributo `ATRIBUTO_APLICADO` y, si se re-ejecuta
  sobre el mismo exchange, deja pasar sin consume un token nuevo.
- **Configuración.** Bloque `gateway.rate-limit`
  ([`RateLimitProperties`](../src/main/java/com/killerprotocol/gateway/config/RateLimitProperties.java)): `enabled`
  (`RATE_LIMIT_ENABLED`), `solicitudes-general` (120), `solicitudes-auth` (10),
  `ventana-segundos` (60), `rutas-cerradas` (`/api/v1/auth/**`), `max-claves`
  (10000) y `limpiar-cada-segundos` (600). Se omite en `/actuator` y fuera de la
  whitelist.
- **Clase.** [`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java).

## 9. Componentes de soporte

**[`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java).** Mantiene **dos**
`ConcurrentHashMap` de cubetas, `generales` y `auth`; `para(clave, rutaCerrada)`
elige mapa y `Bandwidth` (`simple`) y crea la cubeta con `computeIfAbsent`. La
purga (`limpiarSiProcede()`) se dispara si se cumple **cualquiera** de dos
condiciones: ha pasado el intervalo de limpieza (`limpiar-cada-segundos`, 600 s,
medido con `System.nanoTime()`), o el total de claves supera `max-claves`
(10000). La marca de tiempo avanza con `compareAndSet`, así que un solo hilo
ejecuta la purga. `purgar()` ordena las claves por **orden natural** y elimina
las que exceden `maxClaves`, conservando las últimas.

**[`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java).** Decide si una ruta usa la
cubeta cerrada de autenticación. Normaliza los patrones en el constructor y
aplica `coincide()`: un patrón terminado en `/**` se trata como **prefijo**
(coincide con el prefijo exacto o con cualquier ruta que empiece por
`prefijo + "/"`); cualquier otro patrón exige igualdad exacta. Expone además
`dentroDeListaBlanca(ruta, rutasBlancas)`, que normaliza y compara contra
`gateway.whitelist.rutas`; lo usa `RateLimitFilter` para no limitar rutas que
`BlockInternalFilter` ya habría rechazado.

## 10. Normalización de rutas

`normalizarRuta()` está **duplicada** en [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java)
y [`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java) con lógica idéntica. Reglas, en orden:

| Entrada | Resultado | Motivo |
|---|---|---|
| `null` | `""` (cadena vacía) | La petición no trae URI utilizable. |
| Contiene `..` | `null` | **Rechazo total**: `BlockInternalFilter.rutaBloqueada()` trata `null` como bloqueada y responde 404; `LimiteRutas.esCerrada()` devuelve `false`. |
| Mayúsculas | minúsculas (`Locale.ROOT`) | Evita evadir patrones con `/API/V1/...`. |
| `;param` | se descarta el segmento hasta el `;` | Elimina *matrix parameters* usados para colar texto. |
| Segmento vacío o `.` | se omite | Colapsa `//` y `/./`. |
| Resultado vacío | `"/"` | La raíz se representa de forma canónica. |

El resultado siempre empieza por `/`. **Por qué importa:** los patrones de la
whitelist se normalizan con la misma función en el constructor
(`normalizarPatrones()`), de modo que la comparación es entre dos cadenas en la
misma forma. Sin normalización, variantes como `/api/v1/ACCOUNTS/../accounts/`,
`/api/v1/accounts;x=1` o `/API/V1/ACCOUNTS/**` podrían pasar el filtro y llegar
al enrutado.
