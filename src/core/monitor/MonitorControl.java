package core.monitor;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

/** T26: what the viewer needs from the network monitor; {@link NetworkMonitor} is the real one, tests use a fake. */
public interface MonitorControl {

    MonitorConfig config();

    void start() throws SQLException;

    void stop();

    boolean isRunning();

    /** The last completed round, or null before the first one. */
    ProbeRound latestRound();

    List<MonitorEvent> openEvents();

    int completedRounds();

    int failedRounds();

    SpeedTester.SpeedResult runSpeedTest() throws IOException, InterruptedException, SQLException;

    Path generateReport(Duration window) throws SQLException, IOException;
}
