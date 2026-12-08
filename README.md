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
├── config/       SecurityConfig, RequestIdFilterConfig, RutasBlancasProperties
├── filter/       RequestIdFilter, IdentityHeadersFilter, BlockInternalFilter
└── error/        ProblemErrorHandler
src/main/resources/application.yml   # rutas y lista blanca estricta
```

| Filtro | Orden | Qué hace |
|---|---|---|
| `RequestIdFilter` | `HIGHEST_PRECEDENCE` | Reusa o genera `X-Request-Id`; lo propaga y lo devuelve. |
| `BlockInternalFilter` | `HIGHEST_PRECEDENCE + 10` | Lista blanca estricta: 404 para todo lo que no esté en `gateway.whitelist.rutas`, `/internal/**` y `/actuator/**` (salvo health). |
| `IdentityHeadersFilter` | tras autorizar | Borra `X-Player-Id`, `X-Player-Roles` y `X-Internal-Token` del cliente e inyecta la identidad del JWT. |
