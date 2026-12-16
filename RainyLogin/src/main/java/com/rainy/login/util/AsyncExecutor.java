package com.rainy.login.util;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 轻量异步执行器：按 UUID 分片串行化同一玩家的数据库/哈希任务，不同玩家可并行。
 * 另有一个维护线程用于定时备份、会话清理，全部线程均为守护线程并在关闭时释放。
 */
public final class AsyncExecutor implements AutoCloseable {

    private final Logger logger;
    private final java.util.concurrent.ExecutorService[] stripes;
    private final ScheduledExecutorService maintenance;
    private final AtomicBoolean accepting = new AtomicBoolean(true);

    public AsyncExecutor(int threads, String threadPrefix, Logger logger) {
        int count = Math.max(1, Math.min(threads, 32));
        this.logger = logger;
        this.stripes = new java.util.concurrent.ExecutorService[count];
        for (int i = 0; i < count; i++) {
            int index = i;
            stripes[i] = Executors.newSingleThreadExecutor(namedFactory(threadPrefix + "-db-" + index, logger));
        }
        this.maintenance = Executors.newSingleThreadScheduledExecutor(
                namedFactory(threadPrefix + "-maintenance", logger));
    }

    public void execute(UUID key, Runnable task) {
        int index = (key.hashCode() & 0x7fffffff) % stripes.length;
        submit(stripes[index], task);
    }

    public void executeGlobal(Runnable task) {
        submit(stripes[0], task);
    }

    public ScheduledFuture<?> scheduleMaintenance(Runnable task, long initialDelayMillis, long periodMillis) {
        if (!accepting.get() || periodMillis <= 0) {
            return null;
        }
        try {
            return maintenance.scheduleAtFixedRate(() -> {
                try {
                    task.run();
                } catch (Throwable error) {
                    logger.log(Level.WARNING, "定时维护任务执行失败：" + error.getMessage(), logger.isLoggable(Level.FINE) ? error : null);
                }
            }, Math.max(0, initialDelayMillis), periodMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            return null;
        }
    }

    public boolean isAccepting() {
        return accepting.get();
    }

    private void submit(java.util.concurrent.ExecutorService executor, Runnable task) {
        if (!accepting.get() || task == null) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } catch (Throwable error) {
                    logger.log(Level.SEVERE, "异步任务执行失败：" + error.getMessage(), error);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // 插件正在关闭，忽略新任务
        }
    }

    public void shutdownAndAwait(long timeoutMillis) {
        if (!accepting.compareAndSet(true, false)) {
            return;
        }
        maintenance.shutdownNow();
        for (java.util.concurrent.ExecutorService executor : stripes) {
            executor.shutdown();
        }
        long deadline = System.currentTimeMillis() + Math.max(1, timeoutMillis);
        boolean interrupted = false;
        for (java.util.concurrent.ExecutorService executor : stripes) {
            while (!executor.isTerminated()) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                try {
                    executor.awaitTermination(remaining, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                    break;
                }
            }
        }
        for (java.util.concurrent.ExecutorService executor : stripes) {
            if (!executor.isTerminated()) {
                logger.warning("异步任务未在 " + timeoutMillis + " 毫秒内全部完成，已强制停止剩余任务。");
                executor.shutdownNow();
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        shutdownAndAwait(8000);
    }

    private static ThreadFactory namedFactory(String prefix, Logger logger) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.getAndIncrement());
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, error) ->
                    logger.log(Level.SEVERE, "线程 " + t.getName() + " 发生未捕获异常", error));
            return thread;
        };
    }
}
