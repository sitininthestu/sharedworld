package link.sharedworld.cloud;

import link.sharedworld.compat.CompatibilityProfile;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Dependency-free checks of actual production policy, also invoked from JUnit. */
public final class CloudAuthorityChecks {
    static final String WORLD = "11111111-1111-1111-1111-111111111111";
    static final String HASH = "a".repeat(64);
    private static int checks;
    public static void main(String[] args) throws Exception { System.out.println(run() + " direct-cloud authority checks passed."); }
    public static synchronized int run() throws Exception {
        checks = 0;
        codec(); lifecycle(); lostResponses(); expiration(); simultaneousEntry(); providerProbe(); fingerprints(); snapshotVerification();
        return checks;
    }
    static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    @FunctionalInterface interface Action { void run() throws Exception; }
    static void denied(Action action, String message) throws Exception {
        try { action.run(); throw new AssertionError(message); }
        catch (IOException | IllegalArgumentException expected) { checks++; }
    }
    static void codec() throws Exception {
        CloudControl empty = CloudControl.idle(WORLD, HASH);
        check(empty.equals(CloudControlCodec.decode(CloudControlCodec.encode(empty))), "control roundtrip");
        denied(() -> CloudControlCodec.decode("broken"), "unknown format");
        denied(() -> CloudControlCodec.decode(CloudControlCodec.encode(empty) + "A"), "trailing bytes");
        denied(() -> new CloudControl(2, WORLD, UUID.randomUUID().toString(), 0, HASH, null, 0, null), "future format");
        denied(() -> new CloudControl.Snapshot("../secret", HASH, 1), "snapshot path");
        denied(() -> new CloudControl.Snapshot("file", HASH, 0), "empty snapshot");
        for (String bad : List.of("*", "* ", "W/\"old\"", "old", "\"a\"\r\nInjected: yes", "\"a\", \"b\"")) {
            denied(() -> new ConditionalCloudStore.Read(empty, bad, Instant.EPOCH), "not one strong ETag");
        }
    }
    static void lifecycle() throws Exception {
        var store = new MemoryStore();
        var first = client(store); var second = client(store);
        var owned = first.acquire(false);
        check(owned.authority().epoch() == 1 && !owned.recovered(), "first member claims epoch");
        check(store.value.holder().equals(owned.authority().sessionId()), "holder bound to session");
        denied(() -> second.acquire(false), "second member cannot take active world");
        denied(() -> client(store, "b".repeat(64)).acquire(false), "incompatible cannot enter");
        denied(() -> second.renew(owned.authority()), "authority cannot be used in another attempt");
        var snapshot = verified("immutable_blob_1", 1024);
        first.commit(owned.authority(), snapshot);
        first.renew(owned.authority());
        check(snapshot.pointer().equals(store.value.snapshot()), "renew keeps committed save");
        long revisionBefore = store.version;
        first.finish(owned.authority(), snapshot);
        check(store.version == revisionBefore + 1 && store.value.holder() == null, "final pointer and release are one write");
        var next = second.acquire(false);
        check(next.authority().epoch() == 2 && next.snapshot().equals(snapshot.pointer()), "invited next member gets latest verified pointer");
        denied(() -> first.commit(owned.authority(), verified("old_blob", 1)), "old epoch cannot replace newer save");
        check(snapshot.pointer().equals(store.value.snapshot()), "stale writer preserved latest save");
        var wrongWorld = new CloudLeaseClient(store, UUID.randomUUID().toString(), HASH);
        denied(() -> wrongWorld.acquire(false), "cloud object cannot impersonate another world");
    }
    static void lostResponses() throws Exception {
        var store = new MemoryStore();
        var cloud = client(store);
        store.loseNextAck = true;
        var owned = cloud.acquire(false);
        check(store.value.holder().equals(owned.authority().sessionId()), "lost acquire ack reconciles exact nonce");
        check(store.writes == 1, "uncertain acquire was not repeated");
        store.loseNextAck = true;
        var saved = verified("blob", 42);
        cloud.finish(owned.authority(), saved);
        check(store.writes == 2 && saved.pointer().equals(store.value.snapshot()) && store.value.holder() == null, "lost final ack reconciles without double release");
        var unknown = new MemoryStore();
        unknown.failRead = false;
        var wrapper = new ConditionalCloudStore() {
            public Read read() throws IOException { return unknown.read(); }
            public Read compareAndSet(Read expected, CloudControl value) throws IOException {
                unknown.compareAndSet(expected, value); unknown.failRead = true; throw new IOException("lost response");
            }
        };
        denied(() -> client(wrapper).acquire(false), "ambiguous write plus failed reread grants no authority");
        check(unknown.writes == 1, "no blind retries on unavailable storage");
    }
    static void expiration() throws Exception {
        var store = new MemoryStore(); var old = client(store); var next = client(store);
        var owned = old.acquire(false);
        var saved = verified("last_good_blob", 99);
        old.commit(owned.authority(), saved);
        store.now = store.now.plusMillis(CloudLeaseClient.LEASE_MILLIS);
        denied(() -> old.renew(owned.authority()), "expired owner cannot revive old epoch");
        denied(() -> next.acquire(true), "clock margin delays takeover");
        store.now = store.now.plusMillis(CloudLeaseClient.CLOCK_MARGIN_MILLIS + 1);
        denied(() -> next.acquire(false), "unclean exit requires acknowledgement");
        var recovered = next.acquire(true);
        check(recovered.recovered() && recovered.snapshot().equals(saved.pointer()), "recovery uses last committed snapshot");
        denied(() -> old.finish(owned.authority(), verified("stale", 5)), "expired final save cannot overwrite successor");
        check(store.value.epoch() == 2 && store.value.snapshot().equals(saved.pointer()), "successor preserved");
        var slow = new MemoryStore(); var clock = new AtomicLong();
        var delayed = new ConditionalCloudStore() {
            public Read read() throws IOException { var read = slow.read(); clock.set(11_000_000_000L); return read; }
            public Read compareAndSet(Read old, CloudControl value) throws IOException { return slow.compareAndSet(old, value); }
        };
        denied(() -> new CloudLeaseClient(delayed, WORLD, HASH, clock::get).acquire(false), "suspended observation cannot grant authority");
        check(slow.writes == 0, "stale response made no writes");
        var revoked = new MemoryStore(); var revokedClient = client(revoked); var grant = revokedClient.acquire(false);
        revoked.failRead = true;
        denied(() -> revokedClient.commit(grant.authority(), saved), "revoked access stops snapshot commits");
    }
    static void simultaneousEntry() throws Exception {
        for (int round = 0; round < 20; round++) {
            var memory = new MemoryStore(); var barrier = new CyclicBarrier(2); var reads = new AtomicInteger();
            ConditionalCloudStore racing = new ConditionalCloudStore() {
                public Read read() throws IOException, InterruptedException {
                    var value = memory.read();
                    if (reads.incrementAndGet() <= 2) try { barrier.await(5, TimeUnit.SECONDS); }
                    catch (BrokenBarrierException | TimeoutException error) { throw new IOException(error); }
                    return value;
                }
                public Read compareAndSet(Read expected, CloudControl replacement) throws IOException { return memory.compareAndSet(expected, replacement); }
            };
            var executor = Executors.newFixedThreadPool(2);
            try {
                Callable<Boolean> enter = () -> { try { client(racing).acquire(false); return true; } catch (IOException lost) { return false; } };
                var a = executor.submit(enter); var b = executor.submit(enter);
                check(a.get(10, TimeUnit.SECONDS) != b.get(10, TimeUnit.SECONDS), "simultaneous first entries have one winner");
                check(memory.writes == 1 && memory.value.epoch() == 1, "losing entry did not modify authority");
            } finally { executor.shutdownNow(); }
        }
    }
    static void providerProbe() throws Exception {
        var good = new MemoryStore(); ConditionalWriteProbe.verify(good);
        check(good.value.epoch() == 0 && good.value.snapshot() == null, "scratch probe stays unowned");
        var bad = new MemoryStore() {
            @Override public synchronized Read compareAndSet(Read expected, CloudControl replacement) throws IOException {
                return super.compareAndSet(read(), replacement); // Simulate a provider ignoring If-Match.
            }
        };
        denied(() -> ConditionalWriteProbe.verify(bad), "provider ignoring If-Match is rejected");
        var used = new MemoryStore(); client(used).acquire(false);
        denied(() -> ConditionalWriteProbe.verify(used), "probe refuses a world that has started");
    }
    static void fingerprints() {
        var a = new CompatibilityProfile(1, "26.2", "fabric", "0.20.1", Map.of("z", "1", "a", "2"), Map.of());
        var b = new CompatibilityProfile(1, "26.2", "fabric", "0.20.1", Map.of("a", "2", "z", "1"), Map.of());
        var c = new CompatibilityProfile(1, "26.2", "fabric", "0.20.1", Map.of("a", "3", "z", "1"), Map.of());
        check(CompatibilityFingerprint.of(a).equals(CompatibilityFingerprint.of(b)), "canonical inventory order");
        check(!CompatibilityFingerprint.of(a).equals(CompatibilityFingerprint.of(c)), "exact version digest");
    }
    static VerifiedCloudSnapshot verified(String id, int size) throws Exception {
        byte[] bytes = new byte[size];
        String hash = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        return VerifiedCloudSnapshot.verify(WORLD, new CloudControl.Snapshot(id, hash, size), new java.io.ByteArrayInputStream(bytes));
    }
    static void snapshotVerification() throws Exception {
        var correct = verified("snapshot", 128);
        check(correct.pointer().bytes() == 128, "streaming snapshot proof");
        denied(() -> VerifiedCloudSnapshot.verify(WORLD, correct.pointer(), new java.io.ByteArrayInputStream(new byte[127])), "truncated snapshot");
        denied(() -> VerifiedCloudSnapshot.verify(WORLD, correct.pointer(), new java.io.ByteArrayInputStream(new byte[129])), "oversized snapshot");
        byte[] corrupt = new byte[128]; corrupt[5] = 1;
        denied(() -> VerifiedCloudSnapshot.verify(WORLD, correct.pointer(), new java.io.ByteArrayInputStream(corrupt)), "corrupt snapshot");
        var other = VerifiedCloudSnapshot.verify(UUID.randomUUID().toString(), correct.pointer(), new java.io.ByteArrayInputStream(new byte[128]));
        var cloud = client(new MemoryStore()); var authority = cloud.acquire(false).authority();
        denied(() -> cloud.finish(authority, other), "snapshot proof cannot cross world boundary");
    }
    static CloudLeaseClient client(ConditionalCloudStore store) { return client(store, HASH); }
    static CloudLeaseClient client(ConditionalCloudStore store, String hash) { return new CloudLeaseClient(store, WORLD, hash); }
    static class MemoryStore implements ConditionalCloudStore {
        CloudControl value = CloudControl.idle(WORLD, HASH);
        Instant now = Instant.ofEpochMilli(1_000_000);
        long version = 1; int writes; boolean loseNextAck; boolean failRead;
        public synchronized Read read() throws IOException {
            if (failRead) throw new IOException("storage unavailable or access revoked");
            return new Read(value, "\"v" + version + "\"", now);
        }
        public synchronized Read compareAndSet(Read expected, CloudControl replacement) throws IOException {
            if (!expected.version().equals(read().version())) throw new Conflict();
            value = replacement; version++; writes++;
            if (loseNextAck) { loseNextAck = false; throw new IOException("response lost after committing"); }
            return read();
        }
    }
}
