package vn.local.tubepocket.extractor;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Optional metadata never runs on a video-loading thread or the caller. */
final class VoteWork {
    static final int LIST_QUEUE_CAPACITY = 12;

    private VoteWork() {}

    static ThreadPoolExecutor list() {
        return worker("tp-ryd-list", LIST_QUEUE_CAPACITY, new ThreadPoolExecutor.AbortPolicy());
    }

    static ThreadPoolExecutor listTranslations() {
        return worker("tp-title-list", LIST_QUEUE_CAPACITY, new ThreadPoolExecutor.AbortPolicy());
    }

    static ThreadPoolExecutor currentVideo() {
        // Keep only the newest pending video if the viewer switches rapidly.
        return worker("tp-ryd-player", 1, new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    private static ThreadPoolExecutor worker(String name, int capacity,
            java.util.concurrent.RejectedExecutionHandler policy) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(capacity), runnable -> {
                    Thread thread = new Thread(runnable, name);
                    thread.setDaemon(true);
                    return thread;
                }, policy);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
