#!/usr/bin/env bash
set -euo pipefail

REPO="alxndrbauer/pi-desk"
VERSION=""
ENABLE_DOCKER=0
GRANT_USER=""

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
    --grant-user)
      if [[ $# -lt 2 || -z "${2:-}" || ! "${2:-}" =~ ^[a-z_][a-z0-9_-]*$ ]]; then
        echo "Invalid or missing value for --grant-user" >&2
        exit 1
      fi
      GRANT_USER="$2"
      shift 2
      ;;
    *)
      echo "Usage: $0 [--version vX.Y.Z] [--enable-docker] [--grant-user USER]" >&2
      exit 1
      ;;
  esac
done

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
  VERSION="$(curl -fsSL "https://api.github.com/repos/${REPO}/releases/latest" 2>/dev/null | sed -nE 's/.*"tag_name":[[:space:]]*"([^"]+)".*/\1/p' | head -n1 || true)"
  if [[ -z "$VERSION" ]]; then
    VERSION="$(curl -fsSL "https://api.github.com/repos/${REPO}/releases?per_page=1" | sed -nE 's/.*"tag_name":[[:space:]]*"([^"]+)".*/\1/p' | head -n1 || true)"
  fi
  if [[ -z "$VERSION" ]]; then
    echo "Failed to resolve release tag from GitHub. Pass --version vX.Y.Z explicitly." >&2
    exit 1
  fi
fi

ASSET="pidesk-agent-linux-${ARCH}.tar.gz"
BASE_URL="https://github.com/${REPO}/releases/download/${VERSION}"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "==> Downloading ${ASSET} (${VERSION})..."
curl -fsSL "${BASE_URL}/${ASSET}" -o "${TMP_DIR}/${ASSET}"
curl -fsSL "${BASE_URL}/SHA256SUMS.txt" -o "${TMP_DIR}/SHA256SUMS.txt"

echo "==> Verifying SHA-256 checksum..."
(cd "$TMP_DIR" && grep " ${ASSET}\$" SHA256SUMS.txt | sha256sum -c -)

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
  umask 077
  cat > /etc/pidesk-agent.env <<EOF
PIDESK_AGENT_BIND=127.0.0.1:9443
PIDESK_AGENT_TOKEN=${TOKEN}
EOF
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

echo "==> Pi-Agent ${VERSION} installed and running!"
echo "    Optional: to allow Docker stats/container inspection, run:"
echo "      sudo usermod -aG docker pidesk-agent && sudo systemctl restart pidesk-agent"
