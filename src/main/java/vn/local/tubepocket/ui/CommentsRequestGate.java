package vn.local.tubepocket.ui;

import java.util.Objects;

/** One sheet owns requests for exactly one video. Used only on the UI thread. */
final class CommentsRequestGate {
    static final class Request { private Request() {} }

    private final String videoId;
    private Request pending;
    private boolean closed;

    CommentsRequestGate(String videoId) {
        this.videoId = Objects.requireNonNull(videoId);
    }

    boolean matches(String playingVideoId) {
        return !closed && videoId.equals(playingVideoId);
    }

    Request begin(String playingVideoId) {
        if (!matches(playingVideoId) || pending != null) return null;
        pending = new Request();
        return pending;
    }

    boolean complete(Request request, String playingVideoId) {
        if (request == null || request != pending || !matches(playingVideoId)) return false;
        pending = null;
        return true;
    }

    void close() {
        closed = true;
        pending = null;
    }
}
