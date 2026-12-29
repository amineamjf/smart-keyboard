#!/bin/sh
# Rend la fin du journal visible en annotation
sh -x ci/update-test.sh > t.log 2>&1
rc=$?
if [ $rc -ne 0 ]; then echo "::error title=update-test::$(tail -n 25 t.log | tr '\n' '~')"; fi
cat t.log
exit $rc
