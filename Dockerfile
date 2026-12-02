FROM node:22-bookworm-slim AS frontend-build
WORKDIR /source/frontend

COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --include=dev --no-audit --no-fund

COPY frontend/index.html frontend/vite.config.js ./
COPY frontend/src ./src
RUN npm run build

FROM eclipse-temurin:21-jdk-noble AS backend-build
WORKDIR /source/backend

COPY backend/build.gradle backend/settings.gradle backend/gradlew ./
COPY backend/gradle ./gradle
COPY backend/src ./src
COPY --from=frontend-build /source/frontend/dist /source/frontend/dist

RUN sed -i 's/\r$//' gradlew \
    && sh ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-noble
WORKDIR /app

ENV PDS_BIND=0.0.0.0
COPY --from=backend-build /source/backend/build/libs/pds-diary-0.1.0.jar ./app.jar

USER 10001:10001
EXPOSE 4193
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
    CMD curl --fail --silent --show-error --noproxy 127.0.0.1 --max-time 4 --output /dev/null "http://127.0.0.1:${PDS_PORT:-4193}/api/health"

CMD ["java", "-jar", "/app/app.jar"]
