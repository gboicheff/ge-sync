package gesync;

import com.google.common.util.concurrent.MoreExecutors;
import com.google.gson.Gson;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.Player;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import okhttp3.OkHttpClient;

@PluginDescriptor(name="GE Sync", internalName="ge-sync", enabledByDefault=false,
    description="Sync Grand Exchange offers and trades with a receiver you choose",
    tags={"ge", "export", "sync", "trade", "history"})
public class ExporterPlugin extends Plugin {
    @Inject private Client client;
    @Inject private ConfigManager manager;
    @Inject private OkHttpClient http;
    @Inject private Gson gson;
    @Inject private ScheduledExecutorService executor;
    @Inject private ClientToolbar toolbar;

    private StatusPanel panel;
    private NavigationButton button;
    private Executor worker;
    private OkHttpClient sender;
    private Destination target;
    private Delivery delivery;
    private OfferBatch stream;
    private final SessionGate gate = new SessionGate();
    private long lastFlush;
    private String character;
    private FutureTask<Destination> settings;
    private volatile int generation;

    private Destination pending;
    private long profile;

    @Override protected synchronized void startUp() {
        if (worker == null) worker = MoreExecutors.sequentialExecutor(executor);
        sender = senderFor(http);
        panel = new StatusPanel();
        button = panel.button();
        toolbar.addNavigation(button);
    }

    static OkHttpClient senderFor(OkHttpClient http) {
        return http.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .callTimeout(15, TimeUnit.SECONDS).build();
    }

    @Override protected synchronized void shutDown() {
        reset();
        toolbar.removeNavigation(button);
        sender = null;
        panel = null;
    }

    private void reset() {
        generation++;
        pending = null;
        disconnect();
        if (delivery != null) delivery.stop();
        delivery = null;
        target = null;
        character = null;
        settings = null;
    }

    private String identity() {
        if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null ||
            manager.getProfile() == null || SessionGate.economy(client.getWorldType()) == null) return null;
        return Destination.identity(client.getAccountHash());
    }

    private String selected() {
        String id = identity();
        if (target == null || id == null || profile != manager.getProfile().getId()) return null;
        return SessionGate.select(target, id, client.getWorldType());
    }

    private synchronized void request(int session, Destination change) {
        if (generation == session && sender != null) pending = change;
    }

    private void loadSettings(String id, long profileId, Destination change) {
        character = id;
        profile = profileId;
        // A confirmed write survives logout. Only the matching session can consume its result.
        settings = new FutureTask<>(() -> {
            var root = getPluginDirectory();
            if (change == null) return ExporterConfig.read(root, profileId, id);
            ExporterConfig.write(root, profileId, change);
            return change;
        });
        worker.execute(settings);
    }

    private void configure(String displayName) {
        String error = null;
        try {
            target = settings.get(); // isDone checked by onGameTick
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException e) {
            target = new Destination(character, "");
            error = "Paused. Cannot load or save settings. Previous settings may resume on restart. Check disk and reconnect.";
        }
        settings = null;
        StatusPanel current = panel;
        int session = generation;
        current.showCharacter(displayName, target, change -> request(session, change));
        if (error != null) current.update(error);
        if (target.url == null) return;
        delivery = new Delivery(this::getPluginDirectory, target, gson, sender, worker, message ->
            SwingUtilities.invokeLater(() -> {
                if (generation == session) current.update(message);
            }));
    }

    private void disconnect() {
        if (delivery != null) {
            delivery.offline();
            if (stream != null && stream.size() > 0) {
                long now = System.currentTimeMillis();
                delivery.submit(stream.flush(new GrandExchangeOffer[0], now), now, false);
            }
        }
        stream = null;
        gate.reset();
    }

    @Subscribe public synchronized void onGameStateChanged(GameStateChanged event) {
        GameState state = event.getGameState();
        if (state != GameState.LOGGED_IN && state != GameState.LOADING && sender != null) {
            reset();
            panel.showCharacter("", null, null);
        }
    }

    @Subscribe public synchronized void onGrandExchangeOfferChanged(GrandExchangeOfferChanged event) {
        if (stream == null || delivery.paused() || !gate.accepts(selected()) ||
            event.getSlot() < 0 || event.getSlot() >= 8 || event.getOffer() == null ||
            event.getOffer().getState() == null) return;
        long now = System.currentTimeMillis();
        stream.capture(event, now);
        if (stream.size() == 256) flush(new GrandExchangeOffer[0], now);
    }

    private void flush(GrandExchangeOffer[] offers, long now) {
        delivery.submit(stream.flush(offers, now), now, true);
        lastFlush = now;
    }

    @Subscribe public synchronized void onGameTick(GameTick event) {
        if (sender == null) return;
        String id = identity();
        Player player = client.getLocalPlayer();
        String name = player == null ? null : player.getName();
        if (id == null || name == null || name.isBlank()) {
            if (character != null) {
                reset();
                panel.showCharacter("", null, null);
            }
            return;
        }
        long profileId = manager.getProfile().getId();
        if (character != null && (!character.equals(id) || profile != profileId)) {
            reset();
            panel.showCharacter("", null, null);
        }
        if (pending != null) {
            Destination change = pending;
            pending = null;
            if (change.matches(id)) {
                reset();
                loadSettings(id, profileId, change);
            }
        }
        if (character == null) loadSettings(id, profileId, null);
        if (settings != null) {
            if (!settings.isDone()) return;
            configure(name);
        }
        if (delivery == null || delivery.paused()) return;
        String world = selected();
        if (world == null) {
            disconnect();
            panel.update("Idle. Waiting for this character on a supported world.");
            return;
        }
        if (!gate.sameWorld(world)) {
            disconnect();
            panel.update("Waiting for GE slots…");
        }
        if (!gate.tick(world)) return;
        long now = System.currentTimeMillis();
        GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
        if (offers == null || offers.length == 0 || offers.length > 8) return;
        if (stream == null) {
            stream = new OfferBatch(world);
            flush(offers, now);
        } else if (now < lastFlush || (now - lastFlush >= 3000 &&
            (stream.size() > 0 || stream.differs(offers) ||
            (now - lastFlush >= 60000 && !delivery.busy())))) {
            flush(offers, now);
        } else if (delivery.busy()) {
            delivery.submit(null, now, true);
        }
    }
}
