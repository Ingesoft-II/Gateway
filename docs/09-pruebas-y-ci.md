# Pruebas y CI — Gateway

| Campo | Valor |
|---|---|
| **Alcance** | Suite de pruebas y pipelines de CI del Gateway |
| **Documentos relacionados** | [02-filtros-y-pipeline.md](02-filtros-y-pipeline.md), [03-seguridad.md](03-seguridad.md), [05-errores-problem-json.md](05-errores-problem-json.md) |

## 1. Estrategia

Dos niveles de pruebas, **sin secretos y sin servicios externos**:

1. **Pruebas automatizadas** (JUnit 5 + `@SpringBootTest` + `WebTestClient`):
   levantan el contexto de Spring con servidor real en puerto aleatorio
   (`RANDOM_PORT`) y sustituyen los microservicios y el JWKS por
   `MockWebServer` (OkHttp). Los endpoints destination y el JWKS se redirigen
   con `@DynamicPropertySource` a los mocks. Verifican filtros, seguridad,
   whitelist, rate limiting y resiliencia.
2. **Smoke test de extremo a extremo**: empaqueta el JAR real
   (`mvnw -DskipTests package`) y lo arranca como proceso independiente
   (`java -jar`) contra un JWKS efímero en memoria.
   [`JwksMockServer`](../src/test/java/com/killerprotocol/gateway/support/JwksMockServer.java)
   genera una clave RSA efímera con [`MockJwt`](../src/test/java/com/killerprotocol/gateway/support/MockJwt.java)
   y sirve `/.well-known/jwks.json` en `127.0.0.1` con un puerto aleatorio.
   [`SmokeTestMain`](../src/test/java/com/killerprotocol/gateway/support/SmokeTestMain.java)
   lanza el Gateway, espera a `/actuator/health` y lo deja corriendo.

Las clases de apoyo (`support/`) no contienen aserciones: son utilidades
para generar claves y JWTs de prueba.

## 2. Inventario de pruebas

### 2.1 Tests de integración (contexto Spring)

