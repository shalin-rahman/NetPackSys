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
    private volatile boolean closed;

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

    public String captureId() {
        return captureId;
    }

    public SqliteEvidenceStore store() {
        return store;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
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
