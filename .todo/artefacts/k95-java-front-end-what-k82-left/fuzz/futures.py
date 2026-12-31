# futures.py SEED PROGRAMS TESTS OUT: threads whose outcome the order of their turns does not change -- chains of a CompletableFuture composed at
# random, some of them failing, on no executor and on a pool; the tasks of an executor and what their futures say; values handed on through latches,
# barriers, queues, conditions, exchangers and phasers; the state, the name and the interrupt of a thread -- for tidy.py and Four.java. What a test logs
# is logged by one chain alone.
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
T = ['Integer', 'String', 'List<Integer>', 'Long']
def value(t):
    if t == 'Integer': return str(pick([0, 1, 2, 3, 5, 8, 42, -4]))
    if t == 'String': return pick(['"a"', '"bb"', '"ccc"', '"zz"', '""'])
    if t == 'Long': return pick(['3L', '-1L', '5000000000L'])
    return 'List.of(%s)' % ', '.join(value('Integer') for _ in range(pick([1, 2, 3])))
def fn(x, t, to):
    if to == 'String': return pick(['"s" + %s', 'String.valueOf(%s)', '%s.toString()', '%s + "!"']) % x
    if to == 'Integer': return {'Integer': pick(['%s + 1', '%s * %s', '-%s']).replace('%s', x), 'String': x + '.length()', 'Long': x + '.intValue()', 'List<Integer>': pick([x + '.size()', x + '.get(0)', x + '.stream().mapToInt(n -> n).sum()'])}[t]
    if to == 'Long': return '(long) (%s)' % fn(x, t, 'Integer')
    return {'List<Integer>': x + '.reversed()'}.get(t, 'List.of(%s, 7)' % fn(x, t, 'Integer'))
