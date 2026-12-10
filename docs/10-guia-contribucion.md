# Guía de contribución — Gateway

Cómo extender el Gateway (API Gateway de *Killer Protocol*) sin romper su contrato:
**validar, proteger y enrutar**, sin lógica de negocio ni base de datos.

El código fuente es la fuente de verdad: cada convención de este documento enlaza
a la clase que la ejemplifica.

## 1. Flujo de trabajo

1. **Rama feature** a partir de `main` (`feat/...`, `fix/...`, `docs/...`).
2. **Commits** pequeños y descriptivos; cada uno deja el proyecto compilando.
3. **Pull Request** contra `main`. El workflow
   [`.github/workflows/tests.yml`](../.github/workflows/tests.yml) se dispara con
   `pull_request` a `main` y ejecuta tres jobs:

   | Job | Nombre en el workflow | Qué hace |
   |---|---|---|
   | `test` | `Tests (JUnit / Maven)` | `./mvnw -B -ntp verify`, sube los reportes Surefire y publica el resumen en el check del PR. |
   | `smoke-test` | `Smoke test (JAR empaquetado)` | Empaqueta el JAR real, lo arranca contra un JWKS efímero en memoria y comprueba `/actuator/health`, la lista blanca (404) y `X-Request-Id`. Depende de `test`. |
   | `resultado` | `Resultado del pipeline` | Puerta agregada (`needs: [test, smoke-test]`, `if: always()`). |

   Marca **`resultado`** como *required check* en las branch protection rules de
   `main`: es el único job que resume el estado de todo el pipeline y
   `concurrency` cancela la ejecución anterior cuando el PR se actualiza.
4. **Antes de pedir review**, ejecuta en local lo mismo que ejecutará el CI:

   ```bash
   ./mvnw verify
   ```

5. **Merge a `main`.** El workflow
   [`.github/workflows/docker.yml`](../.github/workflows/docker.yml) se dispara
   con `push` a `main` (y con tags `v*`), lee la versión del `pom.xml` y publica
   la imagen en GHCR. **Esa versión del pom es la que consume
   [`docker-compose.yml`](../docker-compose.yml)** a través de su etiqueta
   `0.0.1-SNAPSHOT` por defecto: si subes la versión en el pom, el compose la
   necesita actualizada. Detalle en
   [docs/08-despliegue-docker.md](08-despliegue-docker.md).

## 2. Receta: añadir una ruta

