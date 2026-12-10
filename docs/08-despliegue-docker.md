# Despliegue con Docker — Gateway

Guía completa de despliegue del API Gateway de Killer Protocol: la imagen, el
compose de producción, la resolución de la versión, los secretos, la red
compartida con Cuentas, la publicación por CI y la solución de problemas.

Fuentes de verdad: [`Dockerfile`](../Dockerfile),
[`docker-compose.yml`](../docker-compose.yml),
[`docker-entrypoint.sh`](../docker-entrypoint.sh),
[`env.properties.example`](../env.properties.example),
[`.github/workflows/docker.yml`](../.github/workflows/docker.yml) y
[`.dockerignore`](../.dockerignore). Las variables de entorno y sus defaults se
documentan en [`docs/07-configuracion.md`](07-configuracion.md).

## 1. La imagen

El [`Dockerfile`](../Dockerfile) es **multi-stage** y produce una imagen mínima
y sin privilegios:

| Etapa | Imagen base | Qué hace |
|---|---|---|
| `build` | `eclipse-temurin:21-jdk` | Copia `mvnw`, `.mvn` y `pom.xml`, resuelve dependencias con `dependency:go-offline` usando un **cache mount** en `/root/.m2`, copia `src` y empaqueta con `./mvnw -B -DskipTests package`. El JAR queda como `/workspace/app.jar`. |
| `runtime` | `eclipse-temurin:21-jre` | Instala `curl` (lo necesita el `HEALTHCHECK`), crea el usuario de sistema `spring` con `--uid 1001`, copia `app.jar` con `--chown=spring:spring` y el entrypoint. |

Detalles relevantes:

- **Usuario no root.** La directiva `USER spring` se aplica antes de `ENTRYPOINT`:
  el proceso JVM corre con uid 1001, nunca como root.
- **JVM consciente de contenedores.** `ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseContainerSupport"`;
  el `CMD` es `sh -c "exec java $JAVA_OPTS -jar /app/app.jar"`, de modo que la
  JVM usa el 75 % de la memoria del contenedor y el proceso `java` es el PID 1
  (recibe las señales de Docker).
- **Puerto parametrizado.** `ARG PORT=8080` alimenta `ENV PORT`, `ENV SERVER_PORT`,
  `EXPOSE ${PORT}` y el `HEALTHCHECK`. El default de la **imagen** es 8080, pero
  el compose publica `${GATEWAY_HOST_PORT:-8079}:8079` y comprueba el 8079, así
  que el despliegue necesita `SERVER_PORT=8079` en `env.properties` (o ajustar el
  mapeo y el healthcheck). La plantilla
  [`env.properties.example`](../env.properties.example) arranca comentada con
  `SERVER_PORT=8080`: descoméntala y ponla a 8079 (ver sección 8).
- **Healthcheck.** `HEALTHCHECK --interval=15s --timeout=3s --start-period=30s --retries=5`
  ejecutando `curl -fsS http://localhost:${PORT}/actuator/health`. El compose
  repite el mismo chequeo contra el puerto fijo **8079** y le añade
  `container_name: gateway` y `restart: unless-stopped`.
- **Entrypoint.** [`docker-entrypoint.sh`](../docker-entrypoint.sh) exporta el
  contenido de `env.properties` como variables de entorno y luego hace `exec "$@"`
  (sección 4).
- **Qué NO entra en la build.** [`.dockerignore`](../.dockerignore) excluye
  `.git`, `.github`, `target/`, la documentación (`docs/`, `*.md`, salvo
  `README.md`), los secretos (`.env`, `.env/*`, `*.pem`) y `env.properties`:
  el estado del despliegue se monta en runtime, no se hornea en la imagen.

## 2. Despliegue con docker compose (recomendado)

Ejecuta los comandos desde la raíz del repositorio (donde está el
`docker-compose.yml`).

**Paso 1 — Crear el archivo de secretos.**

```bash
copy env.properties.example env.properties     # Windows (cmd)
```

```bash
cp env.properties.example env.properties       # Linux / macOS
```

Edita `env.properties`. Como mínimo, apunta las URLs a los nombres de Docker
(**no** a `localhost`) y fija el puerto que publica el compose:

```properties
SERVER_PORT=8079
JWKS_URI=http://cuentas:8081/.well-known/jwks.json
CUENTAS_URI=http://cuentas:8081
```

**Paso 2 — Crear la red externa (solo la primera vez).**

```bash
docker network create accounts-microservice_default
```

Si el compose de Cuentas ya está desplegado en esa red, este paso no es
necesario: la red ya existe.

**Paso 3 — Descargar la imagen y arrancar.**

```bash
docker compose pull && docker compose up -d
```

Sin `--build`, compose **no compila nada en el host**: descarga la etiqueta
resuelta en la sección 3 y arranca el contenedor `gateway`.

**Paso 4 — Verificar.**

```bash
docker compose ps
```

El estado debe leerse `Up (healthy)` (el primer chequeo llega tras
`start_period: 30s`). Y desde el host:

```bash
curl http://localhost:8079/actuator/health
```

