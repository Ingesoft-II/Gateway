# Gateway

API Gateway de *Killer Protocol*: punto único de entrada del cliente.
Valida el JWT, inyecta la identidad como headers, enruta por lista blanca, protege y traduce errores a `application/problem+json`. **Sin lógica de negocio ni base de datos.**

- Puerto: **8079**
- Paquete: `com.killerprotocol.gateway`
- Stack: Spring Boot 3.5.x + Spring Cloud Gateway (WebFlux)

## Requisitos

- Java 21+ (el `pom` compila con `release 21`)
- Maven 3.9+ o el wrapper incluido (`mvnw` / `mvnw.cmd`)

## Cómo ejecutar y probar

```bash
./mvnw clean verify                          
./mvnw spring-boot:run                       # arranca en http://localhost:8079
curl http://localhost:8079/actuator/health
```

## Estructura

```
src/main/java/com/killerprotocol/gateway/
├── GatewayApplication.java
├── config/       SecurityConfig, CorsConfig, RateLimitProperties, ResilienciaConfig,
│                 RutasBlancasProperties, RequestIdFilterConfig, RateLimitFilterConfig,
│                 TimeoutFilterConfig
├── filter/       RequestIdFilter, IdentityHeadersFilter, BlockInternalFilter,
│                 RateLimitFilter, TimeoutFilter, CubetasTokens, LimiteRutas
└── error/        ProblemErrorHandler, FallbackController
src/main/resources/application.yml
```

| Filtro | Orden | Qué hace |
|---|---|---|
| `RequestIdFilter` | `HIGHEST_PRECEDENCE` | Reusa o genera `X-Request-Id`; lo propaga y lo devuelve. |
| `CorsWebFilter` | `HIGHEST_PRECEDENCE` | Responde el pre-vuelo `OPTIONS` antes que la lista blanca y la seguridad. |
| `BlockInternalFilter` | `HIGHEST_PRECEDENCE + 10` | Lista blanca estricta: 404 para todo lo que no esté en `gateway.whitelist.rutas`, `/internal/**` y `/actuator/**` (salvo health). |
| `TimeoutFilter` | `HIGHEST_PRECEDENCE + 20` | Corta la petición en `gateway.resiliencia.timeout` (5 s) y responde 504 problem+json. |
| `IdentityHeadersFilter` | tras autorizar | Borra `X-Player-Id`, `X-Player-Roles` y `X-Internal-Token` del cliente e inyecta la identidad del JWT. |
| `RateLimitFilter` | tras autorizar | Cubeta de tokens por clave: 120/min general y 10/min en `/api/v1/auth/**`; 429 con `Retry-After`. |

## Docker

La imagen sigue la plantilla de servicios de `Platform`: etapa de build
con `eclipse-temurin:21-jdk`, etapa final con `eclipse-temurin:21-jre`,
usuario no root y `HEALTHCHECK` contra `/actuator/health`.

### Despliegue con docker compose (recomendado)

El despliegue usa un archivo de **secretos** `env.properties` que [`docker-entrypoint.sh`](docker-entrypoint.sh)
exporta como variables de entorno al arrancar, igual que el microservicio de
Cuentas.

```bash
# 1. Crea la plantilla de secretos a partir del ejemplo y ajústala.
copy env.properties.example env.properties    # Windows
# cp env.properties.example env.properties     # Linux/macOS

# 2. Crea la red compartida con Cuentas (solo la primera vez).
docker network create accounts-microservice_default

# 3. Construye y levanta.
docker compose up -d --build

# 4. Verifica.
curl http://localhost:8080/actuator/health      # {"status":"UP"}
```

El compose une el contenedor a la red `accounts-microservice_default` para
resolver `cuentas` por nombre; las variables van en `env.properties`
(`JWKS_URI`, `CUENTAS_URI`, `CORS_ORIGINS`, `RATE_LIMIT_*`, etc.).

La imagen se publica en `ghcr.io/ingesoft-ii/gateway` con el flujo
[`.github/workflows/docker.yml`](.github/workflows/docker.yml) (push a `main`
→ `latest` + `sha-<corto>`; etiquetas `v*` → versión).

## Configuración por variable de entorno

| Variable | Uso | Valor por defecto |
|---|---|---|
| `JWKS_URI` | JWKS de Cuentas (validación del JWT) | `http://localhost:8081/.well-known/jwks.json` |
| `CORS_ORIGINS` | Orígenes permitidos | `http://localhost:5173` |
| `CUENTAS_URI`, `MATCHMAKING_URI`, `PROGRESO_URI`, `TIENDA_URI`, `MODERACION_URI` | Destinos del enrutado | puertos 8081–8085 |
| `GATEWAY_TIMEOUT` | Tiempo máximo de respuesta | `5s` |
| `RATE_LIMIT_*` | Límite de uso (general/auth/ventana) | 120 / 10 / 60 s |
| `SERVER_PORT` | Puerto del Gateway | `8079` |

## CI: pruebas automáticas en cada PR

El flujo [`.github/workflows/tests.yml`](.github/workflows/tests.yml) corre en
cada pull request hacia `main` (y también en push a `main` y a mano con
`workflow_dispatch`):

| Job | Qué hace |
|---|---|
| `test` | `./mvnw verify` sobre la suite JUnit; sube los reportes de Surefire como artefacto y publica el resumen en el check del PR. |
| `smoke-test` | Empaqueta el JAR y arranca el Gateway real contra un JWKS efímero ([`JwksMockServer`](src/test/java/com/killerprotocol/gateway/support/JwksMockServer.java), lanzado por [`SmokeTestMain`](src/test/java/com/killerprotocol/gateway/support/SmokeTestMain.java)). Comprueba `/actuator/health` (200), la lista blanca (404 en `/api/v1/players/1`, `/internal/admin`, `/actuator/env`) y que se devuelva `X-Request-Id`. |
| `resultado` | Puerta agregada: úsala como *required check* en las branch protection rules de `main`. |

No hace falta ningún secreto ni servicio externo: las claves RSA y los JWKS se
generan en memoria. Para correr lo mismo en local:

```bash
./mvnw verify                                     # suite completa
./mvnw -DskipTests package                        # genera el JAR
./mvnw -DskipTests dependency:build-classpath -Dmdep.outputFile=target/cp.txt -Dmdep.includeScope=test
java -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
     com.killerprotocol.gateway.support.SmokeTestMain target/gateway-0.0.1-SNAPSHOT.jar 8179
```
