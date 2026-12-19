package vn.local.tubepocket.ui;

/** Fits the inline tray to a video's aspect until the surrounding browse layout runs out of room. */
final class PlayerBounds {
    private PlayerBounds() {}

    static int inlineHeight(int availableWidth, int maximumHeight, float aspect) {
        float safeAspect = Float.isFinite(aspect) && aspect > 0f ? aspect : 16f / 9f;
        return Math.max(1, Math.min(maximumHeight, Math.round(availableWidth / safeAspect)));
    }
}