Respuesta esperada: `{"status":"UP"}`.

Para detenerlo: `docker compose down` (no borra la red externa).

## 3. Resolución de la imagen

La línea `image:` del compose es una cadena de valores por defecto:

```yaml
image: ${GATEWAY_IMAGE:-ghcr.io/ingesoft-ii/gateway:${GATEWAY_VERSION:-0.0.1-SNAPSHOT}}
```

Precedencia: **`GATEWAY_IMAGE`** (imagen completa, gana siempre) →
**`GATEWAY_VERSION`** (solo la etiqueta) → **`0.0.1-SNAPSHOT`**, que es la
versión declarada en [`pom.xml`](../pom.xml).

| Variables puestas | Imagen resultante |
|---|---|
| (ninguna) | `ghcr.io/ingesoft-ii/gateway:0.0.1-SNAPSHOT` |
| `GATEWAY_VERSION=1.2.3` | `ghcr.io/ingesoft-ii/gateway:1.2.3` |
| `GATEWAY_IMAGE=ghcr.io/ingesoft-ii/gateway:sha-ab12cd3` | `ghcr.io/ingesoft-ii/gateway:sha-ab12cd3` (ignora `GATEWAY_VERSION`) |

Poner las variables sin editar el archivo:

```bash
GATEWAY_VERSION=1.2.3 docker compose pull && docker compose up -d
```

```powershell
$env:GATEWAY_VERSION = "1.2.3"; docker compose pull; docker compose up -d
```

> **Por qué el compose "siempre actualiza" sin tocar nada.** Al subir la
> versión en `pom.xml` y hacer merge a `main`, el CI (sección 7) publica la
> etiqueta con esa versión. El compose, que usa `0.0.1-SNAPSHOT` como default,
> vuelve a resolver a la etiqueta recién publicada: basta con un
> `docker compose pull && docker compose up -d` para desplegarla.

## 4. Secretos (`env.properties`)

`env.properties` contiene los endpoints y parámetros del despliegue. **No se
versiona**: figura en [`.gitignore`](../.gitignore) junto con `.env` y `*.pem`,
y además está excluido del contexto de build por
[`.dockerignore`](../.dockerignore).

- **Plantilla:** [`env.properties.example`](../env.properties.example), con
  todas las variables comentadas.
- **Montaje:** de **solo lectura** en `/app/env.properties`:

  ```yaml
  volumes:
    - ./env.properties:/app/env.properties:ro
  ```

- **Formato:** `CLAVE=valor`, una por línea. [`docker-entrypoint.sh`](../docker-entrypoint.sh)
  ignora las líneas vacías, las que empiezan por `#` y las que no contienen `=`,
  elimina los `\r` (por si el archivo se editó en Windows) y exporta cada par
  antes de lanzar la JVM. **No dejes espacios alrededor del `=`**: la clave se
  toma literalmente hasta el primer `=`.
- **Override de ruta:** la variable `GATEWAY_ENV_FILE` cambia el archivo que se
  lee; si se define, el entrypoint usa `$GATEWAY_ENV_FILE` en vez de
  `/app/env.properties`. Si el archivo no existe, el contenedor arranca con el
  entorno heredado y aplican los defaults del YAML.

Variables más usadas con el valor correcto para despliegue (los servicios se
resuelven por **nombre de Docker**, no por `localhost`):

| Variable | Valor para el despliegue |
|---|---|
| `JWKS_URI` | `http://cuentas:8081/.well-known/jwks.json` |
| `CUENTAS_URI` | `http://cuentas:8081` |
| `MATCHMAKING_URI` | `http://matchmaking:8082` |
| `PROGRESO_URI` | `http://progreso:8083` |
| `TIENDA_URI` | `http://tienda:8084` |
| `MODERACION_URI` | `http://moderacion:8085` |
| `SERVER_PORT` | `8079` (el compose publica y comprueba 8079) |
| `CORS_ORIGINS` | Orígenes del frontend, separados por coma |
| `GATEWAY_TIMEOUT` | `5s` |

El catálogo completo de variables y sus defaults está en
[`docs/07-configuracion.md`](07-configuracion.md).

## 5. Red compartida con Cuentas

El compose declara una red **externa**:

```yaml
networks:
  accounts:
    name: accounts-microservice_default
    external: true
```

`external: true` significa que Docker **no la crea ni la borra**: debe existir
antes (`docker network create accounts-microservice_default`) o el `up -d`
falla. Es la red que crea el compose del microservicio de Cuentas, y unirse a
ella es lo que permite que el Gateway resuelva `cuentas` (y `matchmaking`,
`progreso`, `tienda`, `moderacion`) por **DNS de Docker**: cada contenedor de
esa red responde a su nombre de servicio.

Por eso `JWKS_URI=http://localhost:8081/...` no funciona en el contenedor:
`localhost` dentro del contenedor es el propio Gateway, no Cuentas. Si el
despliegue está en otro host, expón los endpoints con una URL accesible desde
allí y define esas variables en `env.properties`.

## 6. Construir la imagen localmente

