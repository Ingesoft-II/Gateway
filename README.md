# Gateway

API Gateway de *Killer Protocol* (plan P01): punto único de entrada del cliente.
Valida el JWT, inyecta la identidad como headers, enruta por lista blanca
(`contracts/01-CONTRATOS-COMUNES.md` §4), protege y traduce errores a
`application/problem+json`. **Sin lógica de negocio ni base de datos.**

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
src/main/resources/application.yml   # rutas, lista blanca estricta, CORS, límite de uso, resiliencia
```

| Filtro | Orden | Qué hace |
|---|---|---|
| `RequestIdFilter` | `HIGHEST_PRECEDENCE` | Reusa o genera `X-Request-Id`; lo propaga y lo devuelve. |
| `CorsWebFilter` | `HIGHEST_PRECEDENCE` | Responde el pre-vuelo `OPTIONS` antes que la lista blanca y la seguridad. |
| `BlockInternalFilter` | `HIGHEST_PRECEDENCE + 10` | Lista blanca estricta: 404 para todo lo que no esté en `gateway.whitelist.rutas`, `/internal/**` y `/actuator/**` (salvo health). |
| `TimeoutFilter` | `HIGHEST_PRECEDENCE + 20` | Corta la petición en `gateway.resiliencia.timeout` (5 s) y responde 504 problem+json. |
| `IdentityHeadersFilter` | tras autorizar | Borra `X-Player-Id`, `X-Player-Roles` y `X-Internal-Token` del cliente e inyecta la identidad del JWT. |
| `RateLimitFilter` | tras autorizar | Cubeta de tokens por clave: 120/min general y 10/min en `/api/v1/auth/**`; 429 con `Retry-After`. |

## Configuración por variable de entorno

| Variable | Uso | Valor por defecto |
|---|---|---|
| `JWKS_URI` | JWKS de Cuentas (validación del JWT) | `http://localhost:8081/.well-known/jwks.json` |
| `CORS_ORIGINS` | Orígenes permitidos (01 §4) | `http://localhost:5173` |
| `CUENTAS_URI`, `MATCHMAKING_URI`, `PROGRESO_URI`, `TIENDA_URI`, `MODERACION_URI` | Destinos del enrutado | puertos 8081–8085 |
| `GATEWAY_TIMEOUT` | Tiempo máximo de respuesta | `5s` |
| `RATE_LIMIT_*` | Límite de uso (general/auth/ventana) | 120 / 10 / 60 s |
| `SERVER_PORT` | Puerto del Gateway | `8079` |
