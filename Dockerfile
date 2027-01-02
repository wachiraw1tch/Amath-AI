# Multi-stage Dockerfile for A-Math Studio v2.0 REST API (Javalin + Java 24)
# Pair with the Vite/React frontend (web/) by setting ALLOWED_ORIGINS to your frontend URL.

# Stage 1: Build & stage backend classes and runtime libraries
FROM eclipse-temurin:24-jdk AS builder
WORKDIR /workspace

COPY gradlew build.gradle settings.gradle* ./
COPY gradle/ gradle/
RUN chmod +x gradlew

COPY src/ src/
RUN ./gradlew stageApi --no-daemon -x test

# Stage 2: Minimal JRE 24 runtime image
FROM eclipse-temurin:24-jre AS runtime
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && addgroup --system appuser \
    && adduser --system --ingroup appuser appuser

COPY --from=builder /workspace/build/api-stage/classes /app/classes
COPY --from=builder /workspace/build/api-stage/libs /app/libs
COPY models/ /app/models/
COPY data/puzzles.jsonl /app/data/puzzles.jsonl

RUN chown -R appuser:appuser /app
USER appuser

ENV PORT=8080
ENV ALLOWED_ORIGINS=http://localhost:5173,http://localhost:3000
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD sh -c 'curl -fsS "http://localhost:${PORT}/api/health" >/dev/null || exit 1'

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -cp /app/classes:/app/libs/* com.wachirawit.amath.api.ApiServer"]
