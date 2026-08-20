package com.dep1xar.searchrinth.download;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Разделяемое между потоками состояние одной загрузки.
 *
 * Сетевой поток пишет прогресс, рендер-поток читает его каждый кадр —
 * поэтому все поля атомарные/volatile, без блокировок в render().
 */
public class DownloadTask {

    private final String projectId;
    private final AtomicReference<DownloadState> state = new AtomicReference<>(DownloadState.IDLE);
    private final AtomicLong transferred = new AtomicLong();
    private final AtomicLong total = new AtomicLong(-1L);
    private volatile String error;
    private volatile String installedFileName;

    public DownloadTask(String projectId) {
        this.projectId = projectId;
    }

    public String projectId() {
        return projectId;
    }

    public DownloadState state() {
        return state.get();
    }

    public void setState(DownloadState s) {
        state.set(s);
    }

    public void setTotal(long bytes) {
        total.set(bytes);
    }

    public void addTransferred(long bytes) {
        transferred.addAndGet(bytes);
    }

    public void resetProgress() {
        transferred.set(0L);
        total.set(-1L);
    }

    /** Прогресс 0..1, или -1 если размер файла неизвестен (нет Content-Length). */
    public float progress() {
        long t = total.get();
        if (t <= 0L) {
            return -1.0F;
        }
        float p = (float) transferred.get() / (float) t;
        return Math.max(0.0F, Math.min(1.0F, p));
    }

    public int percent() {
        float p = progress();
        return p < 0.0F ? 0 : Math.round(p * 100.0F);
    }

    public String error() {
        return error;
    }

    public void fail(String message) {
        this.error = message;
        state.set(DownloadState.FAILED);
    }

    public String installedFileName() {
        return installedFileName;
    }

    public void succeed(String fileName) {
        this.installedFileName = fileName;
        state.set(DownloadState.DONE);
    }

    public boolean isBusy() {
        DownloadState s = state.get();
        return s == DownloadState.RESOLVING || s == DownloadState.DOWNLOADING || s == DownloadState.VERIFYING;
    }

    public boolean isDone() {
        return state.get() == DownloadState.DONE;
    }
}
