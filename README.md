# Gateway

API Gateway de *Killer Protocol*: punto único de entrada del cliente. Valida el JWT (RS256 contra el JWKS de Cuentas), inyecta la identidad como headers, enruta por lista blanca y traduce los errores a `application/problem+json`. **Sin lógica de negocio ni base de datos.**

## Stack

- Spring Boot 3.5.x + Spring Cloud Gateway (WebFlux)
- Java 21 · paquete `com.killerprotocol.gateway`
- Bucket4j (cubetas de tokens) y Resilience4j (circuit breaker)
- Puerto **8079**

## Requisitos

- Java 21+ (el `pom` compila con `release 21`)
- Maven 3.9+ o el wrapper incluido (`mvnw` / `mvnw.cmd`)

## Cómo ejecutar

```bash
./mvnw spring-boot:run                       # arranca en http://localhost:8079
curl http://localhost:8079/actuator/health   # {"status":"UP"}
```

## Características

- Validación JWT RS256 contra el JWKS de Cuentas (issuer `killer-cuentas`, audience `killer-api`).
- Inyección de identidad: `X-Player-Id` y `X-Player-Roles` desde el JWT; los headers del cliente se eliminan.
- Lista blanca estricta: toda ruta no declarada recibe 404 (no 403).
- Rate limiting con cubetas de tokens: 120/min general y 10/min en `/api/v1/auth/**`.
- Timeout de 5 s por petición y circuit breaker por destino con `forward:/fallback`.
- Errores `application/problem+json` (RFC 7807) en todos los fallos.

## Documentación

| Documento | Qué contiene |
|---|---|
| [docs/01-arquitectura.md](docs/01-arquitectura.md) | Topología, decisiones de arquitectura y componentes internos. |
| [docs/02-filtros-y-pipeline.md](docs/02-filtros-y-pipeline.md) | Cada filtro del pipeline en su orden real de ejecución. |
| [docs/03-seguridad.md](docs/03-seguridad.md) | Autenticación JWT, rutas públicas, identidad, rate limit y CORS. |
| [docs/04-rutas-y-endpoints.md](docs/04-rutas-y-endpoints.md) | Tabla de rutas, destinos y cómo añadir una ruta nueva. |
| [docs/05-errores-problem-json.md](docs/05-errores-problem-json.md) | Contrato RFC 7807 y catálogo de errores con ejemplos. |
| [docs/06-flujos.md](docs/06-flujos.md) | Secuencias de los flujos principales y de los errores. |
| [docs/07-configuracion.md](docs/07-configuracion.md) | Variables de entorno y properties `gateway.*`. |
| [docs/08-despliegue-docker.md](docs/08-despliegue-docker.md) | Imagen, compose, secretos y publicación por CI. |
| [docs/09-pruebas-y-ci.md](docs/09-pruebas-y-ci.md) | Estrategia de pruebas y pipelines de CI. |
| [docs/10-guia-contribucion.md](docs/10-guia-contribucion.md) | Cómo extender el Gateway sin romper el contrato. |

## Despliegue rápido

```bash
copy env.properties.example env.properties     # Windows (Linux/macOS: cp)
docker network create accounts-microservice_default
docker compose pull && docker compose up -d
```

Guía completa en [docs/08-despliegue-docker.md](docs/08-despliegue-docker.md).
