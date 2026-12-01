# psample.py OUT.txt PERIOD_MS THREADNAME -- java args...: run java as a child, ptrace-sample
# the first thread named THREADNAME every PERIOD_MS: rip and the rbp chain, symbolized
# against /proc/PID/maps (libjvm.so and libc by their symbol tables, anything else by mapping).
# Writes one line per sample (frames leaf first, ' ; '-separated) to OUT.txt.
import ctypes, os, sys, time, subprocess, bisect, signal, struct

out_path, period_ms, tname = sys.argv[1], float(sys.argv[2]), sys.argv[3]
cmd = sys.argv[sys.argv.index('--') + 1:]

libc = ctypes.CDLL(None, use_errno=True)
libc.ptrace.argtypes = [ctypes.c_long, ctypes.c_long, ctypes.c_void_p, ctypes.c_void_p]
libc.ptrace.restype = ctypes.c_long
PTRACE_CONT, PTRACE_GETREGS, PTRACE_DETACH, PTRACE_SEIZE, PTRACE_INTERRUPT = 7, 12, 17, 0x4206, 0x4207
WALL = 0x40000000


class Regs(ctypes.Structure):
    _fields_ = [(n, ctypes.c_ulonglong) for n in (
        'r15 r14 r13 r12 rbp rbx r11 r10 r9 r8 rax rcx rdx rsi rdi orig_rax rip cs eflags rsp ss '
        'fs_base gs_base ds es fs gs').split()]


def symtab(path):
    """(sorted addresses, names, vaddr-offset delta) of an ELF file's text symbols."""
    out = subprocess.run(['nm', '-C', '--defined-only', path], capture_output=True, text=True).stdout
    if not out.strip():
        out = subprocess.run(['nm', '-C', '-D', '--defined-only', path], capture_output=True, text=True).stdout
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


def main():
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    pid = p.pid
    tid = None
    while tid is None and p.poll() is None:
        try:
            for t in os.listdir(f'/proc/{pid}/task'):
                if int(t) != pid and open(f'/proc/{pid}/task/{t}/comm').read().strip() == tname:
                    tid = int(t)
                    break
        except Exception:
            pass
        time.sleep(0.0002)
    if tid is None:
        print('no thread', tname)
        return
    if libc.ptrace(PTRACE_SEIZE, tid, None, None) != 0:
        print('seize failed', ctypes.get_errno())
        return
    mem = os.open(f'/proc/{pid}/mem', os.O_RDONLY)
    samples = []
    regs = Regs()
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
        maps[:] = found
    read_maps()
    next_t = time.perf_counter() + period_ms / 1000
    alive = True

    def service(block):
        """Handle pending stops; return a status of a stop to sample (or None)."""
        nonlocal alive
        try:
            r, status = os.waitpid(tid, WALL | (0 if block else os.WNOHANG))
        except ChildProcessError:
            alive = False
            return None
        if r == 0:
            return None
        if os.WIFEXITED(status) or os.WIFSIGNALED(status):
            alive = False
            return None
        return status

    while alive and p.poll() is None:
        st = service(False)
        if st is not None and os.WIFSTOPPED(st):
            sig = os.WSTOPSIG(st)
            event = st >> 16
            libc.ptrace(PTRACE_CONT, tid, None, ctypes.c_void_p(0 if event or sig == signal.SIGTRAP else sig))
            continue
        now = time.perf_counter()
        if now < next_t:
            time.sleep(0.0001)
            continue
        next_t += period_ms / 1000
        if libc.ptrace(PTRACE_INTERRUPT, tid, None, None) != 0:
            break
        st = service(True)
        if st is None:
            break
        if not os.WIFSTOPPED(st):
            continue
        sig = os.WSTOPSIG(st)
        event = st >> 16
        libc.ptrace(PTRACE_GETREGS, tid, None, ctypes.byref(regs))
        frames = [regs.rip]
        bp = regs.rbp
        for _ in range(48):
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
        samples.append(frames)
        if len(samples) % 100 == 1:
            read_maps()
        libc.ptrace(PTRACE_CONT, tid, None, ctypes.c_void_p(0 if event or sig == signal.SIGTRAP else sig))
    p.wait()
    print('samples', len(samples), 'exit', p.returncode)
    tabs = {}

    def name(pc):
        for lo, hi, off, path, perm in maps:
            if lo <= pc < hi:
                if path.endswith('.so') or '.so.' in path:
                    if path not in tabs:
                        tabs[path] = symtab(path)
                        # the delta between a file offset and its vaddr in the executable segment
                    addrs, names = tabs[path]
                    # assume vaddr == file offset + (segment vaddr - segment offset): read the
                    # program headers once
                    delta = seg_delta(path, off)
                    va = pc - lo + off + delta
                    i = bisect.bisect_right(addrs, va) - 1
                    if i >= 0:
                        return names[i].split('(')[0] if len(names[i]) < 400 else names[i][:200]
                    return os.path.basename(path)
                return '[' + os.path.basename(path) + ']'
        return '[?]'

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

    with open(out_path, 'w') as f:
        for frames in samples:
            f.write(' ; '.join(name(pc) for pc in frames) + '\n')


main()
