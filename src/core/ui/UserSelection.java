package core.ui;

import core.capture.ProbeTarget;

/** The CLI's answers. T21: {@code generateTraffic} and {@code probe} (null = no probe) apply to live captures only. */
public record UserSelection(String interfaceSelection, int durationSec, String protocolsCsv,
                            boolean generateTraffic, ProbeTarget probe) {

    public UserSelection(String interfaceSelection, int durationSec, String protocolsCsv) {
        this(interfaceSelection, durationSec, protocolsCsv, false, null);
    }
}
