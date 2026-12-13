package core.llm.query;

import core.evidence.SqliteEvidenceStore;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Runs a {@link CompiledQuery} on a connection that physically cannot write ({@link SqliteEvidenceStore#openReadOnly()}). */
public final class ReadOnlyExecutor {

    private final SqliteEvidenceStore store;

    public ReadOnlyExecutor(SqliteEvidenceStore store) {
        this.store = store;
    }

    public QueryResult run(CompiledQuery q) throws SQLException {
        long start = System.nanoTime();
        try (Connection c = store.openReadOnly();
             PreparedStatement stmt = c.prepareStatement(q.sql())) {
            List<Object> params = q.params();
            for (int i = 0; i < params.size(); i++) {
                stmt.setObject(i + 1, params.get(i));
            }

            try (ResultSet rs = stmt.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                int colCount = meta.getColumnCount();
                List<String> columns = new ArrayList<>();
                for (int i = 1; i <= colCount; i++) {
                    columns.add(meta.getColumnLabel(i));
                }
                int frameNoIdx = columns.indexOf("frame_no");

                List<List<Object>> rows = new ArrayList<>();
                List<Long> frameNos = new ArrayList<>();
                while (rs.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= colCount; i++) {
                        row.add(rs.getObject(i));
                    }
                    rows.add(row);
                    if (frameNoIdx >= 0 && row.get(frameNoIdx) instanceof Number n) {
                        frameNos.add(n.longValue());
                    }
                }

                long dbMillis = (System.nanoTime() - start) / 1_000_000;
                return new QueryResult(columns, rows, frameNos, dbMillis);
            }
        }
    }
}
