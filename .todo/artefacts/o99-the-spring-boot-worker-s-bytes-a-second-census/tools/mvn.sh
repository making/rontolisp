#!/usr/bin/env bash
# mvn.sh ARGS...: the checkout's Maven wrapper on a private local repository under $O99,
# reading everything else from the shared one (never written).
exec "${CHECKOUT:?the checkout}/mvnw" \
  -Dmaven.repo.local="${O99:?the scratch directory}/repo" \
  -Dmaven.repo.local.tail=$HOME/.m2/repository \
  -Dmaven.repo.local.tail.ignoreAvailability=true "$@"
