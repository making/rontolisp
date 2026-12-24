# wsample.py OUT.txt PERIOD_MS CWASM -- wasmtime run --allow-precompiled CWASM ...
# Run the command as a child, ptrace-sample its running threads every PERIOD_MS: rip, the rbp
# chain and (when the chain names no frame of the precompiled module) a scan of the stack for
# the first return address into the module's text. One line per sample:
#   <leaf kind> \t <leaf symbol> \t <leaf text offset hex or -> \t <wasm frames, innermost first, ';'-separated>
# Kinds: W (leaf in the module's machine code), H (leaf in the host: wasmtime, libc, kernel entry).
import ctypes, os, sys, time, subprocess, bisect, signal, struct

out_path, period_ms, cwasm = sys.argv[1], float(sys.argv[2]), os.path.realpath(sys.argv[3])
cmd = sys.argv[sys.argv.index('--') + 1:]

libc = ctypes.CDLL(None, use_errno=True)
libc.ptrace.argtypes = [ctypes.c_long, ctypes.c_long, ctypes.c_void_p, ctypes.c_void_p]
libc.ptrace.restype = ctypes.c_long
PTRACE_CONT, PTRACE_GETREGS, PTRACE_SEIZE, PTRACE_INTERRUPT = 7, 12, 0x4206, 0x4207
WALL = 0x40000000


class Regs(ctypes.Structure):
    _fields_ = [(n, ctypes.c_ulonglong) for n in (
        'r15 r14 r13 r12 rbp rbx r11 r10 r9 r8 rax rcx rdx rsi rdi orig_rax rip cs eflags rsp ss '
        'fs_base gs_base ds es fs gs').split()]


def symtab(path, demangle=True):
    args = ['nm', '--defined-only', path]
    if demangle:
        args.insert(1, '-C')
    out = subprocess.run(args, capture_output=True, text=True).stdout
    syms = []
    for line in out.splitlines():
        parts = line.split(' ', 2)
        if len(parts) == 3 and parts[1] in 'tTwW':
            try:
                syms.append((int(parts[0], 16), parts[2]))
            except ValueError:
                pass
    syms.sort()
    return [a for a, _ in syms], [n for _, n in syms]


def text_offset(path):
    out = subprocess.run(['readelf', '-SW', path], capture_output=True, text=True).stdout
    for line in out.splitlines():
        if ' .text ' in line:
            parts = line.split()
            i = parts.index('.text')
            return int(parts[i + 3], 16), int(parts[i + 4], 16)
    raise SystemExit('no .text in ' + path)


