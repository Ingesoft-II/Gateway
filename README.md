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
./mvnw verify                                # compilación y pruebas
./mvnw spring-boot:run                       # arranca en http://localhost:8079
curl http://localhost:8079/actuator/health   # → {"status":"UP"}
```

## Estado

- `PROGRESS.md`: memoria entre sesiones (hitos H1.1–H1.8 del plan P01).
- `docs/PLAN.md`: plan vendorizado (P01).
- `contracts/`: contratos comunes vendorizados (solo lectura).