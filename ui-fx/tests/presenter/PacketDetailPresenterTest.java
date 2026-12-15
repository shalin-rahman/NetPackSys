package presenter;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PacketDetailPresenterTest {

    private static final String FOUR_LAYER_BLOCK = String.join("\n",
            "FRAME\tFrameNo=1\tLen=152\tTimestamp=2025-12-31T20:49:27Z",
            "NETWORK\tSrcIP=192.168.0.2\tDstIP=142.250.193.110\tProto=6",
            "TRANSPORT\tSrcPort=51322\tDstPort=80\tProto=TCP",
            "APP\tAppProto=HTTP\tPath=/a?b=c\tMethod=GET",
            "----");

    @Test
    void layers_fourLineBlock_fourLayersInOrder_pathKeepsItsValue() {
        List<PacketDetailPresenter.Layer> layers = PacketDetailPresenter.layers(FOUR_LAYER_BLOCK);

        assertEquals(4, layers.size());
        assertEquals("FRAME", layers.get(0).name());
        assertEquals("NETWORK", layers.get(1).name());
        assertEquals("TRANSPORT", layers.get(2).name());
        assertEquals("APP", layers.get(3).name());

        Map.Entry<String, String> path = layers.get(3).fields().stream()
                .filter(f -> f.getKey().equals("Path")).findFirst().orElseThrow();
        assertEquals("/a?b=c", path.getValue());
    }

    @Test
    void layers_blankOrNullContent_isEmpty() {
        assertTrue(PacketDetailPresenter.layers(null).isEmpty());
        assertTrue(PacketDetailPresenter.layers("").isEmpty());
        assertTrue(PacketDetailPresenter.layers("   ").isEmpty());
    }

    @Test
    void layers_malformedToken_keepsKeyWithEmptyValue() {
        List<PacketDetailPresenter.Layer> layers = PacketDetailPresenter.layers("FRAME\tNoEquals\t----");

        assertEquals("NoEquals", layers.get(0).fields().get(0).getKey());
        assertEquals("", layers.get(0).fields().get(0).getValue());
    }

    @Test
    void delays_sumsAcrossLayers_commaDecimalParses() {
        String block = String.join("\n",
                "FRAME\tFrameNo=1",
                "LINK\tProcessingDelay=0,500000 ms",
                "NETWORK\tTransmissionDelay=1.200000 ms",
                "TRANSPORT\tPropagationDelay=0.100000 ms",
                "APP\tQueuingDelay=0.050000 ms",
                "----");

        PacketDetailPresenter.DelayBreakdown d = PacketDetailPresenter.delays(block);

        assertEquals(0.5, d.processingMs(), 1e-6);
        assertEquals(1.2, d.transmissionMs(), 1e-6);
        assertEquals(0.1, d.propagationMs(), 1e-6);
        assertEquals(0.05, d.queuingMs(), 1e-6);
        assertEquals(1.85, d.totalMs(), 1e-6, "no DELAY_SUMMARY present, total = sum");
    }

    @Test
    void delays_totalPrefersDelaySummaryOverSum() {
        String block = String.join("\n",
                "LINK\tProcessingDelay=1.000000 ms",
                "DELAY_SUMMARY\tTotalNodalDelay=9.999000 ms",
                "----");

        PacketDetailPresenter.DelayBreakdown d = PacketDetailPresenter.delays(block);

        assertEquals(9.999, d.totalMs(), 1e-6);
    }

    @Test
    void delays_bottleneckIsLargestComponent() {
        String block = String.join("\n",
                "LINK\tProcessingDelay=0.100000 ms\tTransmissionDelay=5.000000 ms",
                "NETWORK\tPropagationDelay=0.200000 ms\tQueuingDelay=0.300000 ms",
                "----");

        assertEquals("Transmission", PacketDetailPresenter.delays(block).bottleneck());
    }

    @Test
    void delays_allZero_bottleneckIsNone() {
        assertEquals("none", PacketDetailPresenter.delays("LINK\tProcessingDelay=0 ms\t----").bottleneck());
    }

    @Test
    void delays_emptyOrNullContent_zeroAndNone() {
        PacketDetailPresenter.DelayBreakdown empty = PacketDetailPresenter.delays(null);
        assertEquals(0, empty.totalMs());
        assertEquals("none", empty.bottleneck());

        PacketDetailPresenter.DelayBreakdown blank = PacketDetailPresenter.delays("");
        assertEquals(0, blank.totalMs());
        assertEquals("none", blank.bottleneck());
    }
}