| Clase | Tipo | Qué verifica | Feature que cubre |
|---|---|---|---|
| [`ActuatorHealthTest`](../src/test/java/com/killerprotocol/gateway/ActuatorHealthTest.java) | Integración (`RANDOM_PORT` + `WebTestClient`) | `/actuator/health` responde `200` con JSON y `status: UP`. | Health endpoint. |
| [`BlockInternalFilterTest`](../src/test/java/com/killerprotocol/gateway/BlockInternalFilterTest.java) | Integración (`RANDOM_PORT`, mocks de progreso y cuentas) | 404 en `/internal/**`, `/actuator/**` (excepto `/health`), rutas fuera de whitelist; `X-Request-Id` presente en el 404; rutas listadas llegan al destino; las variantes de URL que Reactor Netty rechaza (`;param`, `..`, `.`) responden `400` y **no** alcanzan al destino, mientras mayúsculas, `//` y query no sortean la whitelist. | `BlockInternalFilter`, whitelist estricta. |
| [`CorsTest`](../src/test/java/com/killerprotocol/gateway/CorsTest.java) | Integración (`RANDOM_PORT`, `WebTestClient.bindToServer`) | Preflight `OPTIONS` desde origen permitido responde con `Allow-Origin`; origen no permitido no devuelve `Allow-Origin`; `X-Request-Id` expuesto; `OPTIONS` en métodos permitidos; token con audiencia o issuer incorrectos responde `401`. | CORS, validación JWT. |
| [`IdentidadHeadersTest`](../src/test/java/com/killerprotocol/gateway/IdentidadHeadersTest.java) | Integración (`RANDOM_PORT`, mocks de progreso y cuentas) | Identidad falsificada por el cliente es sobrescrita con la del JWT; `X-Player-Roles` y `X-Internal-Token` del cliente se eliminan; rutas públicas pasan sin JWT y sin headers de identidad; `X-Request-Id` se respeta, se genera o se rechaza si es inválido. | `IdentityHeadersFilter`, `RequestIdFilter`. |
| [`LimiteUsoTest`](../src/test/java/com/killerprotocol/gateway/LimiteUsoTest.java) | Integración (`RANDOM_PORT`, `DirtiesContext`) | La 11ª llamada de auth en 1 min responde `429` con `Retry-After`; la cubeta es por jugador (no por header del cliente); distintas claves no se afectan entre sí; la cubeta de auth no comparte con la general. | `RateLimitFilter`, `CubetasTokens`. |
| [`ResilienciaTest`](../src/test/java/com/killerprotocol/gateway/ResilienciaTest.java) | Integración (`RANDOM_PORT`, `DirtiesContext`) | Destino lento (2 s con timeout de 2 s configurado) responde `504`; destino caído (mock apagado) responde `503` tras abrir el circuit breaker. | `TimeoutFilter`, circuit breaker. |
| [`RutasBlancasTest`](../src/test/java/com/killerprotocol/gateway/RutasBlancasTest.java) | Integración (contexto, sin servidor) | Las rutas declaradas en el `application.yml` están definidas (auth, accounts, social, matchmaking, progress, shop, moderation) y no hay rutas bajo `/internal` o `/actuator`. | Definición de rutas del Gateway. |
| [`RutasNoListadasTest`](../src/test/java/com/killerprotocol/gateway/RutasNoListadasTest.java) | Integración (`RANDOM_PORT` + `WebTestClient`) | Ruta desconocida, ruta interna y `/actuator/env` (distinto de health) responden `404` con `problem+json`. | Lista blanca estricta. |
| [`SeguridadJwtTest`](../src/test/java/com/killerprotocol/gateway/SeguridadJwtTest.java) | Integración (`RANDOM_PORT`, mock de cuentas) | Sin token o token inválido en ruta protegida responde `401` sin `WWW-Authenticate`; token firmado con clave ajena responde `401`; token válido pasa; `/api/v1/auth/google` y `/actuator/health` son públicos. | Spring Security OAuth2 Resource Server. |

### 2.2 Tests unitarios puros

| Clase | Qué verifica | Feature que cubre |
|---|---|---|
| [`BlockInternalFilterUnitTest`](../src/test/java/com/killerprotocol/gateway/filter/BlockInternalFilterUnitTest.java) | Lógica del filtro sin servidor: bloquea rutas internas, `/actuator` salvo health y todo lo no listado; deja pasar rutas listadas; normaliza URL antes de comparar; la travesía de directorios y `.` se bloquean; el límite de segmento evita prefijos cruzados; lista blanca vacía bloquea todo; la respuesta de bloqueo es `404 problem+json`. | `BlockInternalFilter` (aislado). |
| [`CubetasTokensUnitTest`](../src/test/java/com/killerprotocol/gateway/filter/CubetasTokensUnitTest.java) | Lógica de cubetas sin servidor: `LimiteRutas` identifica rutas cerradas (`/api/v1/auth/**`) y normaliza; la cubeta auth permite 10 y sepulta la 11ª; cada IP/jugador tiene su cubeta; las cubetas auth y general son independientes; `maxClaves` limita el crecimiento. | `CubetasTokens`, `LimiteRutas`. |

## 3. Correr las pruebas en local

### Suite completa

```bash
./mvnw verify
```

Ejecuta compilación, tests unitarios e integración con Surefire.

### Smoke test manual

El smoke test no corre con `verify`; se ejecuta manualmente después de
empaqueta el JAR:

```bash
# 1. Empaquetar la aplicación (sin tests)
./mvnw -DskipTests package

# 2. Generar el classpath de dependencias (scope test)
./mvnw -DskipTests dependency:build-classpath -Dmdep.outputFile=target/cp.txt -Dmdep.includeScope=test

# 3. Levantar el JWKS mock y el Gateway empaquetado
java -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
  com.killerprotocol.gateway.support.SmokeTestMain \
  target/gateway-0.0.1-SNAPSHOT.jar \
  8179
```

