# Arquitectura — Gateway (Killer Protocol)

---

## 1. Contexto

El **Gateway** es el punto único de entrada del cliente (front, cliente de juego,
herramientas internas) hacia los microservicios de negocio de Killer Protocol.
No contiene lógica de dominio: se limita a **validar el JWT**, **proteger**
(ruta permitida, límite de solicitudes, CORS) e **inyectar la identidad del
jugador** como cabeceras para que los microservicios no tengan que repetir la
autenticación.

```mermaid
flowchart LR
    Cliente([Cliente<br/>web / juego])

    subgraph Plataforma[Plataforma Killer Protocol]
        GW["Gateway<br/>:8079<br/>(JWT + whitelist + rate limit)"]
        CTA["Cuentas<br/>:8081"]
        MM["Matchmaking<br/>:8082"]
        PRG["Progreso<br/>:8083"]
        TDA["Tienda<br/>:8084"]
        MOD["Moderación<br/>:8085"]
    end

    Cliente -->|HTTPS| GW
    GW -->|/api/v1/auth, /accounts, /social| CTA
    GW -->|/api/v1/matchmaking| MM
    GW -->|/api/v1/progress| PRG
    GW -->|/api/v1/shop| TDA
    GW -->|/api/v1/moderation| MOD
    CTA -.->|JWKS / .well-known/jwks.json| GW
```

**Cuentas** cumple dos roles: es el destino del tráfico de cuentas y también es
el emisor de la clave pública (**JWKS**) contra la cual el Gateway valida la
firma de los JWT. El endpoint por defecto es
`http://localhost:8081/.well-known/jwks.json`, configurable con `JWKS_URI`
(véase [`application.yml`](../src/main/resources/application.yml)).

### Topología de despliegue

En despliegue Docker el Gateway se une a la red externa `accounts-microservice_default`
para resolver `cuentas` por nombre, y publica el puerto `${GATEWAY_HOST_PORT:-8079}:8079`.

| Servicio | Puerto por defecto | Rol |
|---|---|---|
| Gateway | 8079 | Punto único de entrada |
| Cuentas | 8081 | Identidad, login, JWKS |
| Matchmaking | 8082 | Partidas |
| Progreso | 8083 | Progresión del jugador |
| Tienda | 8084 | Compras y catálogo |
| Moderación | 8085 | Denuncias y sanciones |

---

## 2. Decisiones de arquitectura

### 2.1 Spring WebFlux (reactivo) en lugar de Spring MVC

**Qué:** el Gateway se construye sobre el stack reactivo de WebFlux/Netty que
aporta [`spring-cloud-starter-gateway-server-webflux`](../pom.xml); el `pom.xml`
no declara `spring-boot-starter-webmvc` en ningún momento.

**Por qué:** un API Gateway es un componente I/O-bound que mantiene miles de
conexiones abiertas con destinos lentos. El modelo reactivo de Netty procesa
esas conexiones sin bloquear un hilo por petición, lo que reduce la huella de
memoria y evita los problemas de escalabilidad de los pools de hilos. Además,
Spring Cloud Gateway solo soporta el stack reactivo.

### 2.2 Gateway sin estado (stateless)

**Qué:** no hay base de datos, ni caché distribuida, ni sesión HTTP. El
[`pom.xml`](../pom.xml) no incluye starter JDBC, JPA ni Redis.

**Por qué:** la identidad viaja **firmada** dentro del JWT y se propaga hacia
abajo como cabeceras (`X-Player-Id`, `X-Player-Roles`). Al no depender de estado
local, el Gateway se puede escalar horizontalmente detrás de un balanceador sin
coordinación entre instancias, y cualquier instancia puede atender cualquier
petición. La única "memoria" es local y desechable: las cubetas de tokens del
rate limiting.

### 2.3 Sin lógica de negocio

**Qué:** el Gateway no consulta datos de juego, no valida reglas de dominio ni
transforma payloads. Su superficie funcional se reduce a: autenticar, aplicar
lista blanca, limitar solicitudes, inyectar identidad y reenviar.

**Por qué:** mantiene el contrato explícito de un gateway: *proteger y enrutar*.
Cada microservicio es dueño de su dominio y puede evolucionar sin tocar el Gateway
(basta con actualizar la whitelist y las rutas si se añade un prefijo nuevo).

### 2.4 Spring Cloud Gateway como motor de enrutado

**Qué:** el enrutado se declara en `application.yml` con **predicados**
(`Path`, `Method`) y **filtros** (`CircuitBreaker` con `fallbackUri: forward:/fallback`).

**Por qué:** declarar las rutas en configuración hace visible el contrato de
enrutado en un solo lugar y permite añadir rutas sin recompilar. El filtro
`CircuitBreaker` por ruta da aislamiento de fallos: si Cuentas cae, las rutas de
otro servicio siguen operativas.

### 2.5 Errores homogéneos con RFC 7807

