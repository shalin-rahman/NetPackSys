package presenter;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

/** The temporary evidence store for the currently loaded log; T13c/T13d reuse it to query the same data. */
public final class EvidenceSession implements AutoCloseable {

    private final String captureId;
    private final SqliteEvidenceStore store;
    private final Path dbFile;
    /** Guarded by {@code this}. A closed session with users still running is deleted when the last one releases. */
    private boolean closed;
    private int users;

    /** The outcome of {@link #tryOpen}: a session, or the error that stopped it. */
    public record Opened(EvidenceSession session, SQLException error) {
    }

    private EvidenceSession(String captureId, SqliteEvidenceStore store, Path dbFile) {
        this.captureId = captureId;
        this.store = store;
        this.dbFile = dbFile;
    }

    public static EvidenceSession open(String captureId, List<PacketEvidence> rows) throws SQLException {
        Path dbFile;
        try {
            dbFile = Files.createTempFile("netpacksys-evidence-", ".db");
        } catch (IOException e) {
            throw new SQLException("Could not create a temporary evidence database", e);
        }
        SqliteEvidenceStore store = new SqliteEvidenceStore(dbFile);
        try {
            store.insertAll(rows);
        } catch (SQLException e) {
            closeQuietly(store, dbFile);
            throw e;
        }
        return new EvidenceSession(captureId, store, dbFile);
    }

    /** Like {@link #open}, for a background task: the SQLite import is slow on a large log, so keep it off the FX thread. */
    public static Opened tryOpen(String captureId, List<PacketEvidence> rows) {
        try {
            return new Opened(open(captureId, rows), null);
        } catch (SQLException e) {
            return new Opened(null, e);
        }
    }

    /**
     * Marks a query as using this session, so {@link #close()} waits for it. False if the session is already
     * closed (a different log was loaded); then the caller must not touch the store. Pair with {@link #release()}.
     */
    public synchronized boolean acquire() {
        if (closed) {
            return false;
        }
        users++;
        return true;
    }

    /** Ends a use started by a successful {@link #acquire()}; the last one out of a closed session deletes it. */
    public void release() {
        boolean deleteNow;
        synchronized (this) {
            users--;
            deleteNow = closed && users == 0;
        }
        if (deleteNow) {
            closeQuietly(store, dbFile);
        }
    }

    public String captureId() {
        return captureId;
    }

    public SqliteEvidenceStore store() {
        return store;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            if (users > 0) {
                return;   // the last release() closes and deletes it
            }
        }
        closeQuietly(store, dbFile);
    }

    /** Test-only: the backing temp file, to confirm {@link #close()} removed it. */
    Path dbFile() {
        return dbFile;
    }

    private static void closeQuietly(SqliteEvidenceStore store, Path dbFile) {
        try {
            store.close();
        } catch (SQLException ignored) {
            // best-effort cleanup of a temp file; nothing the caller can act on
        }
        try {
            Files.deleteIfExists(dbFile);
        } catch (IOException ignored) {
            // same
        }
    }
}
