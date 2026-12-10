# Configuración — Gateway

Referencia completa de la configuración del API Gateway de Killer Protocol: cómo
se resuelven los valores, qué variables de entorno admite, qué properties
`gateway.*` expone la aplicación y cómo se gestionan los secretos en el
despliegue Docker.

Fuentes de verdad: [`application.yml`](../src/main/resources/application.yml),
[`env.properties.example`](../env.properties.example) y las clases
`*Properties` de [`config/`](../src/main/java/com/killerprotocol/gateway/config/).

## 1. Cómo se resuelve la configuración

Spring Boot resuelve cada valor con la siguiente precedencia (de mayor a menor):

1. **Variable de entorno** (o propiedad de sistema JVM) con el mismo nombre.
2. **Propiedad declarada en [`application.yml`](../src/main/resources/application.yml)**.
3. **Valor por defecto en línea**, escrito como `${VAR:default}` dentro del YAML.

Ejemplo: `jwk-set-uri: ${JWKS_URI:http://localhost:8081/.well-known/jwks.json}`.
Si defines la variable de entorno `JWKS_URI`, se usa esa; si no, se usa la URL
por defecto del YAML.

En el contenedor Docker el papel lo juega
[`docker-entrypoint.sh`](../docker-entrypoint.sh): al arrancar lee el archivo
montado en `/app/env.properties` (o en `$GATEWAY_ENV_FILE` si se redefine) y
exporta cada línea `CLAVE=valor` como variable de entorno **antes** de lanzar la
JVM. El script:

- Ignora las líneas vacías y las que empiezan por `#` (comentarios).
- Ignora las líneas sin `=`.
- Si el archivo no existe, arranca con el entorno heredado del contenedor
  (los defaults del YAML siguen aplicando).

Así, el mismo artefacto se configura sin recompilar: basta con ajustar
`env.properties` en el host (ver sección 5).

## 2. Variables de entorno

Todas las variables se leen desde [`application.yml`](../src/main/resources/application.yml)
y, en el despliegue Docker, pueden fijarse en `env.properties`. Valores por
defecto tomados literalmente del YAML:

| Variable | Descripción | Valor por defecto | Dónde se usa |
|---|---|---|---|
| `JWKS_URI` | URL del endpoint JWKS con las claves públicas (RS256) para validar los JWT. | `http://localhost:8081/.well-known/jwks.json` | `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` |
| `CUENTAS_URI` | Base URL del microservicio Cuentas (auth, cuentas y social). | `http://localhost:8081` | Rutas `cuentas-auth-publico` y `cuentas-autenticado` |
| `MATCHMAKING_URI` | Base URL del microservicio Matchmaking. | `http://localhost:8082` | Ruta `matchmaking` |
| `PROGRESO_URI` | Base URL del microservicio Progreso. | `http://localhost:8083` | Ruta `progreso` |
| `TIENDA_URI` | Base URL del microservicio Tienda. | `http://localhost:8084` | Ruta `tienda` |
| `MODERACION_URI` | Base URL del microservicio Moderación. | `http://localhost:8085` | Ruta `moderacion` |
| `CORS_ORIGINS` | Orígenes permitidos por CORS, separados por coma. | `http://localhost:5173` | `gateway.cors.origenes` (normalizado por [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java)) |
| `RATE_LIMIT_ENABLED` | Activa o desactiva el rate limiting. | `true` | `gateway.rate-limit.enabled` |
| `RATE_LIMIT_GENERAL` | Solicitudes por ventana en la cubeta general. | `120` | `gateway.rate-limit.solicitudes-general` |
| `RATE_LIMIT_AUTH` | Solicitudes por ventana en la cubeta de rutas cerradas (auth). | `10` | `gateway.rate-limit.solicitudes-auth` |
| `RATE_LIMIT_WINDOW_SEC` | Tamaño de la ventana de recarga, en segundos. | `60` | `gateway.rate-limit.ventana-segundos` |
| `RATE_LIMIT_MAX_KEYS` | Máximo de claves (jugadores/IPs) retenidas en memoria antes de purgar. | `10000` | `gateway.rate-limit.max-claves` |
| `GATEWAY_TIMEOUT` | Timeout por petición hacia el destino. | `5s` | `gateway.resiliencia.timeout` |
| `SERVER_PORT` | Puerto HTTP del Gateway. | `8079` | `server.port` |

Además, [`env.properties.example`](../env.properties.example) incluye dos
variables que **no** pertenecen a la aplicación sino al orquestador compose
(ve [`docs/08-despliegue-docker.md`](08-despliegue-docker.md)):

