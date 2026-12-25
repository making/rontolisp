#!/bin/bash
# run.sh CLASSES: HostZone under each name a host can give, and on a host with neither TZ nor /etc/localtime
cls=$1
J=$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")
for tz in nosuch :nosuch /nosuch/file Nowhere/Here UTC0 Z UTC GMT GMT0 Etc/UTC; do
  echo "TZ=$tz"; TZ=$tz timeout 60 java -Duser.language=en -Duser.country=US -cp "$cls" HostZone </dev/null
done
echo "no TZ, an empty /etc"
env -u TZ timeout 60 bwrap --ro-bind / / --tmpfs /etc --dev /dev --proc /proc "$J/bin/java" -Duser.language=en -Duser.country=US -cp "$cls" HostZone </dev/null
