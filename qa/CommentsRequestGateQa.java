package vn.local.tubepocket.ui;

public final class CommentsRequestGateQa {
    public static void main(String[] args) {
        CommentsRequestGate first = new CommentsRequestGate("first");
        check(first.begin("second") == null, "rejects request for other video");
        CommentsRequestGate.Request initial = first.begin("first");
        check(initial != null, "can request initial page");
        check(first.begin("first") == null, "coalesces concurrent clicks");
        check(!first.complete(initial, "second"), "rejects stale playback result");
        check(first.complete(initial, "first"), "accepts matching first page");
        check(!first.complete(initial, "first"), "rejects duplicate completion");
        CommentsRequestGate.Request more = first.begin("first");
        check(more != null && more != initial, "issues a separate pagination request");
        check(!first.complete(initial, "first"), "late first page cannot clear pagination");
        first.close();
        check(!first.complete(more, "first"), "dismissal rejects continuation");
        check(first.begin("first") == null, "closed panel cannot restart");
        CommentsRequestGate reopened = new CommentsRequestGate("first");
        CommentsRequestGate.Request retry = reopened.begin("first");
        check(!reopened.complete(more, "first"), "reopening rejects old request for same video");
        check(reopened.complete(retry, "first"), "new sheet still accepts its own request");
        System.out.println("CommentsRequestGateQa passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
