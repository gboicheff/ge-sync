package gesync;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Set;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.events.GrandExchangeOfferChanged;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import static net.runelite.api.GrandExchangeOfferState.*;

// Synthetic messages only. Neither launches RuneLite nor opens player files.
public final class Replay {
    static class Offer implements GrandExchangeOffer {
        GrandExchangeOfferState state;
        int filled;
        long spent;
        public int getQuantitySold() { return filled; }
        public int getItemId() { return 565; }
        public int getTotalQuantity() { return 2; }
        public long getPrice() { return 3_000_000_000L; }
        public long getSpent() { return spent; }
        public GrandExchangeOfferState getState() { return state; }

        void emit(OfferBatch stream, long time, GrandExchangeOfferState status, int qty, long gp) {
            state = status;
            filled = qty;
            spent = gp;
            GrandExchangeOfferChanged event = new GrandExchangeOfferChanged();
            event.setSlot(0);
            event.setOffer(this);
            stream.capture(event, time);
        }
    }

    static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) throws IOException {
        Gson gson = net.runelite.http.api.RuneLiteAPI.GSON;
        OfferBatch stream = new OfferBatch("main");
        Offer offer = new Offer();
        GrandExchangeOffer[] slots = new GrandExchangeOffer[8];
        slots[0] = offer;
        offer.state = EMPTY;
        OfferBatch.Packet baseline = stream.flush(slots, 0);
        offer.emit(stream, 1000, SELLING, 0, 0);
        offer.emit(stream, 1600, SELLING, 1, 3_000_000_001L);
        offer.emit(stream, 2200, SOLD, 2, 6_000_000_001L);
        offer.emit(stream, 2500, EMPTY, 0, 0);
        OfferBatch.Packet first = stream.flush(slots, 10000);
        check(gson.toJson(first.slots).equals(gson.toJson(baseline.slots)));
        check(first.changes.size() == 4 && first.changes.get(0).offer.filled == 0);
        check(first.changes.get(2).offer.spent.equals("6000000001"));
        check(first.slots.size() == 1);
        offer.emit(stream, 11000, BUYING, 0, 0);
        offer.emit(stream, 12000, BUYING, 1, 199);
        offer.emit(stream, 13000, CANCELLED_BUY, 1, 199);
        offer.emit(stream, 14000, EMPTY, 0, 0);
        offer.emit(stream, 15000, BUYING, 0, 0);
        OfferBatch.Packet second = stream.flush(slots, 20000);
        check(second.slots.get(0).state.equals("BUYING"));

        // Network receiver for this one stream. Model out-of-order retries.
        Set<Long> seen = new HashSet<>();
        long[] latest = {0};
        String[] active = {""};
        long[] purchasesAndSales = {0,0};
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/offers", exchange -> {
            try {
                JsonObject packet = new JsonParser().parse(new java.io.InputStreamReader(
                    exchange.getRequestBody(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                check(packet.get("schema").getAsString().equals("ge-events/1"));
                long batch = packet.get("batch").getAsLong();
                if (batch > latest[0]) {
                    latest[0] = batch;
                    active[0] = packet.getAsJsonArray("slots").get(0).getAsJsonObject().get("state").getAsString();
                }
                for (JsonElement element : packet.getAsJsonArray("changes")) {
                    JsonObject change = element.getAsJsonObject();
                    if (!seen.add(change.get("sequence").getAsLong())) continue;
                    JsonObject slot = change.getAsJsonObject("offer");
                    String state = slot.get("state").getAsString();
                    long gp = slot.get("spent").getAsLong();
                    if (state.equals("SOLD")) purchasesAndSales[1] += gp;
                    if (state.equals("CANCELLED_BUY")) purchasesAndSales[0] += gp;
                }
                exchange.sendResponseHeaders(204,-1);
            } finally { exchange.close(); }
        });
        server.start();
        try {
            HttpUrl url = HttpUrl.get("http://127.0.0.1:" + server.getAddress().getPort() + "/offers");
            OkHttpClient client = new OkHttpClient.Builder().followRedirects(false).build();
            for (OfferBatch.Packet packet : new OfferBatch.Packet[]{second,first,first,second}) {
                try (Response response = client.newCall(packet.request(gson,url)).execute()) {
                    check(response.code() == 204);
                }
            }
        } finally { server.stop(0); }
        check(seen.size()==9 && active[0].equals("BUYING"));
        check(purchasesAndSales[0]==199 && purchasesAndSales[1]==6_000_000_001L);
        System.out.println("PASS: snapshot missed fast sale, batched events preserved it. 9 changes, 2 terminals, 1 open offer after replay.");
    }
}
