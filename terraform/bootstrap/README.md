# Terraform Bootstrap

Run this script **once** before the first `terraform init`. It creates the S3 bucket that Terraform uses to store its state. Terraform locks the state with a lock file in the same bucket (`use_lockfile = true`, Terraform 1.10+), so no separate lock table is needed.

## Prerequisites

1. AWS CLI installed and configured (`aws configure`)
2. IAM user with `AdministratorAccess` policy

## Usage

```bash
# Use default region (us-east-1)
./bootstrap.sh

# Or specify a region
AWS_REGION=us-west-2 ./bootstrap.sh
```

## What it creates

- S3 bucket `memoryvault-terraform-state` (versioned, encrypted, no public access); it also holds the state lock file

## After bootstrapping

```bash
cd ../
terraform init
```
