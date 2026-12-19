package vn.local.tubepocket.extractor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

/** Bounded, coalesced optional work; the last visible subscriber can abort its own request. */
public final class ListMetadataWork {
    public interface Ticket {
        void cancel();
    }

    interface Job {
        boolean run(Scope scope) throws Exception;
    }

    interface Scope {
        boolean isActive();
        void onCancel(Runnable abort);
    }

    static final Ticket NONE = () -> {};
    private final Map<String, Task> pending = new HashMap<>();
    private final ThreadPoolExecutor worker;
    private final Executor callbacks;

    ListMetadataWork(ThreadPoolExecutor worker, Executor callbacks) {
        this.worker = worker;
        this.callbacks = callbacks;
    }

    synchronized Ticket submit(String key, Job job, Runnable onResult) {
        Task task = pending.get(key);
        boolean first = task == null;
        if (first) {
            task = new Task(key, job);
            pending.put(key, task);
        }
        // Existing listeners already represent on-screen rows; never allow unbounded callbacks per key.
        if (task.subscribers.size() >= 16) return NONE;
        Subscription subscription = new Subscription(task, onResult);
        task.subscribers.add(subscription);
        if (first) {
            try {
                worker.execute(task);
            } catch (RejectedExecutionException busy) {
                pending.remove(key, task);
                task.subscribers.clear();
                subscription.cancelled = true;
                return NONE;
            }
        }
        return subscription;
    }

    void cancelAll() {
        List<Runnable> aborts = new ArrayList<>();
        synchronized (this) {
            for (Task task : pending.values()) {
                for (Subscription subscription : task.subscribers) subscription.cancelled = true;
                task.subscribers.clear();
                task.cancelled = true;
                worker.remove(task);
                if (task.abort != null) aborts.add(task.abort);
                task.abort = null;
            }
            pending.clear();
        }
        for (Runnable abort : aborts) abort.run();
    }

    private final class Subscription implements Ticket {
        private final Task task;
        private final Runnable callback;
        private volatile boolean cancelled;

        Subscription(Task task, Runnable callback) {
            this.task = task;
            this.callback = callback;
        }

        @Override public void cancel() {
            Runnable abort = null;
            synchronized (ListMetadataWork.this) {
                cancelled = true;
                if (!task.subscribers.remove(this) || !task.subscribers.isEmpty()) return;
                task.cancelled = true;
                pending.remove(task.key, task);
                worker.remove(task);
                abort = task.abort;
                task.abort = null;
            }
            if (abort != null) abort.run();
        }
    }

    private final class Task implements Runnable, Scope {
        private final String key;
        private final Job job;
        private final ArrayList<Subscription> subscribers = new ArrayList<>();
        private volatile boolean cancelled;
        private Runnable abort;

        Task(String key, Job job) {
            this.key = key;
            this.job = job;
        }

        @Override public boolean isActive() { return !cancelled; }

        @Override public void onCancel(Runnable registered) {
            synchronized (ListMetadataWork.this) {
                if (!cancelled) {
                    abort = registered;
                    return;
                }
            }
            registered.run();
        }

        @Override public void run() {
            boolean success = false;
            try {
                if (isActive()) success = job.run(this);
            } catch (Exception ignored) {
                // Optional metadata errors must not affect playback or the list.
            } finally {
                List<Subscription> listeners;
                synchronized (ListMetadataWork.this) {
                    pending.remove(key, this);
                    listeners = success && !cancelled ? new ArrayList<>(subscribers) : List.of();
                    subscribers.clear();
                    abort = null;
                }
                if (!listeners.isEmpty()) callbacks.execute(() -> {
                    for (Subscription subscription : listeners) {
                        if (!subscription.cancelled) subscription.callback.run();
                    }
                });
            }
        }
    }
}