def main():
    text_off, text_size = text_offset(cwasm)
    waddrs, wnames = symtab(cwasm, demangle=False)
    p = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    pid = p.pid
    seized = set()
    mem = None
    maps = []

    def read_maps():
        found = []
        try:
            for line in open(f'/proc/{pid}/maps'):
                parts = line.split()
                lo, hi = (int(x, 16) for x in parts[0].split('-'))
                found.append((lo, hi, int(parts[2], 16), parts[5] if len(parts) > 5 else '[anon]', parts[1]))
        except Exception:
            return
        if found:
            maps[:] = found

    def seize_new():
        try:
            tids = [int(t) for t in os.listdir(f'/proc/{pid}/task')]
        except Exception:
            return
        for t in tids:
            if t not in seized:
                if libc.ptrace(PTRACE_SEIZE, t, None, None) == 0:
                    seized.add(t)

    def state(t):
        try:
            s = open(f'/proc/{pid}/task/{t}/stat').read()
            return s[s.rindex(')') + 2]
        except Exception:
            return '?'

    samples = []
    regs = Regs()
    next_t = time.perf_counter() + period_ms / 1000
    tick = 0
    while p.poll() is None:
        # reap pending stops of any seized thread (signals, exits)
        try:
            while True:
                r, status = os.waitpid(-1, WALL | os.WNOHANG)
                if r == 0:
                    break
                if os.WIFSTOPPED(status):
                    sig = os.WSTOPSIG(status)
                    event = status >> 16
                    libc.ptrace(PTRACE_CONT, r, None, ctypes.c_void_p(0 if event or sig == signal.SIGTRAP else sig))
                elif r in seized:
                    seized.discard(r)
        except ChildProcessError:
            pass
        now = time.perf_counter()
        if now < next_t:
            time.sleep(0.0001)
            continue
        next_t += period_ms / 1000
        if tick % 50 == 0:
            seize_new()
            read_maps()
            if mem is None:
                try:
                    mem = os.open(f'/proc/{pid}/mem', os.O_RDONLY)
                except Exception:
                    mem = None
        tick += 1
        if mem is None:
            continue
        for t in list(seized):
            if state(t) != 'R':
                continue
            if libc.ptrace(PTRACE_INTERRUPT, t, None, None) != 0:
                seized.discard(t)
                continue
            try:
                r, status = os.waitpid(t, WALL)
            except ChildProcessError:
                seized.discard(t)
                continue
            if not os.WIFSTOPPED(status):
                seized.discard(t)
                continue
            sig = os.WSTOPSIG(status)
            event = status >> 16
            if libc.ptrace(PTRACE_GETREGS, t, None, ctypes.byref(regs)) == 0:
                frames = [regs.rip]
                bp = regs.rbp
                for _ in range(64):
                    if bp <= 0 or bp >= 1 << 47:
                        break
                    try:
                        data = os.pread(mem, 16, bp)
                    except OSError:
                        break
                    if len(data) < 16:
                        break
                    nbp, ret = struct.unpack('<QQ', data)
                    if ret == 0:
                        break
                    frames.append(ret)
                    if nbp <= bp:
                        break
                    bp = nbp
                try:
                    stack = os.pread(mem, 8 * 768, regs.rsp) if 0 < regs.rsp < 1 << 47 else b''
                except OSError:
                    stack = b''
                samples.append((frames, stack))
            libc.ptrace(PTRACE_CONT, t, None, ctypes.c_void_p(0 if event or sig == signal.SIGTRAP else sig))
    p.wait()
    sys.stderr.write(f'samples {len(samples)} exit {p.returncode}\n')

    wlo = whi = None
    for lo, hi, off, path, perm in maps:
        if os.path.realpath(path) == cwasm and 'x' in perm:
            # text-relative address of pc: pc - lo + off - text_off
            wlo, whi, woff = lo, hi, off
    if wlo is None:
        sys.stderr.write('the module text is not a file mapping; no wasm symbols\n')

    def wasm_rel(pc):
        if wlo is not None and wlo <= pc < whi:
            return pc - wlo + woff - text_off
        return None

    def wasm_name(rel):
        i = bisect.bisect_right(waddrs, rel) - 1
        return wnames[i] if i >= 0 else '?'

    tabs = {}
    seg = {}

    def seg_delta(path, off):
        if path not in seg:
            out = subprocess.run(['readelf', '-lW', path], capture_output=True, text=True).stdout
            loads = []
            for line in out.splitlines():
                parts = line.split()
                if parts and parts[0] == 'LOAD':
                    loads.append((int(parts[1], 16), int(parts[2], 16)))
            seg[path] = loads
        best = 0
        for foff, vaddr in seg[path]:
            if foff <= off:
                best = vaddr - foff
        return best

    def host_name(pc):
        for lo, hi, off, path, perm in maps:
            if lo <= pc < hi:
                if path.startswith('/') and os.path.exists(path) and os.path.realpath(path) != cwasm:
                    if path not in tabs:
                        tabs[path] = symtab(path)
                    addrs, names = tabs[path]
                    va = pc - lo + off + seg_delta(path, off)
                    i = bisect.bisect_right(addrs, va) - 1
                    if i >= 0:
                        return names[i][:160]
                    return os.path.basename(path)
                return '[' + os.path.basename(path) + ']'
        return '[?]'

    with open(out_path, 'w') as f:
        for frames, stack in samples:
            rel = wasm_rel(frames[0])
            wframes = []
            for pc in frames[1:] if rel is not None else frames:
                r = wasm_rel(pc)
                if r is not None:
                    wframes.append(wasm_name(r))
            if rel is not None:
                kind, leaf, off = 'W', wasm_name(rel), f'{rel:x}'
            else:
                kind, leaf, off = 'H', host_name(frames[0]), '-'
                if not wframes:
                    for i in range(0, len(stack) - 7, 8):
                        r = wasm_rel(struct.unpack_from('<Q', stack, i)[0])
                        if r is not None:
                            wframes.append('~' + wasm_name(r))
                            if len(wframes) >= 4:
                                break
            f.write(f'{kind}\t{leaf}\t{off}\t{";".join(wframes)}\n')


main()