El puerto `8179` debe estar libre. `SmokeTestMain` genera una clave RSA,
arranca el JWKS mock en un puerto aleatorio, lanza el Gateway con
`JWKS_URI` apuntando al mock y espera a `/actuator/health` (hasta 60
intentos con pausa de 2 s). Si el Gateway no responde, el proceso termina
con código 1.

Para detenerlo, `Ctrl+C` en la terminal donde corre `SmokeTestMain`
(el shutdown hook mata al proceso del Gateway).

## 4. CI de pruebas (`.github/workflows/tests.yml`)

### Disparadores

- `pull_request` a la rama `main`
- `push` a la rama `main`
- `workflow_dispatch` (ejecución manual)

### Jobs

| Job | Nombre en GitHub | Qué hace |
|---|---|---|
| `test` | Tests (JUnit / Maven) | Ejecuta `./mvnw -B -ntp verify` con JDK 21 (Temurin), sube los reportes de Surefire como artefacto (`reportes-de-pruebas`) y publica un resumen con `dorny/test-reporter` en el check del PR. |
| `smoke-test` | Smoke test (JAR empaquetado) | Depende de `test`. Compila clases de apoyo (`test-compile -DskipTests`), empaqueta el JAR, genera el classpath, lanza `SmokeTestMain` en segundo plano con el puerto `8179`, espera a `/actuator/health` y verifica: `404` en `/api/v1/players/1`, `/internal/admin`, `/actuator/env`, `/api/v1/desconocida`, y presencia del header `X-Request-Id`. Si algo falla, sube `arranque.log` y `headers.txt` como artefacto. |
| `resultado` | Resultado del pipeline | Depende de `test` y `smoke-test` con `if: always()`. Evalúa el estado de ambos jobs; si alguno falló, el job falla. Sirve como **required check** único en las branch protection rules de `main`. |

### Marcar `resultado` como required check

1. Ve a **Settings → Branches → Branch protection rules** de la rama `main`.
2. En **Require status checks to pass before merging**, activa la opción.
3. En el buscador de checks, escribe `resultado` y selecciónalo
   (aparece como **Resultado del pipeline**).
4. Guarda la regla. A partir de ahora, ningún PR a `main` se puede mergear
   si el job `resultado` no está en verde.

## 5. CI de imagen (`.github/workflows/docker.yml`)

### Disparadores

- `push` a la rama `main`
- `push` de tags `v*`

### Etiquetas generadas

| Etiqueta | Cuándo |
|---|---|
| `sha-<corto>` | Siempre (commit corto del SHA). |
| `latest` | Solo en la rama por defecto (`main`). |
| `<versión del pom>` | Siempre que se pudo leer el `pom.xml`. |
| Semver (`{{version}}`) | En los tags `v*`. |

### Doble destino

Las etiquetas se aplican a dos imágenes:

- `ghcr.io/${{ github.repository }}` (el repo del fork/owner que ejecuta el workflow).
- `ghcr.io/ingesoft-ii/gateway` (definida en `COMPOSE_IMAGE`), que es **la que
  consume el compose** en producción.

### Caché y autenticación

- `cache-from: type=gha` y `cache-to: type=gha,mode=max` reutilizan capas de
  Docker entre ejecuciones.
- `setup-java` con `cache: maven` reutiliza dependencias de Maven.
- Autenticación con `secrets.GITHUB_TOKEN` (token efímero del workflow); no
  hay que configurar credenciales adicionales.

El detalle completo de la publicación de imagen, la cadena de resolución de
etiquetas y los pasos de despliegue está en
[08-despliegue-docker.md, sección 7](08-despliegue-docker.md#7-publicación-de-la-imagen-ci).