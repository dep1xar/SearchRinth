package com.dep1xar.searchrinth.download;

/** Состояние загрузки одного мода. Читается из рендер-потока, пишется из сетевого. */
public enum DownloadState {
    IDLE,
    RESOLVING,
    DOWNLOADING,
    VERIFYING,
    DONE,
    FAILED
}
