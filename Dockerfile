# ==================== Stage 1: Build Mall (/) & Admin (/admin/) Frontends ====================
FROM node:22-slim AS web-builder
WORKDIR /build

# Remove macOS-generated lockfiles before npm install so Linux x64 Rollup & SWC native binaries always install cleanly
COPY frontend/mall/package.json ./mall/package.json
RUN cd mall && npm install --no-audit --no-fund
COPY frontend/mall ./mall
RUN cd mall && npm run build

COPY frontend/consul/package.json ./consul/package.json
RUN cd consul && npm install --no-audit --no-fund
COPY frontend/consul ./consul
RUN cd consul && npm run build:prod

# ==================== Stage 2: Build FlexPool Starter & LQZC Spring Boot JAR ====================
FROM maven:3.9-eclipse-temurin-21 AS java-builder
WORKDIR /workspace

RUN git clone --depth 1 https://github.com/GQLiu1001/flexpool.git /tmp/flexpool \
    && mvn -B -q -f /tmp/flexpool/pom.xml install -DskipTests \
    && rm -rf /tmp/flexpool

COPY pom.xml ./
RUN mvn -B -q dependency:go-offline || true

COPY src ./src
COPY deploy/application-docker.yaml ./src/main/resources/application.yaml
RUN mvn -B -DskipTests package \
    && cp target/lqzc-*.jar /workspace/app.jar

# ==================== Stage 3: Unified Production Runtime (:8080) ====================
FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache nginx tzdata netcat-openbsd \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
    && echo "Asia/Shanghai" > /etc/timezone

WORKDIR /app
COPY --from=java-builder /workspace/app.jar /app/app.jar
COPY --from=web-builder /build/mall/dist /usr/share/nginx/html/mall
COPY --from=web-builder /build/consul/dist /usr/share/nginx/html/admin
COPY deploy/nginx.conf /etc/nginx/nginx.conf
COPY deploy/entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh

EXPOSE 8080
ENTRYPOINT ["/app/entrypoint.sh"]
