#!/usr/bin/env bash
# What a computed resource name finds under Oracle GraalVM native-image 25.0.5.1 for each
# glob of reachability-metadata.json's "resources" section. Run from an empty directory:
#   bash run.sh /path/to/this/directory > run.out
# Each case gets a directory of its own: the resources, one metadata file, the executable
# `native-image -cp classes:res p.ProbeN` makes, and what it prints (or why the build was
# refused).
set -u
here="$1"
mkdir -p src/p classes
cp "$here"/Probe.java "$here"/Probe2.java "$here"/Probe3.java src/p/
javac -d classes src/p/*.java
layout() {
  mkdir -p res/g1/s res/g2/s/t res/g3/s res/g4 res/g5/dir/in res/u res/p res/g6 res/g7/a/b \
    res/h1/b res/h1/x/y res/h2 res/h3/d1 res/h4 res/h5/q res/ab
  for f in g1/a.txt g1/b.md g1/s/c.txt g2/a.txt g2/s/b.txt g2/s/t/c.txt g3/x.txt g3/s/x.txt x.txt 'g4/a*b.txt' \
    g4/aXb.txt g5/dir/in/f.txt g5/dir/f.txt u/z.txt p/k.txt k2.txt p/k3.txt g6/y.txt g7/a/b/z.txt h1/b.txt \
    h1/b/b.txt h1/x/y/b.txt h2/.txt h2/t.txt h3/d1/f.txt 'h4/a?c.txt' h4/abc.txt h5/q/r.txt top.txt ab/c.txt \
    a.txt b.txt abc.txt '[ab].txt' '{a,b}.txt' 'x\y.txt'; do
    printf '%s\n' "$f" > "res/$f"
  done
}
n=0
probe() { # main entry...
  local main="$1"; shift
  n=$((n + 1))
  mkdir "case-$n"
  (
    cd "case-$n" || exit 1
    layout
    mkdir -p res/META-INF/native-image/probe/probe
    local entries="" sep=""
    for e in "$@"; do entries="$entries$sep { $e }"; sep=","; done
    printf '{ "resources": [%s ] }\n' "$entries" > res/META-INF/native-image/probe/probe/reachability-metadata.json
    echo "== $main:$entries"
    if native-image -cp ../classes:res -o out p."$main" </dev/null > build.log 2>&1; then
      ./out
    else
      grep -i 'Pattern' build.log
    fi
    if [[ "$n" == 1 || "$n" == 2 || "$n" == 10 ]]; then
      echo "-- the JDK"
      java -cp ../classes:res p."$main" </dev/null
    fi
  )
}
probe Probe '"glob": "g1/*.txt"' '"glob": "g2/**"' '"glob": "**/x.txt"' '"glob": "g4/a\\*b.txt"' \
  '"glob": "g5/dir"' '"glob": "g6/y.txt", "condition": { "typeReached": "p.Never" }' '"glob": "g7/*/b/z.txt"'
probe Probe2 '"glob": "h1/**/b.txt"' '"glob": "h2/*.txt"' '"glob": "h3/*"' '"glob": "h5/**/r.txt"'
for g in '**' 'h1/**' 'h1//b.txt' '/top.txt' 'h1/' 'h4/a?c.txt' 'h1/***/b.txt'; do
  probe Probe2 "\"glob\": \"$g\""
done
for g in 'a**' '**.txt' '[ab].txt' '{a,b}.txt' 'x\\y.txt' 'a*'; do
  probe Probe3 "\"glob\": \"$g\""
done
