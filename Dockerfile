FROM node:22-bookworm-slim AS frontend
WORKDIR /workspace/frontend
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm test && npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /workspace
COPY backend/pom.xml ./pom.xml
COPY backend/src ./src
COPY --from=frontend /workspace/backend/src/main/resources/static ./src/main/resources/static
RUN mvn -B package -DskipTests

FROM backend AS test
RUN apt-get update && apt-get install -y --no-install-recommends mysql-client && rm -rf /var/lib/apt/lists/*
CMD ["mvn", "-B", "test"]

FROM eclipse-temurin:21-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends mysql-client curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 papeleria && useradd --uid 10001 --gid 10001 --create-home papeleria \
    && mkdir /backups && chown papeleria:papeleria /backups
WORKDIR /app
COPY --from=backend /workspace/target/papeleria-1.0.0.jar app.jar
USER papeleria
EXPOSE 8080
HEALTHCHECK --interval=30s --start-period=60s --timeout=5s --retries=3 CMD curl -fsS http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
