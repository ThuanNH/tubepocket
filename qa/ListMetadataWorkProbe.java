package vn.local.tubepocket.extractor;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class ListMetadataWorkProbe {
    static ThreadPoolExecutor worker() {
        return new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
    }
    static void await(CountDownLatch latch) throws InterruptedException {
        if (!latch.await(3, TimeUnit.SECONDS)) throw new AssertionError("latch timeout");
    }
    static Runnable next(BlockingQueue<Runnable> callbacks) throws InterruptedException {
        Runnable next = callbacks.poll(3, TimeUnit.SECONDS);
        if (next == null) throw new AssertionError("callback timeout");
        return next;
    }
    static void check(boolean value, String failure) {
        if (!value) throw new AssertionError(failure);
    }
    public static void main(String[] args) throws Exception {
        ThreadPoolExecutor a = worker(), b = worker();
        BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        ListMetadataWork queue = new ListMetadataWork(a, callbacks::add);
        ListMetadataWork independent = new ListMetadataWork(b, callbacks::add);
        try {
            AtomicInteger calls = new AtomicInteger(), delivered = new AtomicInteger();
            CountDownLatch began = new CountDownLatch(1), finish = new CountDownLatch(1);
            var first = queue.submit("same", scope -> {
                calls.incrementAndGet(); began.countDown(); await(finish); return true;
            }, () -> delivered.addAndGet(10));
            await(began);
            queue.submit("same", scope -> { calls.incrementAndGet(); return true; }, delivered::incrementAndGet);
            first.cancel(); finish.countDown();
            next(callbacks).run();
            check(calls.get() == 1 && delivered.get() == 1, "coalescing or per-subscriber cancellation");

            CountDownLatch running = new CountDownLatch(1), abort = new CountDownLatch(1);
            AtomicInteger aborted = new AtomicInteger(), stale = new AtomicInteger();
            var active = queue.submit("active", scope -> {
                scope.onCancel(() -> { aborted.incrementAndGet(); abort.countDown(); });
                running.countDown(); await(abort); return true;
            }, () -> stale.addAndGet(10));
            await(running);
            var queued = queue.submit("queued", scope -> { stale.incrementAndGet(); return true; }, stale::incrementAndGet);
            var rejected = queue.submit("bounded", scope -> { stale.incrementAndGet(); return true; }, stale::incrementAndGet);
            check(rejected == ListMetadataWork.NONE, "queue bound");
            queued.cancel();
            check(queue.submit("new", scope -> true, delivered::incrementAndGet) != ListMetadataWork.NONE,
                    "cancelled pending task did not free capacity");
            active.cancel(); active.cancel();
            next(callbacks).run();
            check(aborted.get() == 1 && stale.get() == 0 && delivered.get() == 2,
                    "stale active/queued work leaked");

            var alreadyPosted = queue.submit("post", scope -> true, stale::incrementAndGet);
            Runnable callback = next(callbacks);
            alreadyPosted.cancel();
            callback.run();
            check(stale.get() == 0, "cancel while callback posted leaked");

            CountDownLatch runningAgain = new CountDownLatch(1), abortedAgain = new CountDownLatch(1);
            queue.submit("sharedKey", scope -> {
                scope.onCancel(abortedAgain::countDown); runningAgain.countDown(); await(abortedAgain);
                return true;
            }, stale::incrementAndGet);
            await(runningAgain);
            independent.submit("sharedKey", scope -> true, delivered::incrementAndGet);
            queue.cancelAll();
            await(abortedAgain);
            next(callbacks).run();
            check(delivered.get() == 3 && stale.get() == 0, "bulk cancellation touched another lane");
            System.out.println("PASS: coalescing, bounded eviction/queued cancellation, in-flight abort, posted stale result, isolated lane");
        } finally {
            queue.cancelAll(); independent.cancelAll();
            a.shutdownNow(); b.shutdownNow();
        }
    }
}
