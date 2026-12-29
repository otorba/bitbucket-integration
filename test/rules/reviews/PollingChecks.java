package reviews;

final class PollingChecks {
    static void run() {
        boolean[] ready = {true}, visible = {true}, alerts = {false};
        int[] checks = {0}, full = {0};
        var timer = new ActivityTimer(() -> ready[0], () -> visible[0], () -> alerts[0], () -> full[0]++, () -> checks[0]++);
        var tick = timer.getActionListeners()[0];
        assert timer.getDelay() == 30_000 : "Visible queue waits " + timer.getDelay() / 1000 + " seconds";
        tick.actionPerformed(null);
        assert checks[0] == 1 && full[0] == 0;
        ready[0] = false;
        tick.actionPerformed(null);
        assert checks[0] == 1 : "Overlapping check";
        ready[0] = true;
        visible[0] = false;
        tick.actionPerformed(null);
        assert checks[0] == 1 : "Polled hidden window with alerts disabled";
        alerts[0] = true;
        for (int i = 0; i < 5; i++) tick.actionPerformed(null);
        assert checks[0] == 2 : "Hidden alert frequency";
        visible[0] = true;
        for (int i = 0; i < 12; i++) tick.actionPerformed(null);
        assert full[0] == 1 && checks[0] == 13 : "Expected a full refresh at ten minutes";
        timer.failed();
        tick.actionPerformed(null);
        assert checks[0] == 13 : "No backoff after an error";
        tick.actionPerformed(null);
        assert checks[0] == 14;
        timer.failed();
        for (int i = 0; i < 3; i++) tick.actionPerformed(null);
        assert checks[0] == 14;
        tick.actionPerformed(null);
        assert checks[0] == 15;
        timer.succeeded(false);
        tick.actionPerformed(null);
        assert checks[0] == 16 : "Successful check did not restore normal timing";
    }
}
