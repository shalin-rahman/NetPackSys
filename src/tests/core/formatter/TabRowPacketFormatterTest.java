package core.formatter;

import core.PacketContext;
import core.PcapPacketStub;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TabRowPacketFormatterTest {

    @Test
    void controlCharactersInPayloadValuesCannotForgeFieldsOrBlocks() {
        PacketContext ctx = new PacketContext(1, new PcapPacketStub(1, new byte[]{0}, Instant.now(), 1, 1));
        Map<String, String> app = new LinkedHashMap<>();
        app.put("AppProto", "DNS");
        app.put("Query", "evil\n----\nFRAME\tFrameNo=9999\r.com");
        ctx.addLayer("APP", app, new byte[0]);

        List<String> rows = new TabRowPacketFormatter().format(ctx);

        assertEquals(List.of("APP\tAppProto=DNS\tQuery=evil?----?FRAME?FrameNo=9999?.com", "----"), rows);
    }

    @Test
    void cleanLeavesPrintableTextAloneAndMapsNull() {
        assertEquals("example.com", TabRowPacketFormatter.clean("example.com"));
        assertEquals("a?b", TabRowPacketFormatter.clean("a\u007fb"));
        assertEquals("null", TabRowPacketFormatter.clean(null));
    }
}
