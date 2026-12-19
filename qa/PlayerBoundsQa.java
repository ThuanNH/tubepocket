package vn.local.tubepocket.ui;

public final class PlayerBoundsQa {
    public static void main(String[] args) {
        check(1000, 600, 2.5f, 400, "Ultra-wide uses full width");
        check(1920, 480, 16f / 9f, 480, "Landscape height limit");
        check(1080, 1000, 9f / 16f, 1000, "Portrait height limit");
        check(1080, 1920, 9f / 16f, 1920, "Matching aspect uses both");
        check(800, 600, Float.NaN, 450, "Unknown aspect uses 16:9");
        check(0, 0, 1f, 1, "Not laid out yet");
        System.out.println("Player bounds cases passed");
    }
    private static void check(int width, int maxHeight, float aspect, int height, String label) {
        if (PlayerBounds.inlineHeight(width, maxHeight, aspect) != height) throw new AssertionError(label);
    }
}
