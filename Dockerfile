# ============================================================================
# Gateway · Killer Protocol
# Imagen de servicio Java:
#   - etapa 1: eclipse-temurin:21-jdk compila con ./mvnw -B -DskipTests package
#   - etapa 2: eclipse-temurin:21-jre con curl, usuario no root,
#              EXPOSE <puerto> mediante ARG PORT y HEALTHCHECK a /actuator/health
#
# Construcción:  docker build -t gateway:0.0.1 .
# Ejecución:     docker compose up -d  (ver docker-compose.yml)
#   o:           docker run --rm -p 8080:8080 \
#                  -v $(pwd)/env.properties:/app/env.properties:ro gateway:0.0.1
#
# El archivo `env.properties` (secretos, NO versionado) se monta en el
# contenedor y docker-entrypoint.sh lo exporta como variables de entorno,
# igual que el microservicio de Cuentas.
# ============================================================================

ARG JDK_IMAGE=eclipse-temurin:21-jdk
ARG JRE_IMAGE=eclipse-temurin:21-jre

# ---------------------------------------------------------------- etapa 1 ---
FROM ${JDK_IMAGE} AS build
WORKDIR /workspace

COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .

RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline

COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -DskipTests package \
    && cp target/gateway-*.jar /workspace/app.jar

# ---------------------------------------------------------------- etapa 2 ---
FROM ${JRE_IMAGE} AS runtime

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --create-home --uid 1001 spring

WORKDIR /app
COPY --from=build --chown=spring:spring /workspace/app.jar app.jar

COPY docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod +x /app/docker-entrypoint.sh

ARG PORT=8080
ENV PORT=${PORT} \
    SERVER_PORT=${PORT} \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseContainerSupport"

USER spring
EXPOSE ${PORT}

HEALTHCHECK --interval=15s --timeout=3s --start-period=30s --retries=5 \
    CMD curl -fsS "http://localhost:${PORT}/actuator/health" || exit 1

ENTRYPOINT ["/app/docker-entrypoint.sh"]
CMD ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]