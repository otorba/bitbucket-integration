package reviews;

import java.util.List;
import reviews.queue.ActivityTimer;

final class PollingChecks {
    static void run() {
        whenQueueIsVisible_checksEveryThirtySeconds();
        whenBusyOrHidden_skipsChecksUnlessAlertsAreDue();
        whenTenMinutesPass_refreshesEvenAfterHiddenTicks();
        whenChecksFail_waitsLongerBeforeRetrying();
        whenRetrySucceeds_restoresNormalInterval();
    }

    private static final class Queue {
        boolean ready = true, visible = true, alerts;
        int checks, refreshes;
        final ActivityTimer timer = new ActivityTimer(() -> ready, () -> visible, () -> alerts,
            () -> refreshes++, () -> checks++);

        void tick(int times) {
            var listener = timer.getActionListeners()[0];
            for (int i = 0; i < times; i++) listener.actionPerformed(null);
        }
    }

    private static void whenQueueIsVisible_checksEveryThirtySeconds() {
        // Arrange
        var queue = new Queue();

        // Act
        queue.tick(1);

        // Assert
        assert queue.timer.getDelay() == 30_000;
        assert queue.checks == 1 && queue.refreshes == 0;
    }

    private static void whenBusyOrHidden_skipsChecksUnlessAlertsAreDue() {
        record Case(boolean ready, boolean visible, boolean alerts, int ticks, int expectedChecks) {}
        for (var row : List.of(
                new Case(false, true, false, 1, 0),
                new Case(true, false, false, 4, 0),
                new Case(true, false, true, 3, 0),
                new Case(true, false, true, 4, 1),
                new Case(true, false, true, 7, 1))) {
            // Arrange
            var queue = new Queue();
            queue.ready = row.ready;
            queue.visible = row.visible;
            queue.alerts = row.alerts;

            // Act
            queue.tick(row.ticks);

            // Assert
            assert queue.checks == row.expectedChecks && queue.refreshes == 0 : row;
        }
    }

    private static void whenTenMinutesPass_refreshesEvenAfterHiddenTicks() {
        // Arrange
        var queue = new Queue();
        queue.tick(1);
        queue.ready = false;
        queue.tick(1);
        queue.ready = true;
        queue.visible = false;
        queue.tick(1);
        queue.alerts = true;
        queue.tick(5);
        queue.visible = true;

        // Act
        queue.tick(12);

        // Assert
        assert queue.refreshes == 1 && queue.checks == 13;
    }

    private static void whenChecksFail_waitsLongerBeforeRetrying() {
        record Case(int failures, int ticks, int expectedRetries) {}
        for (var row : List.of(new Case(1, 1, 0), new Case(1, 2, 1), new Case(2, 3, 0), new Case(2, 4, 1))) {
            // Arrange
            var queue = new Queue();
            queue.tick(1);
            queue.timer.failed();
            if (row.failures == 2) {
                queue.tick(2);
                queue.timer.failed();
            }
            int before = queue.checks;

            // Act
            queue.tick(row.ticks);

            // Assert
            assert queue.checks - before == row.expectedRetries : row;
        }
    }

    private static void whenRetrySucceeds_restoresNormalInterval() {
        // Arrange
        var queue = new Queue();
        queue.tick(1);
        queue.timer.failed();
        queue.tick(2);
        queue.timer.failed();
        queue.tick(4);
        queue.timer.succeeded(false);

        // Act
        queue.tick(1);

        // Assert
        assert queue.checks == 4;
    }
}
