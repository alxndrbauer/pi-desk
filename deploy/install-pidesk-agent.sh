#!/usr/bin/env bash
set -euo pipefail

REPO="alxndrbauer/pi-desk"
VERSION=""
ENABLE_DOCKER=""
GRANT_USER=""

validate_version() {
  local ver="$1"
  if [[ ! "$ver" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.-]+)?$ ]]; then
    echo "Invalid version tag: ${ver}" >&2
    exit 1
  fi
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version)
      if [[ $# -lt 2 || -z "${2:-}" ]]; then
        echo "Missing value for --version" >&2
        exit 1
      fi
      VERSION="$2"
      shift 2
      ;;
    --enable-docker)
      ENABLE_DOCKER=1
      shift
      ;;
    --disable-docker)
      ENABLE_DOCKER=0
      shift
      ;;
    --grant-user)
      if [[ $# -lt 2 || -z "${2:-}" || ! "${2:-}" =~ ^[a-z_][a-z0-9_-]*$ ]]; then
        echo "Invalid or missing value for --grant-user" >&2
        exit 1
      fi
      GRANT_USER="$2"
      shift 2
      ;;
    *)
      echo "Usage: $0 [--version vX.Y.Z] [--enable-docker|--disable-docker] [--grant-user USER]" >&2
      exit 1
      ;;
  esac
done

if [[ -n "$VERSION" ]]; then
  validate_version "$VERSION"
fi

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Please run as root (e.g. sudo $0)" >&2
  exit 1
fi

case "$(uname -m)" in
  aarch64|arm64) ARCH="aarch64" ;;
  x86_64|amd64)  ARCH="x86_64" ;;
  *)
    echo "Unsupported architecture: $(uname -m)" >&2
    exit 1
    ;;
esac

if [[ -z "$VERSION" ]]; then
  VERSION="$({ curl -fsSL --connect-timeout 15 --max-time 60 "https://api.github.com/repos/${REPO}/releases/latest" 2>/dev/null | sed -nE 's/.*"tag_name":[[:space:]]*"([^"]+)".*/\1/p' 2>/dev/null | head -n1; } || true)"
  if [[ -z "$VERSION" ]]; then
    VERSION="$({ curl -fsSL --connect-timeout 15 --max-time 60 "https://api.github.com/repos/${REPO}/releases?per_page=1" 2>/dev/null | sed -nE 's/.*"tag_name":[[:space:]]*"([^"]+)".*/\1/p' 2>/dev/null | head -n1; } || true)"
  fi
  if [[ -z "$VERSION" ]]; then
    echo "Failed to resolve release tag from GitHub. Pass --version vX.Y.Z explicitly." >&2
    exit 1
  fi
  validate_version "$VERSION"
fi

ASSET="pidesk-agent-linux-${ARCH}.tar.gz"
BASE_URL="https://github.com/${REPO}/releases/download/${VERSION}"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "==> Downloading ${ASSET} (${VERSION})..."
curl -fsSL --connect-timeout 15 --max-time 60 "${BASE_URL}/${ASSET}" -o "${TMP_DIR}/${ASSET}"
curl -fsSL --connect-timeout 15 --max-time 60 "${BASE_URL}/SHA256SUMS.txt" -o "${TMP_DIR}/SHA256SUMS.txt"

echo "==> Verifying SHA-256 checksum..."
(
  cd "$TMP_DIR"
  EXPECTED_LINE="$(awk -v f="${ASSET}" '$2 == f || $2 == "*"f { print; exit }' SHA256SUMS.txt)"
  if [[ -z "$EXPECTED_LINE" ]]; then
    echo "Checksum entry for ${ASSET} not found in SHA256SUMS.txt" >&2
    exit 1
  fi
  printf '%s\n' "$EXPECTED_LINE" | sha256sum -c -
)

tar -xzf "${TMP_DIR}/${ASSET}" -C "$TMP_DIR"
install -m 0755 "${TMP_DIR}/pidesk-agent" /usr/local/bin/pidesk-agent
install -m 0644 "${TMP_DIR}/pidesk-agent.service" /etc/systemd/system/pidesk-agent.service

if ! id -u pidesk-agent >/dev/null 2>&1; then
  useradd --system --no-create-home --shell /usr/sbin/nologin pidesk-agent
fi

mkdir -p /var/lib/pidesk-agent
chown -R pidesk-agent:pidesk-agent /var/lib/pidesk-agent
for grp in video gpio; do
  if getent group "$grp" >/dev/null 2>&1; then
    usermod -aG "$grp" pidesk-agent
  fi
done
if [[ "$ENABLE_DOCKER" == "1" ]] && getent group docker >/dev/null 2>&1; then
  usermod -aG docker pidesk-agent
elif [[ "$ENABLE_DOCKER" == "0" ]] && getent group docker >/dev/null 2>&1; then
  gpasswd -d pidesk-agent docker >/dev/null 2>&1 || true
fi
if [[ -n "$GRANT_USER" ]] && id -u "$GRANT_USER" >/dev/null 2>&1; then
  usermod -aG pidesk-agent "$GRANT_USER"
fi
chmod 0700 /var/lib/pidesk-agent

if [[ ! -f /etc/pidesk-agent.env ]]; then
  if command -v openssl >/dev/null 2>&1; then
    TOKEN="$(openssl rand -hex 32)"
  else
    TOKEN="$(od -An -tx1 -N32 /dev/urandom | tr -d ' \n')"
  fi
  (
    umask 077
    cat > /etc/pidesk-agent.env <<EOF
PIDESK_AGENT_BIND=127.0.0.1:9443
PIDESK_AGENT_TOKEN=${TOKEN}
EOF
  )
  chown root:pidesk-agent /etc/pidesk-agent.env
  chmod 0640 /etc/pidesk-agent.env
  echo "==> Generated new agent token in /etc/pidesk-agent.env (chmod 640, root:pidesk-agent)."
else
  chown root:pidesk-agent /etc/pidesk-agent.env
  chmod 0640 /etc/pidesk-agent.env
  echo "==> Keeping existing /etc/pidesk-agent.env."
fi

systemctl daemon-reload
systemctl enable pidesk-agent.service
systemctl restart pidesk-agent.service

BIND_VAL="$(sed -n 's/^PIDESK_AGENT_BIND=//p' /etc/pidesk-agent.env 2>/dev/null | head -n1 || true)"
if [[ -z "$BIND_VAL" ]]; then
  BIND_VAL="127.0.0.1:9443"
fi
HEALTH_PORT="${BIND_VAL##*:}"
HEALTH_HOST="${BIND_VAL%:*}"
if [[ -z "$HEALTH_PORT" || ! "$HEALTH_PORT" =~ ^[0-9]+$ ]]; then
  HEALTH_PORT="9443"
fi
case "$HEALTH_HOST" in
  ""|"0.0.0.0") HEALTH_HOST="127.0.0.1" ;;
  "::"|"[::]"|"::1"|"[::1]") HEALTH_HOST="[::1]" ;;
esac
for _ in $(seq 1 20); do
  if curl -fsS --max-time 1 "http://${HEALTH_HOST}:${HEALTH_PORT}/api/v1/health" >/dev/null 2>&1; then
    break
  fi
  sleep 0.25
done

echo "==> Pi-Agent ${VERSION} installed and running!"
echo "    Optional: to allow Docker stats/container inspection, run:"
echo "      sudo usermod -aG docker pidesk-agent && sudo systemctl restart pidesk-agent"
