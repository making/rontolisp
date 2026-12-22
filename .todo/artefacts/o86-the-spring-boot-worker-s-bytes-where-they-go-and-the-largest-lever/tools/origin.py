#!/usr/bin/env python3
"""origin.py FUNCS [DETAIL]: a module's code by origin, from its `[func-size]` lines.

FUNCS: the lines `-Drontolisp.wasm.debug-func-sizes=true` prints (`[func-size] BYTES<TAB>INDEX<TAB>NAME`).
A row an origin: the functions, their bodies' bytes, the share. A lambda is its owner's.
With DETAIL (an origin's name, or `all`), the 40 largest functions of it.
"""
import re
import sys
from collections import defaultdict

JAVA_ORIGINS = [
    ('com.example.', 'the program (com.example, AOT output included)'),
    ('org.springframework.boot.', 'Spring Boot'),
    ('org.springframework.asm.', 'Spring Framework: ASM (spring-core)'),
    ('org.springframework.cglib.', 'Spring Framework: CGLIB (spring-core)'),
    ('org.springframework.objenesis.', 'Spring Framework: objenesis (spring-core)'),
    ('org.springframework.expression.', 'Spring Framework: SpEL'),
    ('org.springframework.aop.', 'Spring Framework: aop'),
    ('org.aopalliance.', 'Spring Framework: aop'),
    ('org.springframework.beans.', 'Spring Framework: beans'),
    ('org.springframework.context.', 'Spring Framework: context'),
    ('org.springframework.scheduling.', 'Spring Framework: context'),
    ('org.springframework.stereotype.', 'Spring Framework: context'),
    ('org.springframework.validation.', 'Spring Framework: context'),
    ('org.springframework.format.', 'Spring Framework: context'),
    ('org.springframework.ui.', 'Spring Framework: context'),
    ('org.springframework.jmx.', 'Spring Framework: context'),
    ('org.springframework.cache.', 'Spring Framework: context'),
    ('org.springframework.web.servlet.', 'Spring Framework: webmvc'),
    ('org.springframework.web.', 'Spring Framework: web'),
    ('org.springframework.http.', 'Spring Framework: web'),
    ('org.springframework.', 'Spring Framework: core'),
    ('tools.jackson.', 'Jackson'),
    ('com.fasterxml.jackson.', 'Jackson'),
    ('ch.qos.logback.', 'logback'),
    ('org.slf4j.', 'slf4j, log4j-api, commons-logging'),
    ('org.apache.logging.', 'slf4j, log4j-api, commons-logging'),
    ('org.apache.commons.logging.', 'slf4j, log4j-api, commons-logging'),
    ('io.micrometer.', 'micrometer'),
    ('jakarta.servlet.', 'jakarta.servlet API'),
    ('jakarta.annotation.', 'jakarta.annotation, jspecify'),
    ('org.jspecify.', 'jakarta.annotation, jspecify'),
    ('am.ik.servlet.', 'servlet-httpserver (the container and its Boot starter)'),
    ('am.ik.', 'other am.ik'),
    ('rontolisp.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('java.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('javax.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('jdk.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('sun.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('com.sun.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
    ('ch.randelshofer.', 'the Java library subset (java.*, jdk.*, rontolisp.internal)'),
]

JAVA = 'the Java library subset (java.*, jdk.*, rontolisp.internal)'
TABLES = 'reflection tables (%class-*, %jdk-*, $Annotations, $Members)'
OBJECT = 'Object dispatchers (%string, %equals, %hash)'
DISPATCH = 'run time: funcall dispatch (_dispatch_*, pages)'
RUNTIME = 'run time: kernel (FUNC_*, unnamed _func_N)'
LISP = 'run time: Lisp libraries (RONTOLISP::, %JAVA-*, regex, format)'
IMAGE = 'run time: the start-up image decoder and its makers'
TOP = 'top-level chunks and quoted-data builders'
APPENDED = 'pass-made shared bodies (_appended_*: outlined runs, merged bodies)'
VIRTUAL = 'virtual dispatchers (%v) and interface tables'


def origin(name):
    owner = name
    while True:
        m = re.match(r'^_lambda_\d+ in (.*)$', owner)
        if not m:
            break
        owner = m.group(1)
    if owner.startswith('the top level'):
        return TOP
    if re.search(r'\$(Annotations|Members)\.', owner) or owner.startswith(('%class-', '%jdk-', '%method-default', '%java-text-sparse')):
        return TABLES
    if owner in ('%string', '%equals', '%hash') or re.match(r'^%(string|equals|hash)%', owner):
        return OBJECT
    for prefix, label in JAVA_ORIGINS:
        if owner.startswith(prefix):
            return label
    if owner.startswith('_dispatch'):
        return DISPATCH
    if owner.startswith('_appended_'):
        return APPENDED
    if owner.startswith(('_toplevel_chunk', '_quoted_build', '_lit_init', '_start')):
        return TOP
    low = owner.lower()
    if 'startup' in low:
        return IMAGE
    if owner.startswith(('FUNC_', '_func_', '_funcref')):
        return RUNTIME
    if owner.startswith(('RONTOLISP:', 'rontolisp:', '%', 'CL-USER::', 'COMMON-LISP', 'REGEX', 'URI')):
        return LISP
    # a java.lang class is printed with no package: Class.forName(String), Thread?, Iterable%is
    if re.match(r'^[A-Z][A-Za-z0-9]*[a-z][A-Za-z0-9]*([.?%(]|$)', owner):
        return JAVA
    # a Common Lisp function of the run time, in capitals; a lambda no owner is recorded for
    if re.match(r'^[A-Z*+/<>=-][A-Z0-9*+/<>=-]*$', owner) or re.match(r'^_lambda_\d+$', owner) or owner == 'the top level':
        return LISP
    return 'other: ' + re.split(r'[.(: ]', owner)[0][:30]


def main():
    path = sys.argv[1]
    detail = sys.argv[2] if len(sys.argv) > 2 else None
    count = defaultdict(int)
    size = defaultdict(int)
    rows = defaultdict(list)
    total = 0
    n = 0
    for line in open(path, encoding='utf-8', errors='replace'):
        if not line.startswith('[func-size] '):
            continue
        body = line[len('[func-size] '):].rstrip('\n')
        if body.startswith('total'):
            continue
        b, index, name = body.split('\t', 2)
        b = int(b)
        o = origin(name)
        count[o] += 1
        size[o] += b
        rows[o].append((b, name))
        total += b
        n += 1
    print(f'{"origin":<70} {"functions":>9} {"bytes":>10} {"share":>7}')
    for o, b in sorted(size.items(), key=lambda kv: -kv[1]):
        print(f'{o:<70} {count[o]:>9,} {b:>10,} {100.0 * b / total:6.2f}%')
    print(f'{"total":<70} {n:>9,} {total:>10,}')
    if detail:
        for o in rows:
            if detail == 'all' or detail in o:
                print()
                print(o)
                for b, name in sorted(rows[o], reverse=True)[:40]:
                    print(f'  {b:>8,}  {name[:150]}')


if __name__ == '__main__':
    main()
