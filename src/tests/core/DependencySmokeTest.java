package core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** T00: proves sqlite-jdbc and jackson-databind are on the classpath and working. */
public class DependencySmokeTest {

    @Test
    public void sqliteInMemorySelectOne() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT 1")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        }
    }

    @Test
    public void jacksonRoundTripsMap() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Integer> original = Map.of("a", 1);

        String json = mapper.writeValueAsString(original);
        Map<String, Integer> back = mapper.readValue(json, new TypeReference<>() {});

        assertEquals("{\"a\":1}", json);
        assertEquals(original, back);
    }
}
