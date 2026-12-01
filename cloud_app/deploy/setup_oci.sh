#!/usr/bin/env bash
# ============================================================================
# Wavhop Oracle Cloud Infrastructure (OCI) Ubuntu Deployment & Firewall Script
# Compatible with both ARM (VM.Standard.A1.Flex) and AMD (VM.Standard.E2.1.Micro)
# ============================================================================
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
    echo "Please run this script as root or via sudo: sudo ./deploy/setup_oci.sh" >&2
    exit 1
fi

echo "==> [1/5] Updating system packages..."
# Automatically configure a 2GB swapfile if running on a 1GB RAM VM.Standard.E2.1.Micro instance
TOTAL_MEM_MB=$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)
if [ "${TOTAL_MEM_MB}" -lt 2048 ] && [ ! -f /swapfile ]; then
    echo "==> [Swap] Detected ${TOTAL_MEM_MB}MB RAM (E2.1.Micro). Creating 2GB swapfile..."
    fallocate -l 2G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=2048
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
    if ! grep -q '/swapfile' /etc/fstab; then
        echo '/swapfile none swap sw 0 0' >> /etc/fstab
    fi
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y ca-certificates curl gnupg

echo "==> [2/5] Installing Docker & Docker Compose plugin..."
if ! command -v docker >/dev/null 2>&1; then
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL https://download.docker.com/linux/ubuntu/gpg | gpg --dearmor --yes -o /etc/apt/keyrings/docker.gpg
    chmod a+r /etc/apt/keyrings/docker.gpg
    echo \
      "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu \
      $(. /etc/os-release && echo "$VERSION_CODENAME") stable" | \
      tee /etc/apt/sources.list.d/docker.list > /dev/null
    apt-get update -y
    apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
    systemctl enable --now docker
fi

echo "==> [3/5] Configuring OCI Ubuntu iptables for ports 80, 443, and 8883..."
# OCI Ubuntu 24.04 ships with iptables-persistent (which conflicts with ufw).
# Insert explicit ACCEPT rules before OCI's default REJECT rule in the INPUT chain.
for port in 80 443 8883; do
    if ! iptables -C INPUT -p tcp --dport "${port}" -j ACCEPT 2>/dev/null; then
        iptables -I INPUT 1 -p tcp --dport "${port}" -m state --state NEW -j ACCEPT
    fi
done
if ! iptables -C INPUT -p udp --dport 443 -j ACCEPT 2>/dev/null; then
    iptables -I INPUT 1 -p udp --dport 443 -m state --state NEW -j ACCEPT
fi

if command -v netfilter-persistent >/dev/null 2>&1; then
    netfilter-persistent save
elif [ -d /etc/iptables ]; then
    iptables-save > /etc/iptables/rules.v4
fi

if command -v ufw >/dev/null 2>&1 && ufw status | grep -q "Status: active"; then
    ufw allow 80/tcp comment "Caddy HTTP ACME Challenge"
    ufw allow 443/tcp comment "Caddy HTTPS FastAPI Provisioning"
    ufw allow 443/udp comment "Caddy HTTP/3"
    ufw allow 8883/tcp comment "Mosquitto MQTTS TLS Relay"
fi

echo "==> [4/5] Installing daily TLS certificate sync & Mosquitto SIGHUP reload cron job..."
CRON_SCRIPT="/etc/cron.daily/wavhop-cert-reload"
cat << 'EOF' > "${CRON_SCRIPT}"
#!/usr/bin/env bash
set -euo pipefail

CONTAINER_NAME="wavhop-mosquitto"
if docker ps --format '{{.Names}}' | grep -q "^${CONTAINER_NAME}$"; then
    docker exec -u root "${CONTAINER_NAME}" /bin/bash -c '
        DOMAIN="${WAVHOP_DOMAIN:-wavhop.92-5-138-32.sslip.io}"
        CADDY_CERT=$(find /caddy_data/caddy/certificates -name "${DOMAIN}.crt" 2>/dev/null | head -n 1 || true)
        CADDY_KEY=$(find /caddy_data/caddy/certificates -name "${DOMAIN}.key" 2>/dev/null | head -n 1 || true)
        if [ -n "${CADDY_CERT}" ] && [ -n "${CADDY_KEY}" ]; then
            if ! cmp -s "${CADDY_CERT}" /mosquitto/certs/server.crt; then
                cp "${CADDY_CERT}" /mosquitto/certs/server.crt
                cp "${CADDY_KEY}" /mosquitto/certs/server.key
                chown mosquitto:mosquitto /mosquitto/certs/server.*
                chmod 600 /mosquitto/certs/server.key
                kill -HUP 1
                echo "[wavhop-cert-reload] Reloaded Mosquitto TLS certificates."
            fi
        fi
    '
fi
EOF
chmod +x "${CRON_SCRIPT}"

echo "==> [5/5] Setup complete!"
echo "Next steps:"
echo "  1. Ensure your OCI Virtual Cloud Network (VCN) Security List allows TCP 80, 443, and 8883."
echo "  2. Copy .env.example to .env and set WAVHOP_DOMAIN and MOSQUITTO_ADMIN_PASSWORD."
echo "  3. Run: sudo docker compose up -d --build"