MSG = ['"m1"', '"no"', 'null', '"x y"']
def boom(): return pick(['G.fail(%s)', 'G.state(%s)', 'G.wrapped(%s)', 'G.checked(%s)']) % pick(MSG)
class E:
    k = 0
    def v(self): self.k += 1; return 'x%d' % self.k
    def pool(self): return pick(['', '', ', G.POOL', ', Runnable::run'])
    def source(self, t):
        v = value(t)
        return pick(['CompletableFuture.completedFuture(%s)' % v, 'CompletableFuture.supplyAsync(() -> %s%s)' % (v, self.pool()), 'G.later(%s)' % v, 'CompletableFuture.completedStage(%s).toCompletableFuture()' % v, 'CompletableFuture.supplyAsync(() -> %s, CompletableFuture.delayedExecutor(1, TimeUnit.MILLISECONDS))' % v,
                     'CompletableFuture.<%s>failedFuture(new IllegalStateException(%s))' % (t, pick(MSG)), 'CompletableFuture.<%s>supplyAsync(() -> %s%s)' % (t, boom(), self.pool()), 'G.<%s>broken(%s)' % (t, pick(MSG)), 'new CompletableFuture<%s>().completeAsync(() -> %s)' % (t, v), 'CompletableFuture.runAsync(() -> { }%s).thenApply(%s -> %s)' % (self.pool(), self.v(), v)])
    def cf(self, t, d, log):
        """a future of a t, a chain of up to d stages; `log`: whether it may log"""
        s, u = None, pick(T) if d > 0 else t
        s = self.source(u)
        for i in range(d):
            to = t if i == d - 1 else pick(T)
            s = self.stage(s, u, to, log); u = to
        return s
    def lam(self, u, to, log):
        x = self.v()
        if chance(0.12): return '%s -> %s' % (x, boom())
        if chance(0.12): return '%s -> { if (%s.hashCode() %% 2 == 0) throw new IllegalArgumentException("even " + %s); return %s; }' % (x, x, x, fn(x, u, to))
        if log and chance(0.2): return '%s -> G.note("f" + %s, %s)' % (x, x, fn(x, u, to))
        return '%s -> %s' % (x, fn(x, u, to))
    def stage(self, s, u, to, log):
        a, b = self.v(), self.v()
        w = pick(T)
        asy = pick(['', '', 'Async'])
        p = self.pool() if asy else ''
        c = R.randrange(24)
        if c < 5: return s + '.thenApply%s(%s%s)' % (asy, self.lam(u, to, log), p)
        if c < 7: return s + '.thenCompose%s(%s -> %s%s)' % (asy, a, 'CompletableFuture.supplyAsync(() -> %s)' % fn(a, u, to) if chance(0.6) else self.cf(to, 1, False), p)
        if c < 9: return s + '.thenCombine%s(%s, (%s, %s) -> %s%s)' % (asy, self.cf(w, pick([0, 1]), False), a, b, fn(a, u, to) if chance(0.5) else fn(b, w, to), p)
        if c < 12: return s + '.handle%s((%s, e) -> e == null ? %s : %s%s)' % (asy, a, fn(a, u, to), {'String': 'G.cause(e)', 'Integer': 'G.cause(e).length()'}.get(to, value(to)), p)
        if c == 12: return s + '.thenAccept%s(%s -> { %s }%s).thenApply(%s -> %s)' % (asy, a, 'G.log(%s);' % a if log else '', p, b, value(to))
        if c == 13: return s + '.thenRun%s(() -> { %s }%s).thenApply(%s -> %s)' % (asy, 'G.log("ran");' if log else '', p, b, {'String': '"v" + ' + b}.get(to, value(to)))
        if c == 14: return s + '.thenAcceptBoth(%s, (%s, %s) -> { %s }).thenApply(z -> %s)' % (self.cf(w, 0, False), a, b, 'G.log(%s + "&" + %s);' % (a, b) if log else '', value(to))
        if c == 15: return s + '.runAfterBoth(%s, () -> { %s }).thenApply(z -> %s)' % (self.cf(w, 0, False), 'G.log("both");' if log else '', value(to))
        if c == 16: return s + '.applyToEither%s(new CompletableFuture<>(), %s%s)' % (asy, self.lam(u, to, log), p)
        # those that keep the type, then one that changes it
        if c < 19: s += '.whenComplete%s((%s, e) -> { %s }%s)' % (asy, a, 'G.log(%s + "/" + G.cause(e));' % a if log else pick(['', 'if (e == null) throw new IllegalStateException("w");', 'throw new IllegalStateException("w2");']), p)
        elif c == 19: s += '.exceptionally%s(e -> %s%s)' % (asy, 'G.note(G.cause(e), %s)' % value(u) if log else value(u) if chance(0.8) else boom(), p)
        elif c == 20: s += '.exceptionallyCompose(e -> %s)' % self.cf(u, 0, False)
        elif c == 21: s += pick(['.copy()', '.minimalCompletionStage().toCompletableFuture()', '.toCompletableFuture()'])
        elif c == 22: s += '.orTimeout(30, TimeUnit.SECONDS)'
        else: s += '.completeOnTimeout(%s, 30, TimeUnit.SECONDS)' % value(u)
        return s if u == to else s + '.thenApply(%s -> %s)' % (b, fn(b, u, to))
    def chain(self):
        t = pick(T); s = self.cf(t, pick([0, 1, 2, 2, 3, 4]), True)
        c = R.randrange(9)
        if c < 3: return 'return G.joined(%s);' % s
        if c < 5: return 'return G.outcome(%s);' % s
        if c == 5: return 'CompletableFuture<%s> f = %s;\n        String s = G.outcome(f);\n        return s + " " + f.isDone() + f.isCompletedExceptionally() + f.isCancelled() + " " + f.state() + " " + (f.state() == Future.State.SUCCESS ? f.resultNow() : G.cause(f.exceptionNow()));' % (t, s)
        if c == 6: return 'var f = %s;\n        String s = G.joined(f);\n        return s + f.complete(%s) + f.completeExceptionally(new RuntimeException("late")) + f.cancel(false) + " " + G.joined(f) + f.getNumberOfDependents();' % (s, value(t))
        if c == 7: return 'return %s.join() + "";' % s
        return 'var f = %s;\n        G.outcome(f);\n        return f.getNow(%s) + "";' % (s, value(t))
    def many(self):
        c = R.randrange(9)
        t, u = pick(T), pick(T)
        if c == 0: return 'var f = %s;\n        var g = %s;\n        return G.joined(CompletableFuture.allOf(f, g).thenApply(v -> f.join() + "+" + g.join() + v));' % (self.cf(t, 1, False), self.cf(u, 1, False))
        if c == 1: return 'return G.joined(CompletableFuture.anyOf(%s, new CompletableFuture<String>()));' % self.cf(t, 1, False)
        if c == 2: return 'return Stream.of(%s).map(%s -> CompletableFuture.supplyAsync(() -> %s%s)).toList().stream().map(%s).collect(Collectors.joining("|"));' % (', '.join(value('Integer') for _ in range(4)), 'n', pick(['n * n', '10 / n', 'List.of(n, n)', '"n" + n']), self.pool(), 'G::joined')
        if c == 3:
            return 'CompletableFuture<%s> f = new CompletableFuture<>();\n        var g = f.%s;\n        boolean b = f.%s;\n        return b + G.joined(f) + " " + G.joined(g) + g.isCancelled() + g.isCompletedExceptionally() + f.isCancelled() + f.state() + g.state();' % (t, pick(['thenApply(%s)' % self.lam(t, u, False), 'whenComplete((v, e) -> G.log(v + G.cause(e)))', 'handle((v, e) -> v + G.cause(e))', 'exceptionally(e -> { G.log(G.cause(e)); return null; })', 'copy()']), pick(['cancel(true)', 'complete(%s)' % value(t), 'completeExceptionally(new IllegalStateException("ce"))', 'completeExceptionally(new java.io.IOException("io"))', 'complete(null)']))
        if c == 4: return 'CompletableFuture<%s> f = CompletableFuture.completedFuture(%s);\n        var g = f.thenApply(%s);\n        f.%s;\n        return G.joined(f) + G.joined(g) + f.isCompletedExceptionally();' % (t, value(t), self.lam(t, u, False), pick(['obtrudeValue(%s)' % value(t), 'obtrudeException(new IllegalStateException("ob"))']))
        if c == 5: return 'var f = new CompletableFuture<%s>().orTimeout(2, TimeUnit.MILLISECONDS).%s;\n        return G.joined(f);' % (t, pick(['thenApply(v -> v)', 'handle((v, e) -> v + G.cause(e))', 'exceptionally(e -> %s)' % value(t), 'whenComplete((v, e) -> G.log(G.cause(e)))']))
        if c == 6: return 'var f = new CompletableFuture<%s>().completeOnTimeout(%s, 2, TimeUnit.MILLISECONDS);\n        return f.isDone() + G.joined(f) + f.isDone();' % (t, value(t))
        if c == 7: return 'CompletionStage<%s> f = CompletableFuture.%s;\n        try {\n            return "" + ((CompletableFuture<%s>) f).%s;\n        } catch (UnsupportedOperationException e) {\n            return "minimal " + f.thenApply(%s).toCompletableFuture().%s;\n        }' % (t, pick(['completedStage(%s)' % value(t), 'completedFuture(%s)' % value(t)]), t, pick(['join()', 'isDone()', 'getNow(null)', 'state()']), 'v -> v', 'join()')
        return 'var f = %s;\n        var l = new ArrayList<String>();\n        for (int i = 0; i < 3; i++) { int n = i; f.whenComplete((v, e) -> l.add(n + ":" + v + G.cause(e))); }\n        return l + "";' % pick(['CompletableFuture.completedFuture(%s)' % value(t), 'CompletableFuture.failedFuture(new IllegalStateException("s"))'])
    def executor(self):
        ex = pick(['Executors.newFixedThreadPool(%d)' % pick([1, 2, 3]), 'Executors.newSingleThreadExecutor()', 'Executors.newCachedThreadPool()', 'Executors.newVirtualThreadPerTaskExecutor()', 'Executors.newScheduledThreadPool(1)', 'Executors.newWorkStealingPool()', 'new ThreadPoolExecutor(1, 2, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>())', 'new ForkJoinPool(2)'])
        t = pick(T)
        task = lambda: '() -> %s' % (value(t) if chance(0.7) else boom())
        c = R.randrange(10)
        if c == 0: b = 'List<Callable<%s>> l = List.of(%s);\n            String s = "";\n            for (Future<%s> f : ex.invokeAll(l)) s += G.outcome(f) + f.state() + f.isDone() + ";";\n            return s;' % (t, ', '.join(task() for _ in range(3)), t)
        elif c == 1: b = 'return "" + ex.invokeAny(List.<Callable<%s>>of(() -> %s, () -> %s));' % (t, value(t), boom()) if chance(0.5) else 'return "" + ex.invokeAny(List.<Callable<%s>>of(() -> G.fail("only")));' % t
        elif c == 2: b = 'Future<%s> f = ex.submit(%s);\n            return G.outcome(f) + " " + f.isDone() + f.isCancelled() + f.cancel(true) + f.state();' % (t, task().replace('() -> ', '() -> (%s) ' % t) if chance(0.5) else task().replace('G.', 'G.<%s>' % t))
        elif c == 3: b = 'Future<?> f = ex.submit(() -> { %s });\n            return G.outcome(f) + f.state();' % pick(['G.log("in");', 'throw new IllegalStateException("r");', 'if (true) { G.log("x"); return; } G.log("y");', 'Object o = List.of().get(0);'])
        elif c == 4: b = 'return G.outcome(ex.submit(() -> G.log("work"), "done"));'
        elif c == 5: b = 'AtomicInteger n = new AtomicInteger();\n            for (int i = 1; i <= %d; i++) { int k = i; ex.execute(() -> n.addAndGet(k * %d)); }\n            ex.shutdown();\n            return ex.awaitTermination(20, TimeUnit.SECONDS) + " " + n + ex.isShutdown() + ex.isTerminated();' % (pick([3, 5, 10]), pick([1, 2]))
        elif c == 6: b = 'ex.shutdown();\n            try { ex.submit(() -> 1); return "taken"; } catch (RejectedExecutionException e) { return "rejected " + ex.isShutdown(); }'
        elif c == 7: b = 'ExecutorCompletionService<%s> cs = new ExecutorCompletionService<>(ex);\n            String s = "";\n            for (int i = 0; i < 3; i++) { cs.submit(%s); s += G.outcome(cs.take()) + ";"; }\n            return s + cs.poll();' % (t, task())
        elif c == 8: b = 'CompletableFuture<%s> f = CompletableFuture.supplyAsync(%s, ex).thenApplyAsync(v -> v, ex);\n            return G.joined(f);' % (t, task())
        else: b = 'FutureTask<%s> f = new FutureTask<>(%s);\n            String s = "" + f.isDone() + f.state();\n            ex.execute(f);\n            return s + G.outcome(f) + f.state();' % (t, task())
        return 'try (ExecutorService ex = %s) {\n            %s\n        }' % (ex, b)
    def hand(self):
        n, k = pick([2, 3, 4]), pick([1, 2, 3])
        c = R.randrange(20)
        start = pick(['Thread t = new Thread(r);\n        t.start();', 'Thread t = Thread.ofVirtual().start(r);', 'Thread t = Thread.ofPlatform().daemon().start(r);', 'Thread t = Thread.startVirtualThread(r);'])
        if c == 0: return 'CountDownLatch l = new CountDownLatch(%d);\n        AtomicInteger a = new AtomicInteger();\n        for (int i = 0; i < %d; i++) { int m = i; new Thread(() -> { a.addAndGet(m * %d); l.countDown(); }).start(); }\n        l.await();\n        return a + " " + l.getCount() + l.await(1, TimeUnit.MILLISECONDS);' % (n, n, k)
        if c == 1: return 'int[] held = new int[%d];\n        CyclicBarrier b = new CyclicBarrier(%d, () -> G.log(Arrays.toString(held)));\n        List<Thread> ts = new ArrayList<>();\n        for (int i = 0; i < %d; i++) { int m = i; Thread t = new Thread(() -> { try { for (int r = 0; r < %d; r++) { held[m] += m + r; b.await(); } } catch (InterruptedException | BrokenBarrierException e) { G.log(e); } }); ts.add(t); t.start(); }\n        for (Thread t : ts) t.join();\n        return b.getNumberWaiting() + " " + b.isBroken() + b.getParties();' % (n, n, n, k)
        if c == 2:
            q = pick(['new ArrayBlockingQueue<>(%d)' % k, 'new LinkedBlockingQueue<>()', 'new LinkedBlockingQueue<>(%d)' % k, 'new SynchronousQueue<>()', 'new LinkedBlockingDeque<>(%d)' % k, 'new LinkedTransferQueue<>()'])
            return 'BlockingQueue<Integer> q = %s;\n        Runnable r = () -> { try { for (int i = 1; i <= %d; i++) q.put(i * %d); q.put(-1); } catch (InterruptedException e) { G.log(e); } };\n        %s\n        int s = 0;\n        for (int x; (x = q.take()) >= 0; ) { s += x; G.log(x); }\n        t.join();\n        return s + " " + q.size() + q.poll() + q.poll(1, TimeUnit.MILLISECONDS);' % (q, n, k, start)
        if c == 3: return 'Object lock = new Object();\n        int[] turn = {0};\n        List<Thread> ts = new ArrayList<>();\n        for (int i = 0; i < %d; i++) { int m = i; Thread t = new Thread(() -> { for (int j = 0; j < %d; j++) synchronized (lock) { while (turn[0] %% %d != m) { try { lock.wait(); } catch (InterruptedException e) { return; } } G.log("p" + m); turn[0]++; lock.notifyAll(); } }); ts.add(t); t.start(); }\n        for (Thread t : ts) t.join();\n        return "" + turn[0];' % (n, k, n)
        if c == 4: return 'ReentrantLock lock = new ReentrantLock(%s);\n        Condition c = lock.newCondition();\n        int[] turn = {0};\n        Runnable r = () -> { for (int j = 0; j < %d; j++) { lock.lock(); try { while (turn[0] != 1) c.awaitUninterruptibly(); G.log("b"); turn[0] = 0; c.signalAll(); } finally { lock.unlock(); } } };\n        %s\n        for (int j = 0; j < %d; j++) { lock.lock(); try { while (turn[0] != 0) c.await(); G.log("a"); turn[0] = 1; c.signal(); } finally { lock.unlock(); } }\n        t.join();\n        return lock.isLocked() + " " + lock.getHoldCount();' % (pick(['', 'true']), n, start, n)
        if c == 5: return 'Semaphore a = new Semaphore(1), b = new Semaphore(0);\n        Runnable r = () -> { for (int i = 0; i < %d; i++) { b.acquireUninterruptibly(); G.log("r" + i); a.release(); } };\n        %s\n        for (int i = 0; i < %d; i++) { a.acquire(); G.log("m" + i); b.release(); }\n        t.join();\n        return a.availablePermits() + " " + b.availablePermits() + b.tryAcquire() + a.tryAcquire(1, TimeUnit.MILLISECONDS);' % (n, start, n)
        if c == 6: return 'Exchanger<String> x = new Exchanger<>();\n        Runnable r = () -> { try { String s = "r"; for (int i = 0; i < %d; i++) s = x.exchange(s + i); } catch (InterruptedException e) { G.log(e); } };\n        %s\n        String s = "m";\n        for (int i = 0; i < %d; i++) s = x.exchange(s + i);\n        t.join();\n        return s;' % (n, start, n)
        if c == 7: return 'Phaser p = new Phaser(1) { @Override protected boolean onAdvance(int phase, int parties) { G.log("phase" + phase + "/" + parties); return phase >= %d || parties == 0; } };\n        for (int i = 0; i < %d; i++) { p.register(); new Thread(() -> { while (p.arriveAndAwaitAdvance() >= 0) { } }).start(); }\n        while (!p.isTerminated()) p.arriveAndAwaitAdvance();\n        return "" + p.isTerminated() + p.getRegisteredParties();' % (k, n)
        if c == 8: return 'ThreadLocal<Integer> l = ThreadLocal.withInitial(() -> %s);\n        l.set(%s);\n        InheritableThreadLocal<String> h = new InheritableThreadLocal<>() { @Override protected String childValue(String p) { return p + "c"; } };\n        h.set("h");\n        String[] seen = new String[1];\n        Runnable r = () -> { seen[0] = l.get() + h.get(); l.set(9); h.set("n"); seen[0] += l.get() + h.get(); l.remove(); seen[0] += l.get(); };\n        %s\n        t.join();\n        return seen[0] + " " + l.get() + h.get();' % (value('Integer'), value('Integer'), pick(['Thread t = new Thread(r);\n        t.start();', 'Thread t = Thread.ofPlatform().start(r);', 'Thread t = Thread.ofVirtual().start(r);']))
        if c == 9: return 'Thread t = %s;\n        String s = t.getName() + t.isAlive() + t.getState() + t.isDaemon() + t.isVirtual() + t.getPriority();\n        t.start();\n        t.join();\n        return s + " " + t.isAlive() + t.getState() + t.getName();' % pick(['new Thread(() -> G.log(Thread.currentThread().getName()), "w%d")' % n, 'Thread.ofPlatform().name("p").priority(7).unstarted(() -> G.log(Thread.currentThread().getPriority()))', 'Thread.ofVirtual().name("v-", 3).unstarted(() -> G.log(Thread.currentThread().getName() + Thread.currentThread().isDaemon()))', 'new Thread("sub") { @Override public void run() { G.log("own " + getName() + isInterrupted()); } }'])
        if c == 10: return 'CountDownLatch l = new CountDownLatch(1);\n        Runnable r = () -> { try { l.countDown(); %s; G.log("over"); } catch (InterruptedException e) { G.log("int " + Thread.currentThread().isInterrupted() + (e.getMessage() == null)); } };\n        %s\n        l.await();\n        t.interrupt();\n        t.join();\n        return t.isInterrupted() + " " + t.getState();' % (pick(['Thread.sleep(20000)', 'new CountDownLatch(1).await()', 'new Semaphore(0).acquire()', 'new ArrayBlockingQueue<Integer>(1).take()', 'TimeUnit.SECONDS.sleep(20)', 'synchronized (l) { l.wait(); }', 'new ReentrantLock().newCondition().await()'][:6]), start)
        if c == 11: return 'Thread.currentThread().interrupt();\n        String s = "" + Thread.currentThread().isInterrupted();\n        try { %s; s += "no"; } catch (InterruptedException e) { s += e.getMessage(); }\n        return s + Thread.interrupted() + Thread.interrupted();' % pick(['Thread.sleep(1)', 'new CountDownLatch(1).await()', 'new Thread(() -> { }).join()', 'new Semaphore(1).acquire()', 'new LinkedBlockingQueue<Integer>().take()', 'new CompletableFuture<Integer>().get()' if chance(0) else 'new CountDownLatch(0).await()'])
        if c == 12: return 'Thread t = new Thread(() -> { %s }, "u");\n        t.setUncaughtExceptionHandler((th, e) -> G.log(th.getName() + G.cause(e)));\n        t.start();\n        t.join();\n        return "" + t.isAlive();' % pick(['throw new IllegalStateException("un");', 'Object o = List.of().getFirst();', 'int z = 0; G.log(1 / z);', 'Object o = "s"; Integer i = (Integer) o;'])
        if c == 13: return 'class Sum extends RecursiveTask<Long> { final int a, b; Sum(int a, int b) { this.a = a; this.b = b; } @Override protected Long compute() { if (b - a <= %d) { long s = 0; for (int i = a; i < b; i++) { %s s += i; } return s; } int m = (a + b) / 2; Sum l = new Sum(a, m), r = new Sum(m, b); %s } }\n        return "" + %s;' % (pick([1, 4, 50]), pick(['', '', 'if (i == 77) throw new IllegalStateException("77");']), pick(['l.fork(); return r.compute() + l.join();', 'invokeAll(l, r); return l.join() + r.join();', 'return l.invoke() + r.invoke();', 'ForkJoinTask.invokeAll(List.of(l, r)); return l.getRawResult() + r.getRawResult();']), pick(['ForkJoinPool.commonPool().invoke(new Sum(0, 100))', 'new Sum(0, 60).invoke()', 'new ForkJoinPool(2).submit(new Sum(0, 100)).get()', 'new Sum(5, 90).fork().join()']))
        if c == 14: return 'ConcurrentHashMap<String, Integer> m = new ConcurrentHashMap<>();\n        List<Thread> ts = new ArrayList<>();\n        for (int i = 0; i < %d; i++) { int k = i; ts.add(Thread.ofPlatform().start(() -> { for (String w : List.of("a", "b", "a")) %s; })); }\n        for (Thread t : ts) t.join();\n        return new TreeMap<>(m) + " " + m.reduceValues(1, Integer::sum) + m.mappingCount();' % (n, pick(['m.merge(w, k, Integer::sum)', 'm.compute(w, (q, v) -> v == null ? k : v + k)', 'm.merge(w, 1, Integer::sum)', '{ m.putIfAbsent(w, 0); m.computeIfPresent(w, (q, v) -> v + 2); }']))
        if c == 15: return 'ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor();\n        try {\n            ScheduledFuture<%s> f = ex.schedule(() -> %s, 1, TimeUnit.MILLISECONDS);\n            ScheduledFuture<?> g = ex.schedule(() -> G.log("late"), 1, TimeUnit.HOURS);\n            return G.outcome(f) + f.isDone() + g.cancel(false) + g.isCancelled() + g.isDone() + G.outcome(g);\n        } finally { ex.shutdownNow(); }' % (('Integer', '5') if chance(0.6) else ('Integer', 'G.fail("s")'))
        if c == 16: return 'CountDownLatch l = new CountDownLatch(%d);\n        ScheduledExecutorService ex = Executors.newScheduledThreadPool(1);\n        int[] n = {0};\n        ScheduledFuture<?> f = ex.%s(() -> { if (n[0] < %d) G.log("tick" + n[0]++); l.countDown(); }, 0, 1, TimeUnit.MILLISECONDS);\n        l.await();\n        f.cancel(true);\n        ex.shutdown();\n        return ex.awaitTermination(20, TimeUnit.SECONDS) + "" + f.isCancelled();' % (n, pick(['scheduleAtFixedRate', 'scheduleWithFixedDelay']), n)
        if c == 17: return 'ReentrantReadWriteLock l = new ReentrantReadWriteLock();\n        l.readLock().lock();\n        l.readLock().lock();\n        String s = l.getReadLockCount() + "" + l.getReadHoldCount() + l.isWriteLocked() + l.writeLock().tryLock();\n        l.readLock().unlock();\n        l.readLock().unlock();\n        l.writeLock().lock();\n        boolean[] got = new boolean[1];\n        Runnable r = () -> got[0] = l.readLock().tryLock();\n        %s\n        t.join();\n        s += got[0] + "" + l.isWriteLockedByCurrentThread() + l.getWriteHoldCount();\n        l.writeLock().unlock();\n        try { l.writeLock().unlock(); } catch (IllegalMonitorStateException e) { s += e.getMessage(); }\n        return s;' % start
        if c == 18: return 'Object o = new Object();\n        try { %s; return "no"; } catch (IllegalMonitorStateException e) { return e.getClass().getName() + " " + (e.getMessage() == null ? "none" : e.getMessage()); }' % pick(['o.notify()', 'o.wait(1)', 'new ReentrantLock().unlock()', 'new ReentrantLock().newCondition().signal()', 'new ReentrantReadWriteLock().readLock().unlock()', 'synchronized (G.class) { o.notifyAll(); }'])
        return 'CopyOnWriteArrayList<Integer> l = new CopyOnWriteArrayList<>(List.of(1, 2, 3));\n        Iterator<Integer> it = l.iterator();\n        Runnable r = () -> { l.add(4); l.remove(Integer.valueOf(1)); };\n        %s\n        t.join();\n        String s = "";\n        while (it.hasNext()) s += it.next();\n        try { it.remove(); } catch (UnsupportedOperationException e) { s += "U"; }\n        return s + l + l.addIfAbsent(4) + l.addAllAbsent(List.of(4, 5, 5));' % start
    def one(self, i):
        c = R.random()
        body = self.chain() if c < 0.5 else self.many() if c < 0.62 else self.executor() if c < 0.78 else self.hand()
        return '    //<<%d\n    static String t%d() throws Exception {\n        %s\n    }\n    //>>%d' % (i, i, body, i)
