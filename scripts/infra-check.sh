#!/usr/bin/env bash
# Read-only infrastructure check. Never changes AWS.
#   1. Drift: does what is running in AWS match the Terraform code?
#      (terraform plan -detailed-exitcode; uses your local terraform.tfvars)
#   2. Health: does the live site pass the smoke test?
#
# Run it from your machine before a release or after infra work. It replaces the
# old destroy-and-rebuild workflow, which ran against prod because there is no
# separate environment. Never add `terraform apply` or `destroy` here.
#
# Usage: ./scripts/infra-check.sh [base-url]   (default https://mem-vault.com)
# Exit:  0 = no drift and smoke test passed, 1 = anything else.
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TF_DIR="$REPO_ROOT/terraform"
BASE_URL="${1:-https://mem-vault.com}"

if [ ! -f "$TF_DIR/terraform.tfvars" ]; then
  echo "terraform/terraform.tfvars not found; the drift check needs your prod variables." >&2
  exit 1
fi

echo "=== Drift check: terraform plan (read-only) ==="
# -input=false: fail on a missing variable instead of prompting.
# -detailed-exitcode: 0 = no changes, 1 = error, 2 = changes pending.
terraform -chdir="$TF_DIR" plan -input=false -detailed-exitcode -compact-warnings
plan_status=$?

case "$plan_status" in
  0) drift="none" ;;
  2) drift="FOUND" ;;
  *) drift="ERROR" ;;
esac

echo ""
"$REPO_ROOT/scripts/smoke-test.sh" "$BASE_URL"
smoke_status=$?

echo ""
echo "=== Infra check summary ==="
case "$drift" in
  none)  echo "  Drift:      none (AWS matches the Terraform code)" ;;
  FOUND) echo "  Drift:      FOUND (see the plan above; review before any apply)" ;;
  ERROR) echo "  Drift:      plan FAILED (see the error above)" ;;
esac
if [ "$smoke_status" -eq 0 ]; then
  echo "  Smoke test: passed"
else
  echo "  Smoke test: FAILED"
fi

[ "$drift" = "none" ] && [ "$smoke_status" -eq 0 ]