| Variable | Descripción | Valor por defecto | Dónde se usa |
|---|---|---|---|
| `GATEWAY_VERSION` | Etiqueta de la imagen a desplegar. | `0.0.1-SNAPSHOT` (versión del `pom.xml`) | `image:` del [`docker-compose.yml`](../docker-compose.yml) |
| `GATEWAY_IMAGE` | Imagen completa, tiene prioridad sobre `GATEWAY_VERSION`. | — | `image:` del [`docker-compose.yml`](../docker-compose.yml) |

> **Nota:** la plantilla fija `SERVER_PORT=8080`, pero el `HEALTHCHECK` del
> [`Dockerfile`](../Dockerfile) y el compose usan el puerto **8079**; si cambias
> `SERVER_PORT`, ajusta también el mapeo de puertos del compose.

## 3. Properties de la aplicación (`gateway.*`)

Cada prefijo se enlaza a un `record` inmutable anotado con
`@ConfigurationProperties`. El prefijo `gateway.cors` no tiene clase propia: se
inyecta con `@Value("${gateway.cors.origenes}")` en [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java).

### 3.1 `gateway.cors`

| Propiedad | Tipo | Default | Clase |
|---|---|---|---|
| `gateway.cors.origenes` | `String` (lista separada por comas) | `http://localhost:5173` (de `${CORS_ORIGINS}`) | [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java) |

`CorsConfig.normalizarOrigenes()` recorta cada entrada, antepone `http://` si
falta el esquema y elimina duplicados.

### 3.2 `gateway.rate-limit`