Para probar cambios del código sin esperar al CI:

```bash
GATEWAY_VERSION=local docker compose up -d --build
```

```powershell
$env:GATEWAY_VERSION = "local"; docker compose up -d --build
```

El bloque `build:` del compose (`context: .`, `dockerfile: Dockerfile`) solo se
usa cuando se pasa `--build`. Fijar `GATEWAY_VERSION=local` es importante
porque resuelve la imagen a `ghcr.io/ingesoft-ii/gateway:local`: compose etiqueta
tu build con `local` en lugar de reutilizar la etiqueta `0.0.1-SNAPSHOT` ya
descargada del registro (que seguiría intacta).

Construcción directa, sin compose, si solo quieres generar la imagen:

```bash
docker build -t gateway:local .
```

## 7. Publicación de la imagen (CI)

El workflow [`.github/workflows/docker.yml`](../.github/workflows/docker.yml)
compila y publica la imagen en GitHub Container Registry.

- **Disparadores:** `push` a la rama `main` y `push` de tags `v*`.
- **Permisos:** `contents: read` y `packages: write`.
- **Versión del proyecto:** un paso ejecuta
  `./mvnw -q -Dexpression=project.version -DforceStdout help:evaluate` para leer
  la versión del `pom.xml`; si falla, se omite la etiqueta (no rompe el build).
- **Etiquetas** generadas por `docker/metadata-action`:

  | Etiqueta | Cuándo |
  |---|---|
  | `sha-<corto>` | Siempre (commit corto del SHA) |
  | `latest` | Solo en la rama por defecto |
  | `<versión del pom>` | Siempre que se pudo leer el `pom.xml` |
  | Semver (`{{version}}`) | En los tags `v*` |

- **Doble destino:** las etiquetas se aplican a dos imágenes a la vez:
  `ghcr.io/${{ github.repository }}` (el repo del fork/owner que ejecuta el
  workflow) y `ghcr.io/ingesoft-ii/gateway`, definida en `COMPOSE_IMAGE`, que es
  **la que consume el compose**.
- **Caché:** `cache-from: type=gha` y `cache-to: type=gha,mode=max`, más
  `cache: maven` en `setup-java`. El `dependency:go-offline` del `Dockerfile`
  reutiliza así las dependencias ya descargadas.

Autenticación: `docker/login-action` con `secrets.GITHUB_TOKEN`, el token
efímero del propio workflow; no hay que configurar credenciales.

## 8. Solución de problemas

| Síntoma | Causa probable | Solución |
|---|---|---|
| El contenedor arranca pero se marca `unhealthy` o se reinicia. | `JWKS_URI` apunta a `localhost` en vez de `http://cuentas:8081/...`: el Gateway no puede obtener las claves para validar el JWT. | Revisa `env.properties`, usa los nombres de Docker y vuelve a levantar: `docker compose up -d`. |
| `Bind for 0.0.0.0:8079 failed: port is already allocated`. | Otro proceso ya ocupa el puerto del host. | Cambia el puerto publicado con `GATEWAY_HOST_PORT` (p. ej. `GATEWAY_HOST_PORT=9079 docker compose up -d`) o libera el proceso. |
| `network accounts-microservice_default not found`. | Falta la red externa. | Ejecuta el paso 2: `docker network create accounts-microservice_default`. |
| El servicio ignora los cambios de configuración. | `env.properties` mal montado, o con espacios alrededor del `=` (la clave se exporta con espacios y Spring no la reconoce). | Verifica que el montaje sea `./env.properties:/app/env.properties:ro` y que el formato sea `CLAVE=valor`; revisa los logs del contenedor, donde el entrypoint indica qué archivo leyó. |
| El `HEALTHCHECK` falla aunque el servicio responde en el puerto publicado. | El puerto del contenedor no coincide con el que comprueba el healthcheck (8079 fijo en el compose). | Asegúrate de que `SERVER_PORT` en `env.properties` sea **8079**, o ajusta el mapeo y el `healthcheck` del compose al mismo puerto. |
| `docker compose up -d --build` tarda mucho o no reutiliza caché. | Contexto de build demasiado grande. | Confirma que `.dockerignore` sigue excluyendo `target/`, `docs/` y `.git`; no borres el `dependency:go-offline` del `Dockerfile`. |
| 401 en todas las rutas protegidas. | El issuer o la audiencia del token no coinciden con los configurados. | Comprueba que el token traiga `iss=killer-cuentas` y `aud=killer-api`, los valores de [`application.yml`](../src/main/resources/application.yml). |

Comandos de diagnóstico útiles:

```bash
docker compose ps                                  # estado y health
docker compose logs -f gateway                     # logs del contenedor
docker inspect --format '{{json .State.Health}}' gateway   # detalle del healthcheck
```

---

Relacionado: [`docs/07-configuracion.md`](07-configuracion.md) (variables y
defaults), [`docs/01-arquitectura.md`](01-arquitectura.md) (topología y puertos)
y [`docs/09-pruebas-y-ci.md`](09-pruebas-y-ci.md) (pipelines de CI, pendiente de
generar).