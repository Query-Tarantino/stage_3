#!/usr/bin/env bash
source "$(dirname "$0")/lib.sh"

run_recovery recover_from_crash crawler:after-datalake-write