**Qué:** toda respuesta de error del Gateway es `application/problem+json`,
generada exclusivamente por
[`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java).

**Por qué:** el cliente recibe un contrato único e interpretable en vez de
mensajes heterogéneos o stack traces; y se evita filtrar detalles internos.

---

## 3. Componentes internos

El código vive bajo el paquete `com.killerprotocol.gateway`
([`GatewayApplication.java`](../src/main/java/com/killerprotocol/gateway/GatewayApplication.java))
y se organiza en tres paquetes.

| Paquete | Responsabilidad | Clases principales |
|---|---|---|
| [`config/`](../src/main/java/com/killerprotocol/gateway/config) | Cableado de Spring Security WebFlux, CORS, properties tipadas y registro de filtros con orden explícito | [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java), [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java), [`RateLimitProperties`](../src/main/java/com/killerprotocol/gateway/config/RateLimitProperties.java), [`ResilienciaProperties`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaProperties.java), [`RutasBlancasProperties`](../src/main/java/com/killerprotocol/gateway/config/RutasBlancasProperties.java), [`RequestIdFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RequestIdFilterConfig.java), [`RateLimitFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RateLimitFilterConfig.java), [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java), [`ResilienciaConfig`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaConfig.java) |
| [`filter/`](../src/main/java/com/killerprotocol/gateway/filter) | `WebFilter` del pipeline de solicitudes y helpers de dominio (cubetas de tokens y coincidencia de rutas) | [`RequestIdFilter`](../src/main/java/com/killerprotocol/gateway/filter/RequestIdFilter.java), [`IdentityHeadersFilter`](../src/main/java/com/killerprotocol/gateway/filter/IdentityHeadersFilter.java), [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java), [`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java), [`TimeoutFilter`](../src/main/java/com/killerprotocol/gateway/filter/TimeoutFilter.java), [`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java), [`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java) |
| [`error/`](../src/main/java/com/killerprotocol/gateway/error) | Traducción de cualquier excepción a RFC 7807 y punto de aterrizaje del circuit breaker | [`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java), [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java) |

### 3.1 `config/`

- **[`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java):** define la
  `SecurityWebFilterChain`. Desactiva CSRF (innecesario en una API stateless sin
  cookies), integra la configuración CORS, marca las rutas públicas
  (`RUTAS_PUBLICAS`) y registra el `oauth2ResourceServer` con JWT. Construye el
  `ReactiveJwtDecoder` (Nimbus) contra el JWKS y le instala un validador
  combinado: validadores por defecto (firma/expiración) + issuer + audience.
  Además registra `IdentityHeadersFilter` y `RateLimitFilter` **después** de
  `AUTHORIZATION`, para que solo actúen sobre una petición ya autenticada.
- **[`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java):** normaliza los
  orígenes de `gateway.cors.origenes` (añade el esquema si falta y elimina
  duplicados) y expone un `CorsWebFilter` con orden `HIGHEST_PRECEDENCE` para
  responder los pre-vuelos `OPTIONS` antes que la lista blanca.
- **Properties tipadas:** [`RateLimitProperties`](../src/main/java/com/killerprotocol/gateway/config/RateLimitProperties.java),
  [`ResilienciaProperties`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaProperties.java) y
  [`RutasBlancasProperties`](../src/main/java/com/killerprotocol/gateway/config/RutasBlancasProperties.java) son `record` inmutables
  con `@ConfigurationProperties` y defaults defensivos en el constructor
  compacto.
- **Registro de filtros:** los filtros que necesitan propiedades inyectadas se
  declaran como `@Bean` con `@Order`
  ([`RequestIdFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RequestIdFilterConfig.java),
  [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java));
  [`RateLimitFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RateLimitFilterConfig.java) publica la instancia compartida de `CubetasTokens`.
- **[`ResilienciaConfig`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaConfig.java):** construye el
  `ReactiveResilience4JCircuitBreakerFactory` con la ventana deslizante, el umbral
  de fallos y la espera en estado abierto definidos en `gateway.resiliencia.*`.

### 3.2 `filter/`

Los filtros del pipeline se describen en orden en
[`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md). Los dos helpers no son
filtros:

- **[`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java):** mantiene dos
  `ConcurrentHashMap` de cubetas Bucket4j (una general y otra para rutas cerradas
  de autenticación) y las purga periódicamente o cuando se supera `max-claves`.
- **[`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java):** decide si una ruta
  cae bajo el límite estricto de autenticación y centraliza la normalización de
  rutas (minúsculas, sin `..`, sin parámetros `;`, sin segmentos vacíos) para que
  la whitelist no se pueda evadir.

### 3.3 `error/`

- **[`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java):** implementa
  `ErrorWebExceptionHandler` con orden `HIGHEST_PRECEDENCE`. Expone `escribir()`
  como única vía para responder errores y `resolveStatus()` para mapear
  excepciones a códigos HTTP.
- **[`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java):** mapea
  `/fallback` y lanza `ResponseStatusException(503)`, de modo que un circuito
  abierto o un destino caído devuelven `503 application/problem+json` en lugar de
  un error del framework.

