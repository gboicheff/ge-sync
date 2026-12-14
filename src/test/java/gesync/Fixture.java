package gesync;

import com.google.gson.Gson;
import net.runelite.api.GrandExchangeOffer;
import static net.runelite.api.GrandExchangeOfferState.*;

// Emit packets from the actual Java serializer for the server contract test.
public final class Fixture {
    public static void main(String[] args) {
        long t = System.currentTimeMillis() - 8000;
        OfferBatch batch = new OfferBatch("main");
        Replay.Offer o = new Replay.Offer();
        GrandExchangeOffer[] slots = new GrandExchangeOffer[]{o};
        Gson gson = net.runelite.http.api.RuneLiteAPI.GSON;
        o.state = EMPTY;
        System.out.println(gson.toJson(batch.flush(slots,t)));
        o.emit(batch,t+1000,BUYING,0,0);
        o.emit(batch,t+1500,BOUGHT,2,399);
        o.emit(batch,t+2000,EMPTY,0,0);
        System.out.println(gson.toJson(batch.flush(slots,t+2500)));
        o.emit(batch,t+4000,SELLING,0,0);
        o.emit(batch,t+4500,SOLD,2,6000000001L);
        o.emit(batch,t+5000,EMPTY,0,0);
        System.out.println(gson.toJson(batch.flush(slots,t+5500)));
    }
}
