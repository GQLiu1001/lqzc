#!/bin/sh
set -e

mkdir -p /run/nginx

echo "[lqzc] Starting Spring Boot backend on 127.0.0.1:8001 (LQZC_AGENT_ENABLED=${LQZC_AGENT_ENABLED:-false})..."
java ${JAVA_OPTS:--Xms256m -Xmx768m} -jar /app/app.jar &
JAVA_PID=$!

# 等待 Spring Boot :8001 完全就绪后再开启 :8080 Nginx，确保 KOMA 蓝绿发布探活通过时前后端 100% 可用（零 502）
READY=0
for i in $(seq 1 40); do
  if ! kill -0 "$JAVA_PID" 2>/dev/null; then
    echo "[lqzc] ERROR: Spring Boot exited prematurely during startup!"
    wait "$JAVA_PID" || exit 1
    exit 1
  fi
  if wget -qO- "http://127.0.0.1:8001/actuator/health" >/dev/null 2>&1 || nc -z 127.0.0.1 8001 2>/dev/null; then
    READY=1
    break
  fi
  sleep 1
done

if [ "$READY" -ne 1 ]; then
  echo "[lqzc] ERROR: Spring Boot failed to listen on :8001 within 40s"
  kill "$JAVA_PID" 2>/dev/null || true
  exit 1
fi

echo "[lqzc] Spring Boot ready — starting Nginx gateway on :8080 (Mall /, Admin /admin/, API /api/)"
nginx -c /etc/nginx/nginx.conf -g "daemon off;" &
NGINX_PID=$!

trap 'kill -TERM "$NGINX_PID" "$JAVA_PID" 2>/dev/null || true' INT TERM

while kill -0 "$JAVA_PID" 2>/dev/null && kill -0 "$NGINX_PID" 2>/dev/null; do
  sleep 2
done

exit 1
