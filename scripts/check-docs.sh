#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
for heading in Setup Build Tests 'Privacy and pairing' 'Network troubleshooting'; do
  if ! grep -Fxq "## $heading" README.md; then
    printf 'Missing README section %s\n' "$heading" >&2
    exit 1
  fi
done
if ! grep -Fq 'The pairing code does not authenticate the transport.' SECURITY.md; then
  printf '%s\n' 'Missing pairing transport boundary in SECURITY.md' >&2
  exit 1
fi
