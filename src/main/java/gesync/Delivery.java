package gesync;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.runelite.client.util.Filepath;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

// One writer per configuration. Network callbacks rejoin the same serial executor.
final class Delivery {
    interface Directory { Filepath get() throws IOException; }
    private final Directory directory;
    private final Destination target;
    private final Gson gson;
    private final OkHttpClient http;
    private final Executor worker;
    private final Consumer<String> status;
    private final AtomicInteger scheduled = new AtomicInteger();
    private Outbox outbox;
    private volatile Call active;
    private volatile boolean stopped, paused, online;
    private volatile int backlog;
    private OfferBatch.Packet deferredBaseline;
    private long nextAttempt;
    private int failures;

    Delivery(Directory directory, Destination target, Gson gson, OkHttpClient http,
             Executor worker, Consumer<String> status) {
        this.directory = directory;
        this.target = target;
        this.gson = gson;
        this.http = http;
        this.worker = worker;
        this.status = status;
    }

    boolean busy() { return backlog > 0 || scheduled.get() > 0; }

    boolean paused() { return paused; }

    void offline() {
        online = false;
        Call call = active;
        if (call != null) call.cancel();
    }

    void stop() {
        stopped = true;
        offline();
        worker.execute(() -> {
            try {
                if (outbox != null) outbox.close();
            } catch (IOException ignored) {
                // No more work for this configuration.
            }
        });
    }

    void submit(OfferBatch.Packet packet, long now, boolean connected) {
        online = connected;
        if (stopped || paused || (packet == null && scheduled.get() != 0)) return;
        if (scheduled.incrementAndGet() > Outbox.LIMIT) {
            scheduled.decrementAndGet();
            pause("Disk backlog full. Check storage and restart. Some changes were missed.");
            return;
        }
        worker.execute(() -> {
            try {
                if (paused) return;
                if (outbox == null) {
                    outbox = new Outbox(directory.get(), target, gson);
                    String problem = outbox.open();
                    if (problem != null) {
                        outbox.close();
                        pause(problem);
                        return;
                    }
                }
                if (packet != null) {
                    if (outbox.size() == Outbox.LIMIT) {
                        // Always let a restarted sender drain a full saved outbox.
                        if (packet.batch == 1 && deferredBaseline == null) {
                            deferredBaseline = packet;
                            status.accept("Queue full. Waiting for receiver before saving the baseline.");
                        } else {
                            pause("Queue full. Restore receiver and restart. Some changes were missed.");
                        }
                    } else {
                        outbox.append(packet);
                    }
                }
                backlog = outbox.size();
                if (!stopped && !paused && online && active == null
                    && outbox.head() != null && now >= nextAttempt) {
                    send(outbox.head());
                }
            } catch (IOException | RuntimeException e) {
                pause("Check disk space and pending.json. Restart after repair. Changes may be missing.");
            } finally {
                scheduled.decrementAndGet();
            }
        });
    }

    private void pause(String message) {
        paused = true;
        status.accept("Paused. " + message);
    }

    private void send(OfferBatch.Packet packet) {
        Request request = packet.request(gson, target.url).newBuilder()
            .header("Authorization", "Bearer " + target.key).build();
        Call call = http.newCall(request);
        active = call;
        if (stopped || !online) {
            active = null;
            return;
        }
        call.enqueue(new Callback() {
            public void onFailure(Call call, IOException e) { finish(call, 0); }
            public void onResponse(Call call, Response response) {
                try (Response r = response) { finish(call, r.code()); }
            }
        });
    }

    private void finish(Call call, int code) {
        worker.execute(() -> {
            if (stopped || call != active) return;
            active = null;
            if (call.isCanceled() || paused) return;
            long now = System.currentTimeMillis();
            if (code == 204) {
                try {
                    outbox.acknowledge();
                    if (deferredBaseline != null) {
                        outbox.append(deferredBaseline);
                        deferredBaseline = null;
                    }
                    backlog = outbox.size();
                    failures = 0;
                    nextAttempt = now + 1100;
                    status.accept(outbox.size() == 0 ? "Synced" : "Catching up. Pending batches " + outbox.size());
                } catch (IOException | RuntimeException e) {
                    pause("Cannot save acknowledgement. Check disk and restart.");
                }
            } else if (code == 0 || code >= 500 || code == 429 || code == 408) {
                int seconds = 1 << Math.min(++failures, 6);
                nextAttempt = now + seconds * 1000L;
                status.accept((code == 0 ? "Network error" : "HTTP " + code) + ". Retrying in " + seconds + "s.");
            } else if (code == 401 || code == 403) {
                pause("Disconnect and paste a fresh connection code.");
            } else if (code == 409) {
                pause("Check conflicting imports or another sender.");
            } else if (code == 400) {
                pause("Check computer clock, packet age and receiver format.");
            } else {
                pause("Expected HTTP 204, received " + code + ". Check receiver URL.");
            }
        });
    }
}
