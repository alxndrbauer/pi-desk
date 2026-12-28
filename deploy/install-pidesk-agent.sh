#!/usr/bin/env bash
set -euo pipefail

REPO="alxndrbauer/pi-desk"
VERSION=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version)
      VERSION="${2:-}"
      shift 2
      ;;
    *)
      echo "Usage: $0 [--version vX.Y.Z]" >&2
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
  VERSION="$(curl -fsSL "https://api.github.com/repos/${REPO}/releases/latest" | sed -nE 's/.*"tag_name":[[:space:]]*"([^"]+)".*/\1/p' | head -n1)"
  if [[ -z "$VERSION" ]]; then
    echo "Failed to resolve latest release tag from GitHub." >&2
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

if id -u pi >/dev/null 2>&1; then
  mkdir -p /var/lib/pidesk-agent
  chown pi:pi /var/lib/pidesk-agent
else
  mkdir -p /var/lib/pidesk-agent
fi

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
  chmod 0600 /etc/pidesk-agent.env
  echo "==> Generated new agent token in /etc/pidesk-agent.env (chmod 600)."
else
  echo "==> Keeping existing /etc/pidesk-agent.env."
fi

systemctl daemon-reload
systemctl enable pidesk-agent.service
systemctl restart pidesk-agent.service

echo "==> Pi-Agent ${VERSION} installed and running!"
