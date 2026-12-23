#!/usr/bin/env bash
# workers.sh OUTDIR CLASSPATH [NAME...]: the census's Workers and components compiled with the
# compiler of CLASSPATH into OUTDIR/<name>, two at a time; the Boot Worker is compiled apart.
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
out=$1; cp=$2; shift 2
names=("$@")
[ ${#names[@]} -eq 0 ] && names=(boot-component rest rest-component client mvcfn-spring hello-mvcfn hello-mvcfn-component hello-servlet hello-clack hello-ningle hello-tiny-routes)
one() {
  case $1 in
    boot) $S/tools/recompile.sh $cp $S/ex/spring-boot-webmvc worker $out/boot ;;
    boot-component) $S/tools/recompile.sh $cp $S/ex/spring-boot-webmvc spring-boot-webmvc $out/boot-component ;;
    rest) $S/tools/recompile.sh $cp $S/ex/rest-controller worker $out/rest ;;
    rest-component) $S/tools/recompile.sh $cp $S/ex/rest-controller rest-controller $out/rest-component ;;
    client) $S/tools/recompile.sh $cp $S/ex/spring-boot-rest-client worker $out/client ;;
    mvcfn-spring) $S/tools/recompile.sh $cp $S/ex-spring/mvcfn mvcfn $out/mvcfn-spring component=false noWasi=true optimize=closed hostOutput=true emitWorkerEntry=true ;;
    hello-mvcfn) $S/tools/recompile.sh $cp $S/ex-spring/hello-mvcfn worker $out/hello-mvcfn ;;
    hello-mvcfn-component) $S/tools/recompile.sh $cp $S/ex-spring/hello-mvcfn hello-mvcfn $out/hello-mvcfn-component ;;
    hello-servlet) $S/tools/servlet.sh $cp $out/hello-servlet ;;
    hello-clack|hello-ningle|hello-tiny-routes) $S/tools/lispworker.sh $out $cp $1 ;;
  esac
}
export -f one
export S out cp
printf '%s\n' "${names[@]}" | xargs -P ${JOBS:-2} -I{} bash -c 'one {}' 2>&1
