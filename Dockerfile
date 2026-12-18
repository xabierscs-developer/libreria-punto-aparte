FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /workspace
COPY docker/retry-build.sh /usr/local/bin/retry-build
RUN chmod 755 /usr/local/bin/retry-build
COPY backend/pom.xml ./pom.xml
COPY backend/openapi-generator-config.json ./openapi-generator-config.json
COPY backend/src ./src
# Keep downloads between attempts/builds and retain them in the test image, too.
RUN --mount=type=cache,target=/maven-cache \
    retry-build mvn -B -U -Dmaven.repo.local=/maven-cache -Dmaven.wagon.http.retryHandler.count=3 package -DskipTests \
    && mkdir -p /root/.m2/repository && cp -a /maven-cache/. /root/.m2/repository/

FROM backend AS test
RUN for apt_source in /etc/apt/sources.list /etc/apt/sources.list.d/*.sources /etc/apt/sources.list.d/*.list; do \
      [ ! -f "$apt_source" ] || sed -i 's|http://|https://|g' "$apt_source"; \
    done \
    && retry-build sh -c 'rm -rf /var/lib/apt/lists/* && apt-get -o Acquire::Retries=3 update && apt-get install -y --no-install-recommends mysql-client && rm -rf /var/lib/apt/lists/*'
CMD ["mvn", "-B", "test"]

FROM eclipse-temurin:21-jre-noble
# Minimum Ubuntu shadow version fixing CVE-2026-150246. Bumping this also
# invalidates the cached upgrade layer when a new security fix is required.
ARG SHADOW_MIN_VERSION=1:4.13+dfsg1-4ubuntu3.4
COPY docker/retry-build.sh /usr/local/bin/retry-build
RUN chmod 755 /usr/local/bin/retry-build \
    && for apt_source in /etc/apt/sources.list /etc/apt/sources.list.d/*.sources /etc/apt/sources.list.d/*.list; do \
      [ ! -f "$apt_source" ] || sed -i 's|http://|https://|g' "$apt_source"; \
    done \
    && retry-build sh -c 'rm -rf /var/lib/apt/lists/* && apt-get -o Acquire::Retries=3 update && apt-get -y upgrade && apt-get install -y --no-install-recommends mysql-client curl login passwd && rm -rf /var/lib/apt/lists/*' \
    && dpkg --compare-versions "$(dpkg-query -W -f='${Version}' login)" ge "$SHADOW_MIN_VERSION" \
    && dpkg --compare-versions "$(dpkg-query -W -f='${Version}' passwd)" ge "$SHADOW_MIN_VERSION" \
    && groupadd --gid 10001 papeleria && useradd --uid 10001 --gid 10001 --create-home papeleria \
    && mkdir /backups && chown papeleria:papeleria /backups
WORKDIR /app
COPY --from=backend /workspace/target/papeleria-1.0.0.jar app.jar
USER papeleria
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
VOLUME /backups
EXPOSE 8080
HEALTHCHECK --interval=30s --start-period=60s --timeout=5s --retries=3 CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
