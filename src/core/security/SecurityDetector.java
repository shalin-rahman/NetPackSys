package core.security;

import core.evidence.PacketEvidence;

import java.util.List;

public interface SecurityDetector {
    List<SecurityAlert> detect(List<PacketEvidence> rows);
}
