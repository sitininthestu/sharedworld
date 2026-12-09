package link.sharedworld.cloud;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Provider-neutral conditional-write policy. This does not grant raw storage permissions. */
public final class CloudLeaseClient {
    public static final long LEASE_MILLIS = 90_000;
    public static final long CLOCK_MARGIN_MILLIS = 5_000;
    private static final long MAX_OBSERVATION_NANOS = 10_000_000_000L;
    private final ConditionalCloudStore store;
    private final String worldId;
    private final String compatibilityHash;
    private final String sessionId = UUID.randomUUID().toString();
    private final LongSupplier nanos;

    public CloudLeaseClient(ConditionalCloudStore store, String worldId, String compatibilityHash) {
        this(store, worldId, compatibilityHash, System::nanoTime);
    }
    public CloudLeaseClient(ConditionalCloudStore store, String worldId, String compatibilityHash, LongSupplier nanos) {
        CloudControl.uuid(worldId); CloudControl.hash(compatibilityHash);
        this.store = Objects.requireNonNull(store);
        this.worldId = worldId;
        this.compatibilityHash = compatibilityHash;
        this.nanos = Objects.requireNonNull(nanos);
    }

    public record Authority(String worldId, long epoch, String sessionId) {}
    public record Acquired(Authority authority, CloudControl.Snapshot snapshot, boolean recovered) {}
    private record Observation(ConditionalCloudStore.Read value, long startedAtNanos) {}

    public Acquired acquire(boolean acknowledgeUncleanExit) throws IOException, InterruptedException {
        Observation observed = observe();
        CloudControl before = observed.value.control();
        long now = observed.value.serverTime().toEpochMilli();
        boolean recovered = before.holder() != null;
        if (recovered && now <= Math.addExact(before.expiresAtMillis(), CLOCK_MARGIN_MILLIS)) {
            throw new IOException("Another player still owns this cloud world.");
        }
        if (recovered && !acknowledgeUncleanExit) throw new IOException("The previous player did not finish saving. Confirm recovery first.");
        long epoch = Math.addExact(before.epoch(), 1);
        CloudControl after = next(before, epoch, sessionId, Math.addExact(now, LEASE_MILLIS), before.snapshot());
        update(observed, after);
        return new Acquired(new Authority(worldId, epoch, sessionId), after.snapshot(), recovered);
    }

    public void renew(Authority authority) throws IOException, InterruptedException {
        Observation observed = owned(authority);
        CloudControl before = observed.value.control();
        update(observed, next(before, before.epoch(), sessionId,
                Math.addExact(observed.value.serverTime().toEpochMilli(), LEASE_MILLIS), before.snapshot()));
    }

    /** Caller must upload and verify the immutable snapshot object before invoking this. */
    public void commit(Authority authority, VerifiedCloudSnapshot verifiedSnapshot) throws IOException, InterruptedException {
        requireSnapshot(verifiedSnapshot);
        Observation observed = owned(authority);
        CloudControl before = observed.value.control();
        // Snapshot pointer and ownership change in the same provider CAS. A separate lock check is unsafe.
        update(observed, next(before, before.epoch(), sessionId, before.expiresAtMillis(), verifiedSnapshot.pointer()));
    }

    /** A clean handoff publishes the verified final snapshot and releases authority atomically. */
    public void finish(Authority authority, VerifiedCloudSnapshot verifiedSnapshot) throws IOException, InterruptedException {
        requireSnapshot(verifiedSnapshot);
        Observation observed = owned(authority);
        CloudControl before = observed.value.control();
        update(observed, next(before, before.epoch(), null, 0, verifiedSnapshot.pointer()));
    }

    private void requireSnapshot(VerifiedCloudSnapshot snapshot) throws IOException {
        if (snapshot == null || !worldId.equals(snapshot.worldId())) throw new IOException("Verified snapshot belongs to another world.");
    }

    private Observation owned(Authority authority) throws IOException, InterruptedException {
        if (authority == null || !worldId.equals(authority.worldId()) || !sessionId.equals(authority.sessionId())) {
            throw new IOException("This hosting attempt does not own the world.");
        }
        Observation observed = observe();
        CloudControl current = observed.value.control();
        if (current.epoch() != authority.epoch() || !sessionId.equals(current.holder())
                || observed.value.serverTime().toEpochMilli() >= current.expiresAtMillis() - CLOCK_MARGIN_MILLIS) {
            throw new IOException("Cloud authority expired or changed. Preserve the local copy and stop sharing.");
        }
        return observed;
    }

    private Observation observe() throws IOException, InterruptedException {
        long start = nanos.getAsLong();
        ConditionalCloudStore.Read read = store.read();
        validate(read);
        Observation result = new Observation(read, start);
        fresh(result);
        return result;
    }

    private void validate(ConditionalCloudStore.Read read) throws IOException {
        if (read == null || !worldId.equals(read.control().worldId())
                || !compatibilityHash.equals(read.control().compatibilityHash())) {
            throw new IOException("Cloud world identity or exact modpack compatibility does not match.");
        }
    }

    private CloudControl next(CloudControl before, long epoch, String holder, long expires, CloudControl.Snapshot snapshot) {
        return new CloudControl(1, before.worldId(), UUID.randomUUID().toString(), epoch,
                before.compatibilityHash(), holder, expires, snapshot);
    }

    private void fresh(Observation observed) throws IOException {
        long elapsed = nanos.getAsLong() - observed.startedAtNanos;
        if (elapsed < 0 || elapsed > MAX_OBSERVATION_NANOS) throw new IOException("Cloud response is too old to grant authority.");
        CloudControl record = observed.value.control();
        if (sessionId.equals(record.holder()) && observed.value.serverTime().toEpochMilli()
                + Duration.ofNanos(elapsed).toMillis() >= record.expiresAtMillis() - CLOCK_MARGIN_MILLIS) {
            throw new IOException("Cloud lease is too close to expiry.");
        }
    }

    private void update(Observation observed, CloudControl after) throws IOException, InterruptedException {
        fresh(observed);
        ConditionalCloudStore.Read written;
        try {
            written = store.compareAndSet(observed.value, after);
        } catch (ConditionalCloudStore.Conflict conflict) {
            throw conflict;
        } catch (IOException uncertain) {
            // A timeout can mean committed-but-unacknowledged. Never repeat the mutation blindly.
            try {
                written = store.read();
                validate(written);
                if (!after.equals(written.control())) throw new IOException("Cloud update could not be confirmed. Stop this hosting attempt.");
            } catch (IOException rereadFailed) {
                rereadFailed.addSuppressed(uncertain);
                throw rereadFailed;
            }
        }
        validate(written);
        if (!after.equals(written.control()) || observed.value.version().equals(written.version())) {
            throw new IOException("Cloud provider did not confirm the exact conditional update.");
        }
        // A delayed successful response must never leave a newly acquired/renewed lease usable.
        if (after.holder() != null && written.serverTime().toEpochMilli() >= after.expiresAtMillis() - CLOCK_MARGIN_MILLIS) {
            throw new IOException("Confirmed cloud lease has already expired.");
        }
        fresh(new Observation(written, observed.startedAtNanos));
    }
}
