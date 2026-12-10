# Seguridad — Gateway

Modelo de seguridad completo del Gateway (API Gateway de Killer Protocol):
autenticación JWT, rutas públicas, inyección de identidad, lista blanca, rate
limiting y CORS. Cada sección explica el **qué** y el **porqué**, con el enlace
a la clase que lo implementa.

Para el orden de ejecución de los filtros ver [`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md).

## 1. Autenticación JWT

El Gateway es un **recurso OAuth2**: no emite tokens, solo los verifica. La
configuración vive en [`application.yml`](../src/main/resources/application.yml)
y se materializa en [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java):

| Propiedad | Valor | Para qué |
|---|---|---|
| `jwk-set-uri` | `${JWKS_URI:http://localhost:8081/.well-known/jwks.json}` | Dónde obtener las claves públicas |
| `issuer-uri` | `killer-cuentas` | Quién emitió el token |
| `audiences` | `killer-api` | Para quién está destinado el token |
| `jws-algorithms` | `RS256` | Algoritmo de firma admitido |

**Por qué RS256 (asimétrico) y no HS256:** con RSA, Cuentas firma con su clave
privada y el Gateway solo necesita la pública. El compromiso del Gateway no
permite forjar tokens, porque la clave privada nunca sale de Cuentas.

**Por qué verificar issuer y audience:** la firma prueba que el token fue
emitido por alguien con la clave privada, pero no que fuera *para este
sistema*. Un token válido de otro servicio (u otro entorno) pasaría la firma.
`JwtIssuerValidator` y `JwtAudienceValidator` cierran ese hueco.

### Validador combinado

El `NimbusReactiveJwtDecoder` de `jwtDecoder()` recibe un validador propio:
`DelegatingOAuth2TokenValidator`, una clase privada de
[`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) que
ejecuta tres validadores **en corto circuito** (el primero que falle determina
el resultado):

1. `JwtValidators.createDefault()` — verifica la firma y la expiración.
2. `JwtIssuerValidator("killer-cuentas")`.
3. `JwtAudienceValidator("killer-api")`.

El orden importa: validar la firma y el `exp` primero evita invertir trabajo en
comparaciones de issuer/audience sobre un token cuya firma aún no es fiable.

### Respuesta ante un token inválido

Token ausente, expirado, con firma inválida o con issuer/audience incorrectos
→ **`401 application/problem+json`**, escrito por
`problemAuthenticationEntryPoint()`, que delega en
[`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java).

El entry point se registra **dos veces** (en `exceptionHandling` y en
`oauth2ResourceServer`) para cubrir tanto los fallos de autorización como los de
autenticación con el mismo formato de respuesta.

> **Detalle verificado por [`SeguridadJwtTest`](../src/test/java/com/killerprotocol/gateway/SeguridadJwtTest.java):**
> la respuesta 401 **no** incluye la cabecera `WWW-Authenticate`. Se omite a
> propósito para no revelar al cliente el esquema de autenticación esperado.

## 2. Rutas públicas vs. autenticadas

La regla por defecto es **deny**: `anyExchange().authenticated()`. Solo lo
listado en `RUTAS_PUBLICAS` ([`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java))
y los pre-vuelos quedan fuera:

| Ruta | Método | Por qué es pública |
|---|---|---|
| `/api/v1/auth/google` | POST | Login inicial: el cliente todavía no tiene token. |
| `/api/v1/auth/2fa/verify` | POST | Verificación del segundo factor: se valida antes de emitir el token. |
| `/api/v1/auth/refresh` | POST | Renovación del token: el access token puede estar expirado. |
| `/actuator/health` | GET | Healthcheck del contenedor y de `docker compose`. |
| `/fallback` | interno | Punto de aterrizaje del `CircuitBreaker` (`forward:/fallback`). |

Además, `pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()` deja pasar todos
los pre-vuelos CORS, que por definición no llevan credencial.

**Nota importante:** `RUTAS_PUBLICAS` no restringe el método HTTP; las rutas de
autenticación son `POST` porque así lo declaran los predicados del enrutado en
[`application.yml`](../src/main/resources/application.yml), no porque la
seguridad lo exija.

**Distinción clave — "pública" ≠ "en la whitelist":**

| Concepto | Quién lo controla | Efecto de no estar |
|---|---|---|
| Whitelist (`gateway.whitelist.rutas`) | `BlockInternalFilter` | `404` |
| Pública (`RUTAS_PUBLICAS`) | Spring Security | `401` |

Las dos listas son independientes. `/api/v1/auth/logout`, por ejemplo, **sí**
está en la whitelist (pasa el filtro) pero **no** es pública (exige JWT).
[`RutasBlancasTest`](../src/test/java/com/killerprotocol/gateway/RutasBlancasTest.java) verifica que las 10 rutas del
enrutado estén declaradas y que ninguna ruta `/internal` ni `/actuator` se cuele
en los predicados.

## 3. Inyección de identidad

Los microservicios **no** validan el JWT: confían en las cabeceras que el
Gateway añade. [`IdentityHeadersFilter`](../src/main/java/com/killerprotocol/gateway/filter/IdentityHeadersFilter.java)
garantiza que esas cabeceras siempre vengan del token y nunca del cliente.

### Cabeceras que el Gateway ELIMINA de toda petición del cliente

| Cabecera | Por qué se elimina |
|---|---|
| `X-Player-Id` | Permitiría suplantar a otro jugador. |
| `X-Player-Roles` | Permitiría escalar privilegios (p. ej. inyectar `ADMIN`). |
| `X-Internal-Token` | Credencial de comunicación interna servicio-a-servicio; nunca debe llegar de fuera. |

La limpieza se hace **siempre**, incluso en rutas públicas donde no hay JWT que
inyectar: si el cliente los mandara, desaparecerían.

### Cabeceras que el Gateway INYECTA desde el JWT

| Cabecera | Origen en el token |
|---|---|
| `X-Player-Id` | Claim `sub` (el *subject* del JWT). |
| `X-Player-Roles` | Claim `roles` (lista unida por comas); si no existe o viene vacía, las *authorities* del token. |

### Por qué este modelo es seguro

El filtro se registra con
`addFilterAfter(new IdentityHeadersFilter(), SecurityWebFiltersOrder.AUTHORIZATION)`
en [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java), es
decir **después** de autorizar. En esa posición puede leer el
`JwtAuthenticationToken` del contexto reactivo, y la operación es siempre la
misma: borrar lo que llegó del cliente y escribir lo verificado. Como el Gateway
es la única puerta de entrada de los microservicios, estos pueden confiar
ciegamente en las cabeceras.

Si la petición es pública (sin JWT), el filtro **solo limpia** y continúa la
cadena sin inyectar identidad: el destino recibe la petición sin cabeceras de
jugador.

## 4. Lista blanca estricta

[`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java)
responde **`404`** (no `403`) a toda ruta fuera de `gateway.whitelist.rutas`.

**Por qué 404 y no 403:** un `403` confirma que la ruta **existe** pero que no
tienes permiso, lo que filtra información sobre la superficie del sistema. Un
`404` es indistinguible de una ruta inexistente y no revela nada al atacante que
enumera endpoints.

El filtro se ejecuta en `HIGHEST_PRECEDENCE + 10`, **antes** de Spring Security,
de modo que la ruta se descarta sin gastar la verificación criptográfica del JWT.

Reglas adicionales del filtro:

- `/actuator/**` responde 404 salvo `/actuator/health`.
- Los pre-vuelos CORS (`OPTIONS` con `Origin` y `Access-Control-Request-Method`)
  pasan de largo: no llevan JWT ni cabeceras de negocio.
- Cualquier ruta que contenga `..` se normaliza a `null` y se considera
  bloqueada (véase la normalización en
  [`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md)).

### Rutas bloqueadas explícitamente

De `gateway.whitelist.bloqueadas` en [`application.yml`](../src/main/resources/application.yml):

| Patrón | Motivo |
|---|---|
| `/internal/**` | Comunicación interna servicio-a-servicio; no es API pública. |
| `/api/v1/players/**` | Dominio de otro servicio; no se publica por el Gateway. |
| `/api/v1/servers/**` | Idem. |
| `/api/v1/anticheat/**` | Idem. |
| `/api/v1/sim/**` | Idem. |
| `/.well-known/**` | El JWKS lo consume el **Gateway** servidor a servidor, no el navegador. |
| `/v3/api-docs/**` | Documentación OpenAPI no pública. |
| `/swagger-ui/**` | Idem. |
| `/actuator/**` | Solo `/actuator/health` está permitido. |

**La lista blanca es estricta:** aunque una ruta no aparezca en `bloqueadas`, si
no está en `rutas` también recibe `404`. La lista de bloqueados es
documentacional/explicita, no el mecanismo que decide.

## 5. Rate limiting

[`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java)
limita la tasa de peticiones con cubetas de tokens (Bucket4j), gestionadas por
[`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java).

### Clave de la cubeta

| Condición | Clave | Por qué |
|---|---|---|
| Hay JWT válido | `player:<sub>` | El límite sigue al jugador, no a la IP: un jugador detrás de NAT o con IP dinámica no compite con otros. |
| No hay JWT | `ip:<dirección remota>` | Sin identidad no hay otro identificador estable; se limita por origen de red. |

La IP se toma de la dirección remota; si no está disponible se usa el primer
valor de `X-Forwarded-For`, y si tampoco hay, `"desconocida"`.

### Límites

| Cubeta | Límite | Configurable con | Se aplica a |
|---|---|---|---|
| General | 120 solicitudes / 60 s | `RATE_LIMIT_GENERAL`, `RATE_LIMIT_WINDOW_SEC` | Toda ruta de la whitelist |
| Auth | 10 solicitudes / 60 s | `RATE_LIMIT_AUTH` | `gateway.rate-limit.rutas-cerradas` (`/api/v1/auth/**`) |

**Por qué dos cubetas:** el límite estricto de autenticación (10/min) protege
contra fuerza bruta y enumeración de cuentas, mientras el general (120/min)
evita el abuso del API sin penalizar el uso normal. Son mapas de cubetas
independientes, así que agotar la de auth no bloquea el resto de la API.

### Respuesta al exceder

`429 application/problem+json` con:

- La cabecera **`Retry-After`** (segundos hasta la recarga).
- La propiedad extra **`retryAfterSec`** en el cuerpo, con el mismo valor
  (mínimo 1, redondeado hacia arriba).

El filtro se omite en `/actuator` y en cualquier ruta fuera de la whitelist
(éstas ya recibieron `404`). Es **idempotente**: marca el exchange con
`ATRIBUTO_APLICADO` para no consumir dos tokens si se re-ejecuta.

Se puede desactivar por completo con `RATE_LIMIT_ENABLED=false`.

> **Limitación a conocer:** las cubetas son **locales por instancia**. Detrás de
> varias réplicas del Gateway, el límite efectivo se multiplica por el número de
> instancias. Es una decisión consciente: el Gateway es *stateless* y no depende
> de Redis ni de una base de datos.

## 6. CORS

Configurado en [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java)
y aplicado por un `CorsWebFilter` con orden `HIGHEST_PRECEDENCE`.

| Aspecto | Valor |
|---|---|
| Orígenes | `gateway.cors.origenes` (`CORS_ORIGINS`, por defecto `http://localhost:5173`) |
| Métodos | `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` |
| Cabeceras permitidas | `Authorization`, `Content-Type`, `Idempotency-Key`, `X-Request-Id` |
| Cabecera expuesta | `X-Request-Id` |
| `allowCredentials` | `false` |
| `maxAge` | 3600 s |

**Normalización de orígenes:** `CorsConfig.normalizarOrigenes()` divide por
comas, quita espacios vacíos, **antepondrá `http://` si falta el esquema** y
elimina duplicados. Esto evita que un valor como `localhost:5173` (sin esquema)
no case con nada y el pre-vuelo falle de forma poco evidente.

**Por qué `allowCredentials` en `false`:** la autenticación viaja en la cabecera
`Authorization` con un Bearer token, no en cookies. Con credenciales deshabilitadas
el navegador no envía cookies automáticamente, lo que elimina la superficie de
CSRF vía cookies.

**Por qué el `CorsWebFilter` va primero:** los pre-vuelos `OPTIONS` no llevan
JWT. Si CORS se resolviera después de la lista blanca o de la seguridad, todos
los pre-vuelos serían rechazados y el navegador no podría llamar a la API.

**Por qué se expone `X-Request-Id`:** sin `Access-Control-Expose-Headers`, el
navegador oculta esa cabecera al JavaScript y el cliente no podría correlacionar
sus peticiones con los logs del servidor.

## 7. Resumen de capas

| Capa | Componente | Respuesta al fallar |
|---|---|---|
| CORS | `CorsWebFilter` | Sin cabeceras CORS habilitantes |
| Lista blanca | `BlockInternalFilter` | `404` |
| Timeout | `TimeoutFilter` | `504` |
| Autenticación | Spring Security + JWKS | `401` |
| Identidad | `IdentityHeadersFilter` | (nunca falla; limpia e inyecta) |
| Rate limit | `RateLimitFilter` | `429` + `Retry-After` |
| Enrutado | `CircuitBreaker` por ruta | `503` |

Todas las respuestas de error son `application/problem+json`; el catálogo
completo con ejemplos está en
[`05-errores-problem-json.md`](05-errores-problem-json.md).
