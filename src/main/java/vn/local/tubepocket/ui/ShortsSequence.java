package vn.local.tubepocket.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import vn.local.tubepocket.data.VideoItem;

/** Session-local Shorts order; never mutates the playback queue or recommendation list. */
final class ShortsSequence {
    private final ArrayList<String> urls = new ArrayList<>();
    private final HashSet<String> seen = new HashSet<>();
    private int index = -1;
    private boolean dragging;
    private float startX, startY;

    String begin(VideoItem opened, List<VideoItem> source) {
        clear();
        String openedKey = key(opened);
        for (VideoItem candidate : source) {
            if (key(candidate).equals(openedKey)) {
                append(source);
                for (int i = 0; i < urls.size(); i++) {
                    if (key(urls.get(i)).equals(openedKey)) {
                        index = i;
                        return current();
                    }
                }
            }
        }
        add(opened);
        append(source);
        index = 0;
        return current();
    }

    void append(List<VideoItem> source) {
        for (VideoItem item : source) add(item);
    }

    private void add(VideoItem item) {
        if (!item.url.isEmpty() && seen.add(key(item))) urls.add(item.url);
    }

    private static String key(VideoItem item) {
        return key(item.url);
    }

    private static String key(String url) {
        String id = VideoItem.extractVideoId(url);
        return id != null ? id : url;
    }

    boolean isActive() { return index >= 0; }
    int index() { return index; }
    int size() { return urls.size(); }
    String current() { return isActive() ? urls.get(index) : null; }
    boolean canMove(int direction) {
        int next = index + direction;
        return isActive() && next >= 0 && next < urls.size();
    }
    String peekAhead(int offset) { return offset > 0 && canMove(offset) ? urls.get(index + offset) : null; }

    String move(int direction) {
        if ((direction != -1 && direction != 1) || !canMove(direction)) return null;
        index += direction;
        return current();
    }

    void startDrag(float x, float y) {
        dragging = true;
        startX = x;
        startY = y;
    }
    void cancelDrag() { dragging = false; }
    int finishDrag(float x, float y, float minDistance) {
        if (!dragging) return 0;
        dragging = false;
        float deltaX = Math.abs(x - startX);
        float deltaY = y - startY;
        if (Math.abs(deltaY) < minDistance || Math.abs(deltaY) < deltaX * 1.35f) return 0;
        return deltaY < 0 ? 1 : -1;
    }

    void clear() {
        urls.clear();
        seen.clear();
        index = -1;
        cancelDrag();
    }
}