**No se duplica aquí.** El checklist completo, paso a paso, está en
[docs/04-rutas-y-endpoints.md → «4. Cómo añadir una ruta nueva»](04-rutas-y-endpoints.md#4-cómo-añadir-una-ruta-nueva).

Lo que hay que retener es que casi siempre tocas **tres puntos de configuración
independientes**:

| Archivo | Qué se añade | Si se olvida |
|---|---|---|
| [`application.yml`](../src/main/resources/application.yml) | El predicado `Path` en la ruta del Gateway (con su `CircuitBreaker`) **y** el patrón en `gateway.whitelist.rutas`. | `404` de `BlockInternalFilter`. |
| [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) | La ruta en `RUTAS_PUBLICAS`, **solo si no requiere JWT**. | `401` en una ruta que debía ser pública. |
| Tests en [`src/test/java/.../gateway/`](../src/test/java/com/killerprotocol/gateway/) | [`RutasBlancasTest`](../src/test/java/com/killerprotocol/gateway/RutasBlancasTest.java) para rutas permitidas, [`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java) para bloqueadas. | El contrato queda sin verificar. |

El fallo más silencioso es el tercero: una ruta sin entrar en
`gateway.rate-limit.rutas-cerradas` funciona, pero con el límite general (120/min)
en lugar del estricto (10/min).

## 3. Receta: añadir un filtro

### 3.1 Los tres mecanismos de registro

El proyecto usa **exactamente tres**. Elige según lo que necesite el filtro:

| Mecanismo | Cuándo usarlo | Ejemplo real |
|---|---|---|
| `@Component` + `@Order` en la propia clase | Filtro de aplicación global que Spring crea por escaneo, con sus dependencias inyectadas por constructor. | [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java) — `@Component`, `@Order(HIGHEST_PRECEDENCE + 10)`, recibe `RutasBlancasProperties` en el constructor. |
| `@Bean` + `@Order` en una clase `*FilterConfig` | Cuando quieres registro y orden explícitos en un único punto, o el filtro no está anotado. La `*FilterConfig` activa las properties con `@EnableConfigurationProperties`. | [`RequestIdFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/RequestIdFilterConfig.java) — `@Order(HIGHEST_PRECEDENCE)`; [`TimeoutFilterConfig`](../src/main/java/com/killerprotocol/gateway/config/TimeoutFilterConfig.java) — `@Order(HIGHEST_PRECEDENCE + 20)`, recibe `ResilienciaProperties`. |
| `addFilterAfter` / `addFilterBefore` en la `SecurityWebFilterChain` de `SecurityConfig` | El filtro depende de la **autenticación** ya resuelta (necesita el `SecurityContext`). | [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) registra `IdentityHeadersFilter` y `RateLimitFilter` con `addFilterAfter(..., SecurityWebFiltersOrder.AUTHORIZATION)`. |

Los filtros construidos a mano en `SecurityConfig` (`RateLimitFilter`,
`IdentityHeadersFilter`) **no** llevan `@Component`: se instancian con `new`
dentro del método `@Bean`, porque reciben dependencias que ya están resueltas en
ese punto del ciclo de vida.

### 3.2 Cómo elegir el orden

Orden actual del pipeline (detalle en
[docs/02-filtros-y-pipeline.md](02-filtros-y-pipeline.md)):

| Orden | Filtro | Por qué ahí |
|---|---|---|
| `HIGHEST_PRECEDENCE` | [`RequestIdFilter`](../src/main/java/com/killerprotocol/gateway/filter/RequestIdFilter.java) y `CorsWebFilter` ([`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java)) | Lo antes posible: todo lo posterior debe poder trazar y resolver CORS. |
| `HIGHEST_PRECEDENCE + 10` | `BlockInternalFilter` | La whitelist antes de la seguridad: un `404` sin procesar JWT ni gastar validación. |
| `HIGHEST_PRECEDENCE + 20` | `TimeoutFilter` | El cronómetro arranca antes de la autenticación. |
| tras `AUTHORIZATION` | `IdentityHeadersFilter`, `RateLimitFilter` | Necesitan la identidad ya validada para leer el JWT. |

Regla práctica: **CORS y `X-Request-Id` primero; whitelist antes de seguridad;
identidad y rate limit después de autorizar.** Si tu filtro nuevo solo tiene
sentido con un usuario autenticado, va en el tercer mecanismo; si debe rechazar
peticiones que ni siquiera deben leer el JWT, va por encima de la cadena de
seguridad.

### 3.3 Qué test escribir

- **Integración (siempre):** comportamiento HTTP con `WebTestClient` sobre el
  contexto Spring. Plantilla:
  [`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java)
  (`@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@AutoConfigureWebTestClient`),
  que verifica código de estado, `Content-Type` y campos del body.
- **Unitario puro (si hay lógica aislable):** si el filtro delega en una clase de
  soporte con reglas propias, prueba esa clase sin levantar Spring. Plantillas:
  [`CubetasTokensUnitTest`](../src/test/java/com/killerprotocol/gateway/filter/CubetasTokensUnitTest.java)
  y [`BlockInternalFilterUnitTest`](../src/test/java/com/killerprotocol/gateway/filter/BlockInternalFilterUnitTest.java)
  (esta última usa `MockServerWebExchange` para invocar el filtro directamente).
- Los tests de integración no dependen de secretos ni de servicios externos: el
  JWKS lo sirve [`JwksMockServer`](../src/test/java/com/killerprotocol/gateway/support/JwksMockServer.java)
  con claves RSA generadas en memoria.

## 4. Convenciones del código

| Convención | Ejemplo real |
|---|---|
| Clases de **dominio y lógica** en español; **configuración e infraestructura** en inglés. | [`CubetasTokens`](../src/main/java/com/killerprotocol/gateway/filter/CubetasTokens.java), [`LimiteRutas`](../src/main/java/com/killerprotocol/gateway/filter/LimiteRutas.java), [`BlockInternalFilter`](../src/main/java/com/killerprotocol/gateway/filter/BlockInternalFilter.java) frente a [`SecurityConfig`](../src/main/java/com/killerprotocol/gateway/config/SecurityConfig.java) y [`CorsConfig`](../src/main/java/com/killerprotocol/gateway/config/CorsConfig.java). |
| **Properties como `record`** inmutable con `@ConfigurationProperties` y defaults defensivos en el constructor compacto. | [`RateLimitProperties`](../src/main/java/com/killerprotocol/gateway/config/RateLimitProperties.java), [`ResilienciaProperties`](../src/main/java/com/killerprotocol/gateway/config/ResilienciaProperties.java), [`RutasBlancasProperties`](../src/main/java/com/killerprotocol/gateway/config/RutasBlancasProperties.java). |
| **Errores SIEMPRE** vía `ProblemErrorHandler.escribir()` / `problemDetail()`; ninguna respuesta de error ad-hoc. | [`ProblemErrorHandler`](../src/main/java/com/killerprotocol/gateway/error/ProblemErrorHandler.java); se usa desde `BlockInternalFilter`, `RateLimitFilter`, `TimeoutFilter` y `SecurityConfig`. |
| **Normalizar la ruta antes de compararla**, para evitar bypass con `..`, `;param`, mayúsculas o dobles barras. | `BlockInternalFilter.normalizarRuta()` y `LimiteRutas.normalizarRuta()`: minúsculas, `..` → `null` (ruta bloqueada), strip de `;`, colapso de segmentos vacíos y `.`. |
| **Filtros idempotentes** respecto a la re-ejecución: marcar con un atributo en el exchange. | `ATRIBUTO_APLICADO` en [`RateLimitFilter`](../src/main/java/com/killerprotocol/gateway/filter/RateLimitFilter.java): si ya está en los atributos, no consume otra cubeta. |
| **Inmutabilidad**: `List.copyOf` al construir colecciones; sin setters. | Constructor compacto de `RateLimitProperties` y `RutasBlancasProperties`; `normalizarPatrones()` de `BlockInternalFilter`. |
| Nombres de test = comportamiento verificado, en español y en frases completas. | `laRutaDeAuthEsCerradaYElRestoNo`, `bloqueaTravesiaDeDirectoriosYSegmentoActual`. |

El patrón de properties, por si hay que añadir una nueva:

```java
@ConfigurationProperties(prefix = "gateway.ejemplo")
public record EjemploProperties(int limite, Duration ventana) {

    public EjemploProperties {
        ventana = ventana == null ? Duration.ofMinutes(1) : ventana;
    }
}
```

Se activa con `@EnableConfigurationProperties(EjemploProperties.class)` en la
clase `@Configuration` que lo consume (así lo hacen `SecurityConfig` y
`TimeoutFilterConfig`), nunca escaneando el paquete entero.

## 5. Qué NO hacer

- **No añadir lógica de negocio ni base de datos.** El contrato del Gateway es
  validar, proteger y enrutar ([README](../README.md)). Cada microservicio es
  dueño de su dominio.
- **No crear rutas fuera de `gateway.whitelist.rutas`.** Recibirán `404`. Si el
  `404` es intencional, declárala en `gateway.whitelist.bloqueadas` y documenta
  el motivo en
  [docs/04-rutas-y-endpoints.md](04-rutas-y-endpoints.md) en el mismo PR.
- **No confiar en headers del cliente.** `X-Player-Id`, `X-Player-Roles` y
  `X-Internal-Token` llegan falsificados si el cliente los manda:
  [`IdentityHeadersFilter`](../src/main/java/com/killerprotocol/gateway/filter/IdentityHeadersFilter.java)
  los elimina siempre y los inyecta desde el JWT. Los microservicios confían en
  ellos precisamente porque el Gateway los sobreescribe en cada petición.
- **No deserializar ni interpretar el JWT más allá de lo que ya hace Spring
  Security.** La validación de firma, expiración, issuer y audience vive en el
  `jwtDecoder()` de `SecurityConfig`; el resto del código solo lee el
  `JwtAuthenticationToken` del contexto.
- **No deshabilitar la lista blanca ni el rate limit «para probar».** Ni poner
  `RATE_LIMIT_ENABLED=false` en un commit, ni vaciar `gateway.whitelist.rutas`
  (con lista vacía se bloquea todo: lo advierte el `log.warn` del constructor de
  `BlockInternalFilter`).
- **No filtrar stack traces ni el error real del destino.** Todo error sale por
  `application/problem+json`; el destino caído se traduce a `503` vía
  [`FallbackController`](../src/main/java/com/killerprotocol/gateway/error/FallbackController.java).
  Contrato completo en
  [docs/05-errores-problem-json.md](05-errores-problem-json.md).

## 6. Checklist del PR

- [ ] `./mvnw verify` en verde (o CI verde en el PR, con `resultado` como único
      estado a mirar).
- [ ] Tests nuevos para el comportamiento añadido: integración con
      `WebTestClient` y unitario puro si hay lógica aislable.
- [ ] Documentación actualizada en el **mismo PR**:
      rutas → [docs/04](04-rutas-y-endpoints.md), filtros y orden del pipeline →
      [docs/02](02-filtros-y-pipeline.md), configuración y variables →
      [docs/07](07-configuracion.md), flujos → [docs/06](06-flujos.md), errores →
      [docs/05](05-errores-problem-json.md).
- [ ] Sin secretos en el diff. [`env.properties`](../env.properties.example) no
      se versiona (está en [`.gitignore`](../.gitignore)) y la plantilla es
      `env.properties.example`.
- [ ] Si se añade una variable de entorno, documentarla en
      [`env.properties.example`](../env.properties.example) **y** en
      [docs/07-configuracion.md](07-configuracion.md).
- [ ] Las respuestas de error nuevas mantienen el `Content-Type`
      `application/problem+json`.