SHARED = '''    interface Body { String get() throws Exception; }
    static class G {
        static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "pool"); t.setDaemon(true); return t; });
        static final StringBuffer LOG = new StringBuffer();
        static <T> T note(String s, T v) { LOG.append(s).append(' '); return v; }
        static void log(Object o) { LOG.append(o).append(' '); }
        static <T> T fail(String m) { throw new IllegalArgumentException(m); }
        static <T> T state(String m) { throw new IllegalStateException(m, new RuntimeException("inner")); }
        static <T> T wrapped(String m) { throw new CompletionException(m, new java.io.IOException("io")); }
        static <T> T checked(String m) { throw new UncheckedIOException(m, new java.io.IOException("io2")); }
        static String cause(Throwable e) { if (e == null) return "-"; StringBuilder s = new StringBuilder(); for (int i = 0; e != null && i < 5; e = e.getCause(), i++) s.append(i > 0 ? "<-" : "").append(e.getClass().getSimpleName()).append(e instanceof NullPointerException ? "" : "(" + e.getMessage() + ")"); return s.toString(); }
        static <T> CompletableFuture<T> later(T v) { CompletableFuture<T> f = new CompletableFuture<>(); new Thread(() -> f.complete(v)).start(); return f; }
        static <T> CompletableFuture<T> broken(String m) { CompletableFuture<T> f = new CompletableFuture<>(); new Thread(() -> f.completeExceptionally(new java.io.IOException(m))).start(); return f; }
        static String outcome(Future<?> f) throws InterruptedException { try { return "=" + f.get(20, TimeUnit.SECONDS); } catch (ExecutionException | TimeoutException | CancellationException e) { return cause(e); } }
        static String joined(CompletableFuture<?> f) { try { return "=" + f.join(); } catch (RuntimeException e) { return cause(e); } }
        static void run(int n, Body t) { LOG.setLength(0); String r; try { r = t.get(); } catch (Exception e) { r = "threw " + cause(e); } System.out.println("t" + n + " " + r + (LOG.length() > 0 ? " log " + LOG : "")); }
    }'''
def program(n, tests):
    e = E(); name = 'Fu%d' % n
    o = ['import java.io.UncheckedIOException;', 'import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.concurrent.atomic.*;', 'import java.util.concurrent.locks.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]
    for i in range(tests): o.append(e.one(i))
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
