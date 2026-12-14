package gesync;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.events.GrandExchangeOfferChanged;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;

/**
 * An ordered stream of changes plus a periodic snapshot. Create one stream per
 * character, economy and login. Only call from the client thread after opt-in.
 */
final class OfferBatch {
    static final class Slot {
        final int slot;
        final String state;
        final int itemId, total, filled;
        // Decimal strings avoid both int truncation and JS number precision loss.
        final String price, spent;

        Slot(int slot, GrandExchangeOffer offer) {
            if (slot < 0 || slot >= 8) throw new IllegalArgumentException("Invalid slot");
            this.slot = slot;
            boolean empty = offer.getState() == GrandExchangeOfferState.EMPTY;
            state = offer.getState().name();
            itemId = empty ? 0 : offer.getItemId();
            total = empty ? 0 : offer.getTotalQuantity();
            filled = empty ? 0 : offer.getQuantitySold();
            price = empty ? "0" : Long.toString(offer.getPrice());
            spent = empty ? "0" : Long.toString(offer.getSpent());
        }
    }

    static final class Change {
        final long sequence, observedAt;
        final Slot offer;

        Change(long sequence, long observedAt, Slot offer) {
            this.sequence = sequence;
            this.observedAt = observedAt;
            this.offer = offer;
        }
    }

    static final class Packet {
        final String schema = "ge-events/1";
        final String stream, economy;
        final long batch, observedAt;
        final List<Change> changes;
        final List<Slot> slots;

        Packet(String stream, String economy, long batch, long now, List<Change> changes, List<Slot> slots) {
            this.stream = stream;
            this.economy = economy;
            this.batch = batch;
            observedAt = now;
            this.changes = List.copyOf(changes);
            this.slots = List.copyOf(slots);
        }

        Request request(Gson gson, HttpUrl endpoint) {
            if (!endpoint.isHttps() && !(endpoint.host().equals("127.0.0.1") || endpoint.host().equals("::1"))) {
                throw new IllegalArgumentException("HTTPS required outside loopback");
            }
            return new Request.Builder().url(endpoint)
                .post(RequestBody.create(MediaType.get("application/json"), gson.toJson(this))).build();
        }
    }

    private final String stream = UUID.randomUUID().toString();
    private final String economy;
    private final List<Change> changes = new ArrayList<>();
    private long sequence, batch;
    private final Slot[] latest = new Slot[8];

    boolean differs(GrandExchangeOffer[] offers) {
        for (int i = 0; i < offers.length; i++) {
            GrandExchangeOffer o = offers[i];
            if (o == null || o.getState() == null) {
                if (latest[i] != null) return true;
                continue;
            }
            Slot last = latest[i];
            if (last == null || !last.state.equals(o.getState().name())) return true;
            if (o.getState() != GrandExchangeOfferState.EMPTY &&
                (last.itemId != o.getItemId() || last.total != o.getTotalQuantity()
                || last.filled != o.getQuantitySold() || Long.parseLong(last.price) != o.getPrice()
                || Long.parseLong(last.spent) != o.getSpent())) return true;
        }
        for (int i = offers.length; i < latest.length; i++) {
            if (latest[i] != null) return true;
        }
        return false;
    }

    OfferBatch(String economy) {
        if (!economy.equals("main") && !economy.equals("hc")) throw new IllegalArgumentException("Unsupported economy");
        this.economy = economy;
    }

    void capture(GrandExchangeOfferChanged event, long now) {
        // Copy values immediately. The client can mutate an offer before flush.
        Slot slot = new Slot(event.getSlot(), event.getOffer());
        latest[slot.slot] = slot;
        changes.add(new Change(++sequence, now, slot));
    }

    int size() { return changes.size(); }

    Packet flush(GrandExchangeOffer[] offers, long now) {
        List<Slot> slots = new ArrayList<>();
        // A zero-length array is a boundary flush using the last copied observations.
        if (offers.length > 0) java.util.Arrays.fill(latest, null);
        for (int i = 0; i < offers.length; i++) {
            // Missing is unknown. Only an explicit EMPTY means a free slot.
            if (offers[i] != null && offers[i].getState() != null) latest[i] = new Slot(i, offers[i]);
        }
        for (Slot slot : latest) {
            if (slot != null) slots.add(slot);
        }
        Packet result = new Packet(stream, economy, ++batch, now, changes, slots);
        changes.clear();
        return result;
    }
}
