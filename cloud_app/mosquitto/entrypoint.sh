#!/usr/bin/env bash
set -euo pipefail

DYNSEC_FILE="/mosquitto/data/dynamic-security.json"
CERT_DIR="/mosquitto/certs"
DOMAIN="${WAVHOP_DOMAIN:-relay.wavhop.tech}"

mkdir -p /mosquitto/data /mosquitto/log "${CERT_DIR}"

# 1. Initialize Dynamic Security configuration file on first boot
if [ ! -f "${DYNSEC_FILE}" ]; then
    if [ -z "${MOSQUITTO_ADMIN_USER:-}" ] || [ -z "${MOSQUITTO_ADMIN_PASSWORD:-}" ]; then
        echo "[Entrypoint] ERROR: MOSQUITTO_ADMIN_USER and MOSQUITTO_ADMIN_PASSWORD must be set." >&2
        exit 1
    fi
    echo "[Entrypoint] Initializing Mosquitto Dynamic Security database at ${DYNSEC_FILE}..."
    mosquitto_ctrl dynsec init "${DYNSEC_FILE}" "${MOSQUITTO_ADMIN_USER}" "${MOSQUITTO_ADMIN_PASSWORD}"
    chmod 600 "${DYNSEC_FILE}"
fi

# 2. Sync TLS certificates from Caddy volume (wait up to 30s on domain change for Caddy ACME issuance)
CADDY_CERT_PATH=""
CADDY_KEY_PATH=""
for i in $(seq 1 15); do
    CADDY_CERT_PATH=$(find /caddy_data/caddy/certificates -name "${DOMAIN}.crt" 2>/dev/null | head -n 1 || true)
    CADDY_KEY_PATH=$(find /caddy_data/caddy/certificates -name "${DOMAIN}.key" 2>/dev/null | head -n 1 || true)
    if [ -n "${CADDY_CERT_PATH}" ] && [ -n "${CADDY_KEY_PATH}" ]; then
        break
    fi
    echo "[Entrypoint] Waiting for Caddy Let's Encrypt certificate for ${DOMAIN} (${i}/15)..."
    sleep 2
done

if [ -n "${CADDY_CERT_PATH}" ] && [ -n "${CADDY_KEY_PATH}" ]; then
    echo "[Entrypoint] Copying Let's Encrypt certificate for ${DOMAIN} from Caddy volume..."
    cp "${CADDY_CERT_PATH}" "${CERT_DIR}/server.crt"
    cp "${CADDY_KEY_PATH}" "${CERT_DIR}/server.key"
elif [ ! -f "${CERT_DIR}/server.crt" ] || [ ! -f "${CERT_DIR}/server.key" ]; then
    echo "[Entrypoint] WARNING: Caddy TLS cert not found yet for ${DOMAIN}. Generating bootstrap TLS certificate..."
    openssl req -x509 -nodes -newkey rsa:2048 \
        -keyout "${CERT_DIR}/server.key" \
        -out "${CERT_DIR}/server.crt" \
        -days 365 \
        -subj "/CN=${DOMAIN}"
fi

chown -R mosquitto:mosquitto /mosquitto/data /mosquitto/log "${CERT_DIR}"
chmod 600 "${CERT_DIR}/server.key"

echo "[Entrypoint] Starting Eclipse Mosquitto 2.x..."
exec "$@"