---

## 4. Pipeline de solicitudes

El orden de ejecución está determinado por los `@Order` de los filtros de
aplicación y por el orden interno de Spring Security.

```mermaid
flowchart TD
    A[Cliente] --> B["RequestIdFilter<br/>HIGHEST_PRECEDENCE<br/>reusa o genera X-Request-Id"]
    B --> C["CorsWebFilter<br/>HIGHEST_PRECEDENCE<br/>resuelve CORS / pre-vuelos"]
    C --> D["BlockInternalFilter<br/>HIGHEST_PRECEDENCE + 10<br/>lista blanca estricta → 404"]
    D --> E["TimeoutFilter<br/>HIGHEST_PRECEDENCE + 20<br/>corta a 5 s → 504"]
    E --> F["Spring Security<br/>validación del JWT (RS256 / JWKS)"]
    F --> G["IdentityHeadersFilter<br/>tras AUTHORIZATION<br/>inyecta X-Player-Id y X-Player-Roles"]
    G --> H["RateLimitFilter<br/>tras AUTHORIZATION<br/>cubeta de tokens → 429"]
    H --> I["RouteGatewayFilter<br/>predicados Path/Method del YAML"]
    I --> J["CircuitBreaker de la ruta"]
    J --> K([Microservicio destino])
    J -.->|circuito abierto| L["FallbackController<br/>forward:/fallback → 503"]
```

Notas:

- `RequestIdFilter` y `CorsWebFilter` comparten el mismo orden
  (`HIGHEST_PRECEDENCE`): CORS resuelve los pre-vuelos, por lo que una petición
  `OPTIONS` no llega a la lista blanca ni a la autenticación.
- `BlockInternalFilter` se ejecuta **antes** que la seguridad para que una ruta
  fuera de la whitelist reciba `404` sin procesar el JWT.
- `IdentityHeadersFilter` y `RateLimitFilter` van tras `AUTHORIZATION`: la
  identidad se inyecta solo si existe un JWT válido y el límite se aplica por
  `player:<sub>` o, en su defecto, por `ip:<dirección>`.

El detalle de cada filtro (cabeceras que lee y escribe, errores que produce y
configuración que lo afecta) está en
[`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md). El modelo de seguridad
completo, en [`03-seguridad.md`](03-seguridad.md).

---

## 5. Dependencias clave

Extraídas del [`pom.xml`](../pom.xml) (Spring Boot 3.5.16, Spring Cloud 2025.0.3,
Java 21).

| Artifact | Versión | Para qué se usa |
|---|---|---|
| `spring-cloud-starter-gateway-server-webflux` | gestionada por Spring Cloud 2025.0.3 | Motor de enrutado reactivo (predicados, filtros, circuit breaker) sobre Netty |
| `spring-boot-starter-oauth2-resource-server` | gestionada por Spring Boot 3.5.16 | Validación del JWT como recurso OAuth2 y construcción de la cadena de seguridad |
| `spring-security-oauth2-jose` | gestionada por Spring Boot 3.5.16 | Decodificación del JWKS y verificación de la firma RS256 con Nimbus |
| `com.bucket4j:bucket4j-core` | 8.10.1 | Cubetas de tokens del rate limiting, en memoria y por clave |
| `spring-cloud-starter-circuitbreaker-reactor-resilience4j` | gestionada por Spring Cloud 2025.0.3 | Circuit breaker reactivo por ruta y `fallbackUri` |
| `spring-boot-starter-actuator` | gestionada por Spring Boot 3.5.16 | Endpoint `/actuator/health`, usado por el `HEALTHCHECK` del contenedor |
| `spring-boot-starter-test` | gestionada (test) | JUnit 5, AssertJ y WebTestClient para los tests del pipeline |
| `spring-security-test` | gestionada (test) | Soporte de prueba para el contexto de seguridad |
| `com.squareup.okhttp3:mockwebserver` | 4.12.0 (test) | Servidor HTTP falso para simular destinos lentos o caídos |

---

## 6. Referencias cruzadas

| Documento | Contenido |
|---|---|
| [`02-filtros-y-pipeline.md`](02-filtros-y-pipeline.md) | Cada filtro en su orden real de ejecución |
| [`03-seguridad.md`](03-seguridad.md) | JWT, rutas públicas, identidad, rate limiting y CORS |
| [`04-rutas-y-endpoints.md`](04-rutas-y-endpoints.md) | Tabla de rutas, destinos y cómo añadir una nueva |
| [`05-errores-problem-json.md`](05-errores-problem-json.md) | Catálogo de errores y mapeo de excepciones |
| [`06-flujos.md`](06-flujos.md) | Secuencias de éxito y de degradación |
| [`07-configuracion.md`](07-configuracion.md) | Variables de entorno y properties `gateway.*` |
| [`08-despliegue-docker.md`](08-despliegue-docker.md) | Imagen, compose y red compartida con Cuentas |
