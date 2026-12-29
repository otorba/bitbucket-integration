package reviews.queue;

import javax.swing.Timer;
import java.util.function.BooleanSupplier;

// The session owns one Swing timer. A quiet dashboard never postpones the ten-minute full refresh.
public final class ActivityTimer extends Timer {
    private static final int TICK_SECONDS = 30;
    private static final int FULL = 600 / TICK_SECONDS, HIDDEN = 120 / TICK_SECONDS;
    private int sinceFull, sinceCheck, backoff = 1;

    public ActivityTimer(BooleanSupplier ready, BooleanSupplier visible, BooleanSupplier alerts, Runnable refresh, Runnable check) {
        super(TICK_SECONDS * 1000, null);
        addActionListener(e -> {
            sinceFull = Math.min(FULL, sinceFull + 1);
            sinceCheck = Math.min(FULL, sinceCheck + 1);
            if (!ready.getAsBoolean() || sinceCheck < backoff) return;
            if (!visible.getAsBoolean() && (!alerts.getAsBoolean() || sinceCheck < HIDDEN)) return;
            sinceCheck = 0;
            if (sinceFull == FULL) {
                sinceFull = 0;
                refresh.run();
            } else check.run();
        });
    }

    public void succeeded(boolean full) {
        backoff = 1;
        if (full) sinceFull = sinceCheck = 0;
    }

    public void failed() {
        sinceCheck = 0;
        backoff = Math.min(FULL, backoff * 2);
    }
}
