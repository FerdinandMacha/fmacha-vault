#!/usr/bin/env bash
# build-image.sh: build the vault server container image.
# Usage: ./build-image.sh [tag]
set -euo pipefail

TAG="${1:-localhost/vault/server:latest}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "Building vault server image: $TAG"
podman build -t "$TAG" -f "$SCRIPT_DIR/Containerfile" "$SCRIPT_DIR/.."

echo ""
echo "Image built: $TAG"
echo ""
echo "To use it:"
echo "  1. Install host-side files: ./install-host.sh"
echo "  2. Run:                     vault setup"
echo "  3. Run:                     vault init <host-label>"