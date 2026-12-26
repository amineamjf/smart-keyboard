#!/bin/sh
# Refuse la construction si des tests de protection ont ete supprimes ou desactives.
set -e
dir=app/src/test/java
min=$(cat ci/min-tests.txt)
n=$(grep -rho '@Test' "$dir" | wc -l)
echo "tests declares: $n (minimum: $min)"
[ "$n" -ge "$min" ] || { echo "ERREUR: des tests ont ete supprimes"; exit 1; }
if grep -rn '@Ignore' "$dir"; then echo "ERREUR: test desactive (@Ignore)"; exit 1; fi
