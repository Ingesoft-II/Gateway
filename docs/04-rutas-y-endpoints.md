# Rutas y endpoints — Gateway

Referencia completa de rutas del Gateway (API Gateway de Killer Protocol): a
dónde enruta cada una, qué seguridad exige, qué rate limit aplica y qué circuit
breaker le corresponde. Incluye la guía para añadir una ruta nueva.

Toda la información sale de [`application.yml`](../src/main/resources/application.yml)
(rutas y whitelist), [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java)
(rutas públicas) y [`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java)
(cubeta cerrada).

## 1. Tabla de enrutado

Las 6 rutas declaradas en `spring.cloud.gateway.server.webflux.routes`:

| Ruta(s) | Método | Destino (`uri`) | ¿Requiere JWT? | Rate limit | Circuit breaker |
|---|---|---|---|---|---|
| `/api/v1/auth/google`, `/api/v1/auth/2fa/verify`, `/api/v1/auth/refresh` | `POST` | Cuentas (`${CUENTAS_URI:http://localhost:8081}`) | **NO** (está en `RUTAS_PUBLICAS`) | auth: 10/60 s | `cuentas-auth` |
| `/api/v1/auth/logout` | cualquier | Cuentas (`${CUENTAS_URI}`) | **SÍ** | general: 120/60 s | `cuentas-autenticado` |
| `/api/v1/accounts/**` | cualquier | Cuentas (`${CUENTAS_URI}`) | **SÍ** | general: 120/60 s | `cuentas-autenticado` |
| `/api/v1/social/**` | cualquier | Cuentas (`${CUENTAS_URI}`) | **SÍ** | general: 120/60 s | `cuentas-autenticado` |
| `/api/v1/matchmaking/**` | cualquier | Matchmaking (`${MATCHMAKING_URI:http://localhost:8082}`) | **SÍ** | general: 120/60 s | `matchmaking` |
| `/api/v1/progress/**` | cualquier | Progreso (`${PROGRESO_URI:http://localhost:8083}`) | **SÍ** | general: 120/60 s | `progreso` |
| `/api/v1/shop/**` | cualquier | Tienda (`${TIENDA_URI:http://localhost:8084}`) | **SÍ** | general: 120/60 s | `tienda` |
| `/api/v1/moderation/**` | cualquier | Moderación (`${MODERACION_URI:http://localhost:8085}`) | **SÍ** | general: 120/60 s | `moderacion` |

Observaciones sobre la tabla:

- **Método `POST` solo en la primera fila:** es el único predicado con
  `Method=POST` del YAML. Las demás rutas no declaran predicado de método, así
  que aceptan cualquier verbo HTTP.
- **Tres rutas comparten `cuentas-autenticado`:** `logout`, `accounts/**` y
  `social/**` son tres predicados de rutas **distintas** que apuntan al mismo
  destino y al mismo circuito. Un fallo de Cuentas afecta a las tres a la vez,
  que es el comportamiento deseado.
- **Cada destino tiene su propio circuito:** si Matchmaking se cae, las rutas de
  Cuentas y Progreso siguen atendiendo. Es el aislamiento de fallos que justifica
  nombrar un circuito por destino.
- **`fallbackUri: forward:/fallback` en las 6 rutas:** si el circuito se abre o
  la llamada falla, la petición se redirige internamente a `/fallback`, donde
  [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java)
  lanza `ResponseStatusException(503)` → `503 application/problem+json`.

## 2. Rutas de infraestructura

Estas rutas **no** están en la tabla de enrutado: no tienen predicado `Path` en
el YAML.

| Ruta | Comportamiento | Quién la usa |
|---|---|---|
| `/actuator/health` | Pública (está en `RUTAS_PUBLICAS`), expuesta por `management.endpoints.web.exposure.include=health`. Sin rate limit y sin enrutado: la atiende el propio Actuator. | `HEALTHCHECK` del [`Dockerfile`](../Dockerfile) y `healthcheck` de [`docker-compose.yml`](../docker-compose.yml). |
| `/fallback` | Pública en seguridad, pero **no es una ruta de cliente**: solo la invoca el `CircuitBreaker` vía `forward`. Responde `503`. | El framework, internamente. |
| `/actuator/**` (resto) | `404 application/problem+json`. Lo garantizan dos capas: `BlockInternalFilter` (solo permite `/actuator/health`) y `management.endpoint.health.show-details=never` más la exposición limitada a `health`. | Nadie: está bloqueado a propósito. |

`/actuator/health` devuelve solo `{"status":"UP"}`: al no exponer detalles, no
filtra información del entorno a quien consiga llamarlo.

## 3. Rutas bloqueadas

De `gateway.whitelist.bloqueadas` en [`application.yml`](../src/main/resources/application.yml):

| Patrón | Motivo del bloqueo |
|---|---|
| `/internal/**` | Comunicación interna servicio-a-servicio. No es API pública y no debe ser alcanzable desde el cliente. |
| `/api/v1/players/**` | Dominio de otro servicio que no se publica a través del Gateway. |
| `/api/v1/servers/**` | Idem. |
| `/api/v1/anticheat/**` | Idem. |
| `/api/v1/sim/**` | Idem. |
| `/.well-known/**` | El JWKS (`/.well-known/jwks.json`) lo consume el **Gateway** servidor a servidor contra Cuentas; el navegador nunca necesita llamarlo. |
| `/v3/api-docs/**` | Documentación OpenAPI: no debe ser pública. |
| `/swagger-ui/**` | Idem. |
| `/actuator/**` | Solo `/actuator/health` está permitido; el resto revelaría información del entorno. |

**La lista blanca es estricta.** [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java)
no comprueba la lista de bloqueados para decidir: decide contra
`gateway.whitelist.rutas`. Una ruta que no esté en `rutas` recibe `404` **aunque
no aparezca en `bloqueadas`**. La lista de bloqueados existe para hacer explícito
qué se rechaza a propósito y por qué, no como mecanismo de denegación.

### Respuesta de bloqueo verificada

[`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java)
fija el contrato con tres casos:

| Petición | Respuesta |
|---|---|
| `GET /api/v1/desconocida` | `404` + `application/problem+json`, con `title` `"No encontrado"` e `instance` `/api/v1/desconocida` |
| `GET /internal/v1/players/p-1/loadout` | `404` + `application/problem+json` |
| `GET /actuator/env` | `404` + `application/problem+json` |

Los tres casos son indistinguibles entre sí: el cliente no puede inferir si la
ruta existe.

### Whitelist completa

`gateway.whitelist.rutas` (lo que sí pasa `BlockInternalFilter`):

```text
/api/v1/auth/google      /api/v1/matchmaking/**
/api/v1/auth/2fa/verify  /api/v1/progress/**
/api/v1/auth/refresh     /api/v1/shop/**
/api/v1/auth/logout      /api/v1/moderation/**
/api/v1/accounts/**      /actuator/health
/api/v1/social/**
```

## 4. Cómo añadir una ruta nueva

Checklist ejecutable. Los pasos 2–3 son los que más se olvidan y los que
provocan un `404` en producción.

1. **Implementar la ruta en el microservicio destino.** Fuera del alcance del
   Gateway: el Gateway no contiene lógica de negocio.
2. **Declarar la ruta en [`application.yml`](../src/main/resources/application.yml)**,
   dentro de `spring.cloud.gateway.server.webflux.routes`. Añadir una entrada
   nueva o extender el `Path` de una existente:

   ```yaml
   - id: tienda
     uri: ${TIENDA_URI:http://localhost:8084}
     predicates:
       - Path=/api/v1/shop/**,/api/v1/nuevo/**   # <-- aquí se extiende
     filters:
       - name: CircuitBreaker
         args:
           name: tienda
           fallbackUri: forward:/fallback
   ```

   Si el destino es un servicio nuevo, usa una variable propia
   (`${NUEVO_URI:http://localhost:8086}`) y **nombra el circuito** con ese
   destino, incluyendo `fallbackUri: forward:/fallback`.
3. **Añadir el patrón a `gateway.whitelist.rutas`.** Sin esto,
   `BlockInternalFilter` responde `404` antes de llegar al enrutado.
4. **Si la ruta NO requiere JWT, añadirla a `RUTAS_PUBLICAS`** en
   [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java).
   Sin esto, Spring Security responde `401` aunque la ruta esté enrutada y en la
   whitelist.
5. **Si debe tener el límite estricto de autenticación**, añadir el patrón a
   `gateway.rate-limit.rutas-cerradas` (hoy `/api/v1/auth/**`).
   [`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java)
   interpreta el sufijo `/**` como prefijo, así que `/api/v1/auth/**` cubre
   cualquier subruta de autenticación.
6. **Escribir o ampliar tests.** Plantillas:
   - [`RutasBlancasTest`](../src/test/java/com/killerprotocol/gateway/RutasBlancasTest.java):
     verifica que el predicado `Path` de la ruta esté declarada en el enrutado y
     que ninguna ruta `/internal` ni `/actuator` se cuele.
   - [`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java):
     verifica el `404 problem+json` de las rutas bloqueadas.
7. **Actualizar este documento** (`docs/04-rutas-y-endpoints.md`) en el mismo
   PR, añadiendo la fila a la tabla de enrutado.

### Los tres puntos de configuración son independientes

Un error típico es creer que con declarar la ruta en el YAML ya basta. Las tres
listas se comprueban en fases distintas del pipeline:

| Lista | Se comprueba en | Si falta |
|---|---|---|
| `gateway.whitelist.rutas` | `BlockInternalFilter` (antes de seguridad) | `404` |
| `RUTAS_PUBLICAS` | Spring Security | `401` en rutas que debían ser públicas |
| `gateway.rate-limit.rutas-cerradas` | `RateLimitFilter` | Se aplica el límite general (120/min) en vez del estricto (10/min) |

El tercer caso es el más silencioso: la ruta funciona, pero con un límite menos
restrictivo del pretendido.

## 5. Referencias

- [`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md) — orden real de los
  filtros que evalúan cada ruta.
- [`03-seguridad.md`](03-seguridad.md) — autenticación JWT, identidad, rate
  limit y CORS.
- [`05-errores-problem-json.md`](05-errores-problem-json.md) — catálogo de
  errores (`401`, `404`, `429`, `503`, `504`).
- [`07-configuracion.md`](07-configuracion.md) — variables de entorno y valores
  por defecto de cada `uri`.
