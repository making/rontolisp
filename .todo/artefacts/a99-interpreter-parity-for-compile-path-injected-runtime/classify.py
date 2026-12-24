import sys, json
cls={}
for line in open(sys.argv[1]):
    i,_,js=line.partition(' ')
    try: r=json.loads(js)
    except Exception: continue
    if r['direct']!=0: k='0 not standalone'
    elif r['dump']!=0: k='1 dump fails'
    else:
        interp = r.get('rerun_same')
        if r.get('jvm0c')!=0: jv=None
        else: jv = r.get('jvm_same_j0')
        if interp and jv: k='2 OK standalone'
        elif (not interp) and jv: k='3 INTERP-ONLY'
        elif interp and jv is False: k='4 JVM-only' + (' (dump does not compile)' if r.get('jvmc')!=0 else '')
        elif jv is None: k='6 source does not compile on JVM / interp ' + ('same' if interp else 'differs')
        else: k='5 both differ' + (' (dump does not compile)' if r.get('jvmc')!=0 else '')
    cls.setdefault(k,[]).append((int(i),r['name']))
for k in sorted(cls):
    print(k, len(cls[k]))
    print('    ', '; '.join('%d %s' % x for x in cls[k]))