Clase: [`RateLimitProperties`](../src/main/java/com/killerprotocol/gateway/config/RateLimitProperties.java)
(habilitada con `@EnableConfigurationProperties` en
[`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java)).

| Propiedad | Tipo | Default | Clase |
|---|---|---|---|
| `gateway.rate-limit.enabled` | `boolean` | `${RATE_LIMIT_ENABLED:true}` | `RateLimitProperties` |
| `gateway.rate-limit.solicitudes-general` | `int` | `${RATE_LIMIT_GENERAL:120}` | `RateLimitProperties` |
| `gateway.rate-limit.solicitudes-auth` | `int` | `${RATE_LIMIT_AUTH:10}` | `RateLimitProperties` |
| `gateway.rate-limit.ventana-segundos` | `int` (segundos) | `${RATE_LIMIT_WINDOW_SEC:60}` | `RateLimitProperties` |
| `gateway.rate-limit.rutas-cerradas` | `List<String>` | `/api/v1/auth/**` | `RateLimitProperties` |
| `gateway.rate-limit.max-claves` | `int` | `${RATE_LIMIT_MAX_KEYS:10000}` | `RateLimitProperties` |
| `gateway.rate-limit.limpiar-cada-segundos` | `int` (segundos) | `600` (fijo en el YAML) | `RateLimitProperties` |

Defensa en el record: si `ventana` llega `null` se usa **1 minuto** y si
`limpieza` llega `null` se usa **10 minutos**. [`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java)
construye las dos cubetas (`Bandwidth.simple`) con la ventana configurada y
purga por tiempo (`limpiar-cada-segundos`) o por desborde de `maxClaves`.

### 3.3 `gateway.resiliencia`

Clase: [`ResilienciaProperties`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaProperties.java)
(habilitada en [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java)).
Los seis campos alimentan el circuit breaker de Resilience4j que construye
[`ResilienciaConfig`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaConfig.java).

| Propiedad | Tipo | Default | Clase |
|---|---|---|---|
| `gateway.resiliencia.timeout` | `Duration` | `${GATEWAY_TIMEOUT:5s}`; el record usa `5 s` si es `null` | `ResilienciaProperties` |
| `gateway.resiliencia.sliding-window-size` | `int` | `100` | `ResilienciaProperties` |
| `gateway.resiliencia.minimum-number-of-calls` | `int` | `100` | `ResilienciaProperties` |
| `gateway.resiliencia.failure-rate-threshold` | `float` | `50` | `ResilienciaProperties` |
| `gateway.resiliencia.wait-duration-in-open-state` | `Duration` | `60 s` | `ResilienciaProperties` |
| `gateway.resiliencia.permitted-number-of-calls-in-half-open-state` | `int` | `10` | `ResilienciaProperties` |

Solo `timeout` está expuesto en el YAML (con `${GATEWAY_TIMEOUT:5s}`); los
otros cinco toman el valor del constructor compacto del record, que además
sustituye cualquier valor `<= 0` por el default. El `timeout` lo aplica
[`TimeoutFilter`](../src/main/java/com/killerprotocol/gateway/filter/TimeoutFilter.java)
a cada petición (504 al excederlo) y [`ResilienciaConfig`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaConfig.java)
lo registra también como `TimeLimiterConfig` del circuit breaker.

### 3.4 `gateway.whitelist`

Clase: [`RutasBlancasProperties`](../src/main/java/com/killerprotocol/gateway/config/RutasBlancasProperties.java)
(habilitada en [`GatewayApplication`](../src/main/java/com/killerprotocol/gateway/GatewayApplication.java));
la consume [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java).

| Propiedad | Tipo | Default | Clase |
|---|---|---|---|
| `gateway.whitelist.rutas` | `List<String>` | Lista del YAML (abajo) | `RutasBlancasProperties` |
| `gateway.whitelist.bloqueadas` | `List<String>` | Lista del YAML (abajo) | `RutasBlancasProperties` |

Ambas listas se copian de forma inmutable (`List.copyOf`); si `rutas` llega
vacía, el filtro registra un `warn` y bloquea toda petición.

**`gateway.whitelist.rutas` (permitidas, por defecto):**
`/api/v1/auth/google`, `/api/v1/auth/2fa/verify`, `/api/v1/auth/refresh`,
`/api/v1/auth/logout`, `/api/v1/accounts/**`, `/api/v1/social/**`,
`/api/v1/matchmaking/**`, `/api/v1/progress/**`, `/api/v1/shop/**`,
`/api/v1/moderation/**`, `/actuator/health`.

**`gateway.whitelist.bloqueadas` (por defecto):**
`/internal/**`, `/api/v1/players/**`, `/api/v1/servers/**`,
`/api/v1/anticheat/**`, `/api/v1/sim/**`, `/.well-known/**`, `/v3/api-docs/**`,
`/swagger-ui/**`, `/actuator/**`.

La lista blanca es **estricta**: toda ruta que no esté en `rutas` recibe
404 aunque no aparezca en `bloqueadas`. Detalle del comportamiento en
[`docs/03-seguridad.md`](03-seguridad.md) y [`docs/04-rutas-y-endpoints.md`](04-rutas-y-endpoints.md).

## 4. Propiedades de Spring relevantes

Definidas en [`application.yml`](../src/main/resources/application.yml) salvo
donde se indique lo contrario:

| Propiedad | Valor | Efecto |
|---|---|---|
| `server.port` | `${SERVER_PORT:8079}` | Puerto HTTP del Gateway. |
| `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` | `${JWKS_URI:http://localhost:8081/.well-known/jwks.json}` | JWKS del que se obtienen las claves públicas RS256. |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `killer-cuentas` | Issuer esperado en el claim `iss` del JWT. |
| `spring.security.oauth2.resourceserver.jwt.audiences` | `killer-api` | Audiencia esperada en el claim `aud`. |
| `spring.security.oauth2.resourceserver.jwt.jws-algorithms` | `RS256` | Algoritmo de firma admitido. |
| `management.endpoints.web.exposure.include` | `health` | Solo se expone el endpoint de health por HTTP. |
| `management.endpoint.health.show-details` | `never` | El health responde solo con el estado, sin detalles internos. |
| `spring.application.name` | `gateway` | Nombre de la aplicación. |
| `logging.level.root` | `INFO` | Nivel de log por defecto. |

Issuer, audience y algoritmo los validan los decodificadores que configura
[`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java).

## 5. Secretos en el despliegue

El archivo **`env.properties` NO se versiona**: está en
[`.gitignore`](../.gitignore) (junto con `.env` y `*.pem`). El flujo es:

1. Copiar la plantilla [`env.properties.example`](../env.properties.example) a
   `env.properties` en la raíz del repo y ajustar los valores a tu despliegue.
2. El [`docker-compose.yml`](../docker-compose.yml) lo monta de **solo lectura**
   en el contenedor:

   ```yaml
   volumes:
     - ./env.properties:/app/env.properties:ro
   ```

3. [`docker-entrypoint.sh`](../docker-entrypoint.sh) lo parsea al arrancar y
   exporta cada par como variable de entorno (ver sección 1). La ruta del
   archivo se puede reconfigurar con `GATEWAY_ENV_FILE`.

Formato del archivo: `CLAVE=valor`, una por línea, sin espacios alrededor del
`=`; las líneas que empiezan por `#` son comentarios.

> **Despliegue con Docker:** dentro de la red de compose los microservicios se
> resuelven por nombre de servicio, no por `localhost`. Usa por ejemplo
> `JWKS_URI=http://cuentas:8081/.well-known/jwks.json` y
> `CUENTAS_URI=http://cuentas:8081`.

Guía completa de despliegue, red compartida y solución de problemas en
[`docs/08-despliegue-docker.md`](08-despliegue-docker.md).
