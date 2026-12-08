package link.sharedworld.api;

public final class SoloSessionModels {
    private SoloSessionModels() {}
    public record Negotiation(long runtimeEpoch, String negotiationId, SharedWorldModels.RoomPlayerDto[] joiners) {}
    public record Heartbeat(SharedWorldModels.HostHeartbeatResponseDto heartbeat, Negotiation negotiation) {}
    public record Publication(boolean accepted) {}
}
