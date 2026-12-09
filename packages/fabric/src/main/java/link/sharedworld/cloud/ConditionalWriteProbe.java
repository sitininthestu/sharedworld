package link.sharedworld.cloud;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;

/** Destructive scratch-file probe: NEVER run against a gameplay control file. */
public final class ConditionalWriteProbe {
    private ConditionalWriteProbe() {}
    public static void verify(ConditionalCloudStore scratch) throws IOException, InterruptedException {
        var original = scratch.read();
        var initial = original.control();
        if (initial.epoch() != 0 || initial.holder() != null || initial.snapshot() != null) throw new IOException("Only a new, empty scratch control file may be probed.");
        var updated = scratch.compareAndSet(original, revise(initial));
        boolean conflict = false;
        try { scratch.compareAndSet(original, revise(initial)); }
        catch (ConditionalCloudStore.Conflict expected) { conflict = true; }
        if (!conflict || !updated.control().equals(scratch.read().control())) throw new IOException("Provider accepted a stale conditional write. Unsafe for shared worlds.");
        var base = scratch.read();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        Callable<Boolean> attempt = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new IOException("Probe synchronization timed out.");
            try { scratch.compareAndSet(base, revise(initial)); return true; }
            catch (ConditionalCloudStore.Conflict expected) { return false; }
        };
        try {
            Future<Boolean> a = pool.submit(attempt), b = pool.submit(attempt);
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IOException("Probe clients did not become ready.");
            start.countDown();
            boolean wonA = a.get(20, TimeUnit.SECONDS), wonB = b.get(20, TimeUnit.SECONDS);
            if (wonA == wonB) throw new IOException("Concurrent updates did not have exactly one winner.");
        } catch (ExecutionException | TimeoutException failed) { throw new IOException("Cloud concurrency probe failed."); }
        finally { start.countDown(); pool.shutdownNow(); }
        var last = scratch.read();
        if (last.control().revision().equals(base.control().revision())) throw new IOException("Probe update was not visible.");
    }
    private static CloudControl revise(CloudControl original) {
        return new CloudControl(original.format(), original.worldId(), UUID.randomUUID().toString(), 0,
                original.compatibilityHash(), null, 0, null);
    }
}
