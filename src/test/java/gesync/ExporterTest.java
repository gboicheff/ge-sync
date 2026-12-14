package gesync;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.WorldType;
import net.runelite.client.util.Filepath;
import okhttp3.OkHttpClient;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static net.runelite.api.GrandExchangeOfferState.*;
import static org.junit.Assert.*;

public class ExporterTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final Gson gson = net.runelite.http.api.RuneLiteAPI.GSON;
    private final String key = "synthetic-write-key";

    private Destination target(String name, String address) {
        return new Destination(name, "ge1 " + address + " " + key);
    }

    private Filepath root() {
        // Test directory only. Production obtains its root from Plugin.getPluginDirectory().
        return Filepath.Unchecked.getRooted(temp.getRoot().toPath());
    }

    @Test public void pluginMetadataAndDefaultConsent() {
        var descriptor = ExporterPlugin.class.getAnnotation(net.runelite.client.plugins.PluginDescriptor.class);
        assertEquals("GE Sync", descriptor.name());
        assertEquals("ge-sync", descriptor.internalName());
        assertFalse(descriptor.enabledByDefault());
    }

    @Test public void perCharacterConsentAndPairing() throws Exception {
        assertNull(Destination.identity(-1));
        assertNull(Destination.identity(0));
        String a = Destination.identity(1234L);
        String b = Destination.identity(5678L);
        assertNotEquals(a, b);
        assertTrue(a.matches("[0-9a-f]{64}"));
        Destination initial = ExporterConfig.read(root(), 1, a);
        assertNull(initial.url);
        String code = "ge1 http://127.0.0.1:3029/offers " + key;
        Destination first = new Destination(a, code);
        ExporterConfig.write(root(), 1, first);
        assertNull(ExporterConfig.read(root(), 2, a).url);
        assertNull(ExporterConfig.read(root(), 1, b).url);
        ExporterConfig.write(root(), 1, new Destination(b, "ge1 https://example.org/offers different-test-key"));
        Destination restored = ExporterConfig.read(root(), 1, a);
        assertEquals(code, restored.code());
        assertEquals(first.binding(), restored.binding());
        assertFalse(restored.matches(b));
        ExporterConfig.write(root(), 1, new Destination(a, ""));
        assertNull(ExporterConfig.read(root(), 1, a).url);
        assertEquals("different-test-key", ExporterConfig.read(root(), 1, b).key);
        assertEquals(1, temp.getRoot().listFiles().length);
    }

    @Test public void damagedLocalSettingsNeverEnableAnOutput() throws Exception {
        ExporterConfig.write(root(), 1, target("A", "https://example.org"));
        var file = temp.getRoot().listFiles()[0].toPath();
        for (String value : new String[]{"", "1\nextra", "x".repeat(2049), "   "}) {
            Files.writeString(file, value);
            assertThrows(java.io.IOException.class, () -> ExporterConfig.read(root(), 1, "A"));
        }
    }

    @Test public void separateCharacterQueuesWithoutLocalHistory() throws Exception {
        String firstId = Destination.identity(1001L);
        String secondId = Destination.identity(1002L);
        String firstCode = "ge1 https://example.org/offers " + key;
        Destination a = new Destination(firstId, firstCode);
        Destination b = new Destination(secondId, "ge1 https://example.org/offers another-synthetic-key");
        OfferBatch.Packet packet = new OfferBatch("main").flush(new GrandExchangeOffer[0], 1);
        try (Outbox first = new Outbox(root(), a, gson); Outbox second = new Outbox(root(), b, gson)) {
            assertNull(first.open());
            first.append(packet);
            assertNull(second.open());
            assertEquals(0, second.size());
            second.append(new OfferBatch("main").flush(new GrandExchangeOffer[0], 2));
        }
        try (Outbox wrong = new Outbox(root(), new Destination(secondId, firstCode), gson)) {
            assertNotNull(wrong.open());
            assertEquals(0, wrong.size());
        }
        try (Outbox restored = new Outbox(root(), new Destination(firstId, a.code()), gson)) {
            assertNull(restored.open());
            assertEquals(packet.stream, restored.head().stream);
        }
        assertEquals(0, temp.getRoot().listFiles(f -> f.getName().endsWith(".jsonl")).length);
        for (String value : new String[]{firstId, secondId, key, "1001", "1002"}) {
            assertFalse(gson.toJson(packet).replace(packet.stream, "").contains(value));
        }
    }

    @Test public void invalidCodesFailClosed() {
        for (String s : new String[]{"ge2 https://example.org " + key, "ge1 http://example.org " + key,
            "ge1 https://example.org short", "ge1 https://example.org " + key + " extra",
            "ge1 https://example.org/?secret " + key, "ge1 https://example.org/\n " + key}) {
            try {
                new Destination("a", s);
                fail("Invalid code accepted");
            } catch (IllegalArgumentException e) {
                assertFalse(e.getMessage().contains(key));
            }
        }
    }

    @Test public void replay() throws Exception { Replay.main(new String[0]); }

    @Test public void accountAndEconomy() {
        Destination selected = target("A B", "https://example.org");
        assertTrue(selected.matches("A B"));
        assertFalse(selected.matches("Other"));
        assertFalse(selected.matches(null));
        assertEquals("main", SessionGate.economy(EnumSet.noneOf(WorldType.class)));
        assertEquals("hc", SessionGate.economy(EnumSet.of(WorldType.MEMBERS, WorldType.HARDCORE_MAIN)));
        for (WorldType t : new WorldType[]{WorldType.BETA_WORLD, WorldType.SEASONAL, WorldType.DEADMAN,
            WorldType.PVP_ARENA, WorldType.TOURNAMENT_WORLD, WorldType.FRESH_START_WORLD}) {
            assertNull(SessionGate.economy(EnumSet.of(t, WorldType.MEMBERS)));
        }
        for (String url : new String[]{"http://example.org", "https://user:secret@example.org",
            "https://example.org?key=test", "https://example.org/#secret", "invalid"}) {
            try {
                target("One", url);
                fail("Invalid destination accepted");
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().contains("secret"));
            }
        }
    }

    @Test public void loginHopAndSwitch() {
        SessionGate gate = new SessionGate();
        Destination target = target("One", "https://example.org");
        EnumSet<WorldType> main = EnumSet.of(WorldType.MEMBERS);
        String eligible = SessionGate.select(target, "One", main);
        for (int i = 0; i < 4; i++) assertFalse(gate.tick(eligible));
        assertTrue(gate.tick(eligible));
        String other = SessionGate.select(target, "Two", main);
        assertFalse(gate.accepts(other));
        assertFalse(gate.tick(other));
        assertFalse(gate.accepts(eligible));
        for (int i = 0; i < 4; i++) assertFalse(gate.tick(eligible));
        gate.reset();
        for (int i = 0; i < 4; i++) assertFalse(gate.tick(eligible));
        assertTrue(gate.tick(eligible));
        assertFalse(gate.tick("hc"));
        assertFalse(gate.accepts("main"));
    }

    @Test public void mixedPriceSalePreservesEveryCumulativeObservation() {
        Replay.Offer offer = new Replay.Offer() {
            @Override public int getTotalQuantity() { return 20; }
            @Override public long getPrice() { return 59000; }
        };
        OfferBatch stream = new OfferBatch("main");
        GrandExchangeOffer[] slots = {offer};
        offer.state = SELLING;
        stream.flush(slots, 1);
        offer.emit(stream, 2, SELLING, 1, 59101);
        OfferBatch.Packet first = stream.flush(slots, 3);
        offer.emit(stream, 4, SELLING, 4, 236101);
        offer.emit(stream, 5, SELLING, 4, 236101);
        OfferBatch.Packet partial = stream.flush(slots, 6);
        offer.emit(stream, 7, CANCELLED_SELL, 4, 236101);
        offer.emit(stream, 8, EMPTY, 0, 0);
        OfferBatch.Packet end = stream.flush(slots, 9);
        assertEquals("59101", first.slots.get(0).spent);
        assertEquals(1, first.slots.get(0).filled);
        assertEquals("59000", partial.slots.get(0).price);
        assertEquals(4, partial.slots.get(0).filled);
        assertEquals("236101", partial.slots.get(0).spent);
        assertEquals(2, partial.changes.size());
        assertEquals(2, partial.changes.get(0).sequence);
        assertEquals(4, partial.changes.get(0).observedAt);
        assertEquals("236101", partial.changes.get(1).offer.spent);
        assertEquals("236101", end.changes.get(0).offer.spent);
        assertEquals("EMPTY", end.slots.get(0).state);
        assertEquals(5, end.changes.get(1).sequence);
    }

    @Test public void longSessionAndMissingSlots() {
        Replay.Offer offer = new Replay.Offer();
        offer.state = BUYING;
        GrandExchangeOffer[] slots = new GrandExchangeOffer[8];
        java.util.Arrays.fill(slots, offer);
        OfferBatch stream = new OfferBatch("hc");
        assertTrue(stream.differs(slots));
        assertEquals(8, stream.flush(slots, 0).slots.size());
        assertFalse(stream.differs(slots));
        slots[7] = null;
        for (int i = 1; i <= 10000; i++) {
            offer.emit(stream, i, BUYING, 1, 150);
            OfferBatch.Packet p = stream.flush(slots, i);
            assertEquals(i + 1, p.batch);
            assertEquals(i, p.changes.get(0).sequence);
            assertEquals(7, p.slots.size());
            assertEquals(0, stream.size());
        }
        offer.state = EMPTY;
        assertTrue(stream.differs(slots));
    }

    @Test public void disconnectedCharacterCannotQueueOrPersistEvents() throws Exception {
        Destination idle = ExporterConfig.read(root(), 1, "One");
        assertNull(idle.url);
        assertThrows(IllegalArgumentException.class, () -> new Outbox(root(), idle, gson));
        assertEquals(0, temp.getRoot().listFiles().length);
    }

    @Test public void restartAndIsolation() throws Exception {
        String url = "https://example.org/offers";
        Destination d = target("One", url);
        OfferBatch stream = new OfferBatch("main");
        Replay.Offer o = new Replay.Offer();
        o.emit(stream, 1, CANCELLED_BUY, 1, 123);
        OfferBatch.Packet packet = stream.flush(new GrandExchangeOffer[]{o}, 2);
        try (Outbox first = new Outbox(root(), d, gson); Outbox second = new Outbox(root(), d, gson)) {
            assertNull(first.open());
            assertNotNull(second.open());
            first.append(packet);
            first.append(stream.flush(new GrandExchangeOffer[]{o}, 3));
        }
        for (Destination other : new Destination[]{target("Two", url), target("One", url + "/other")}) {
            try (Outbox j = new Outbox(root(), other, gson)) {
                assertNotNull(j.open());
            }
        }
        try (Outbox j = new Outbox(root(), d, gson)) {
            assertNull(j.open());
            assertEquals(gson.toJson(packet), gson.toJson(j.head()));
            j.acknowledge();
        }
        try (Outbox j = new Outbox(root(), d, gson)) {
            assertNull(j.open());
            assertEquals(2, j.head().batch);
            assertEquals(1, j.size());
        }
    }

    @Test public void incompletePacketCannotBeReplayed() throws Exception {
        Destination d = target("One", "https://example.org");
        try (Outbox j = new Outbox(root(), d, gson)) {
            assertNull(j.open());
        }
        Filepath file = root().joinSegment(Destination.digest(key)).joinSegment("pending.json");
        file.write(gson.toJson(java.util.Map.of("binding", d.binding(), "packets", java.util.List.of(java.util.Map.of()))));
        try (Outbox restored = new Outbox(root(), d, gson)) {
            assertThrows(java.io.IOException.class, restored::open);
            assertNull(restored.head());
        }
    }

    @Test public void corruptQueueFailsClosed() throws Exception {
        Destination d = target("One", "https://example.org");
        try (Outbox j = new Outbox(root(), d, gson)) {
            assertNull(j.open());
            j.append(new OfferBatch("main").flush(new GrandExchangeOffer[0], 10));
        }
        Filepath file = root().joinSegment(Destination.digest(key)).joinSegment("pending.json");
        file.write("{broken");
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        Delivery delivery = new Delivery(this::root, d, gson, null, Runnable::run, messages::add);
        delivery.submit(null, 20, false);
        assertTrue(delivery.paused());
        assertTrue(messages.remove().contains("pending.json"));
        delivery.stop();
        assertEquals(7, file.size());
    }

    @Test public void queueBoundAndOfflineCapture() throws Exception {
        Destination d = target("One", "https://example.org");
        OfferBatch stream = new OfferBatch("main");
        LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        Delivery delivery = new Delivery(this::root, d, gson, null, Runnable::run, messages::add);
        for (int i = 0; i <= Outbox.LIMIT; i++) {
            delivery.submit(stream.flush(new GrandExchangeOffer[0], i), i, false);
        }
        assertTrue(delivery.paused());
        assertTrue(messages.remove().contains("Queue full"));
        delivery.stop();
        try (Outbox j = new Outbox(root(), d, gson)) {
            assertNull(j.open());
            assertEquals(Outbox.LIMIT, j.size());
            assertEquals(1, j.head().batch);
        }
    }

    @Test public void realDeliveryRetryAndRejection() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        LinkedBlockingQueue<String> bodies = new LinkedBlockingQueue<>();
        AtomicInteger code = new AtomicInteger(503);
        server.createContext("/", exchange -> {
            try {
                if (("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    bodies.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
                if (code.get() != 0) exchange.sendResponseHeaders(code.get(), -1);
            } finally { exchange.close(); }
        });
        server.start();
        OkHttpClient client = ExporterPlugin.senderFor(new OkHttpClient());
        try {
            Destination d = target("One", "http://127.0.0.1:" + server.getAddress().getPort());
            LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
            OfferBatch stream = new OfferBatch("main");
            long now = System.currentTimeMillis();
            for (int result : new int[]{0, 503, 408, 401, 403, 200, 302, 409, 400, 429}) {
                code.set(result);
                Delivery delivery = new Delivery(this::root, d, gson, client, Runnable::run, messages::add);
                try {
                    delivery.submit(stream.flush(new GrandExchangeOffer[0], now), now, true);
                    String status = messages.poll(5, TimeUnit.SECONDS);
                    assertNotNull(status);
                    String sent = bodies.remove();
                    if (result == 0 || result == 503 || result == 408 || result == 429) {
                        assertTrue(status.contains("Retrying"));
                        delivery.submit(null, now, true);
                        assertTrue(bodies.isEmpty());
                        code.set(204);
                        delivery.submit(null, now + 100000, true);
                        assertTrue(messages.poll(5, TimeUnit.SECONDS).matches("Synced|Catching.*"));
                        assertEquals(sent, bodies.remove());
                    } else {
                        assertTrue(status.startsWith("Paused"));
                        assertTrue(delivery.paused());
                    }
                } finally { delivery.stop(); }
            }
        } finally {
            server.stop(0);
            client.dispatcher().executorService().shutdown();
            client.connectionPool().evictAll();
        }
    }
}
