# syntax=docker/dockerfile:1
# Zekey server image (infra/deploy). Built by .github/workflows/release.yml, or on the VPS with `deploy.sh --build`.
# Contains no secrets: every setting comes from the environment at run time (infra/deploy/zekey.env.example).

# --- build: Maven wrapper on a full JDK 25 ------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# CRLF-safe when the context comes from a Windows checkout; the dependency layer is reused while pom.xml is unchanged.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -ntp -q dependency:go-offline
COPY src/ src/
# Tests run in CI (ci.yml, backend job), not here.
RUN ./mvnw -B -ntp -DskipTests package \
 && jar="$(find target -maxdepth 1 -name '*.jar' | head -n 1)" \
 && java -Djarmode=tools -jar "$jar" extract --destination /out \
 && mv "/out/$(basename "$jar")" /out/app.jar

# --- run: JRE only, non-root ---------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre
RUN groupadd --system --gid 10001 zekey \
 && useradd --system --uid 10001 --gid 10001 --home-dir /app --no-create-home --shell /usr/sbin/nologin zekey
WORKDIR /app
COPY --from=build /out/ /app/
USER 10001:10001
# Heap from the container memory limit (compose: ZEKEY_SERVER_MEMORY); the rest is metaspace, threads and buffers.
ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8080 \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
# /actuator/health is public (ApiPaths) and answers {"status":"UP"} once the database is reachable.
# bash /dev/tcp instead of curl, so the check does not depend on what the base image ships.
HEALTHCHECK --interval=15s --timeout=5s --start-period=180s --retries=4 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${SERVER_PORT:-8080} && printf 'GET /actuator/health HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
