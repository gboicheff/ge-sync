package gesync;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.Reader;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import net.runelite.client.util.Filepath;

// Access only through the serial worker. Closing the channel releases the process lock.
final class Outbox implements AutoCloseable {
    static final int LIMIT = 64;
    private final Gson gson;
    private final Filepath root;
    private final Destination target;
    private final ArrayDeque<OfferBatch.Packet> pending = new ArrayDeque<>();
    private FileChannel channel;
    private Filepath outbox;

    Outbox(Filepath root, Destination target, Gson gson) {
        if (target.url == null) throw new IllegalArgumentException("Connect a receiver first.");
        this.root = root;
        this.target = target;
        this.gson = gson;
    }

    private static final class Saved {
        final String binding;
        final OfferBatch.Packet[] packets;

        Saved(String binding, ArrayDeque<OfferBatch.Packet> pending) {
            this.binding = binding;
            this.packets = pending.toArray(new OfferBatch.Packet[0]);
        }
    }

    private static FileChannel lock(Filepath path) throws IOException {
        FileChannel writer = path.openFileChannel(StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (writer.tryLock() != null) return writer;
        } catch (OverlappingFileLockException e) {
            // A second plugin instance in this JVM owns the file.
        } catch (IOException | RuntimeException e) {
            writer.close();
            throw e;
        }
        writer.close();
        return null;
    }

    String open() throws IOException {
        root.createDirectories();
        Filepath folder = root.joinSegment(Destination.digest(target.key));
        folder.createDirectories();
        channel = lock(folder.joinSegment("writer.lock"));
        if (channel == null) return "Another client is using this key.";
        Filepath binding = folder.joinSegment("binding");
        if (!binding.exists()) {
            binding.write(target.binding(), StandardOpenOption.CREATE_NEW);
        } else {
            try (var reader = binding.openBufferedReader()) {
                if (!target.binding().equals(reader.readLine())) return "Use a new key for this character or URL.";
            }
        }
        outbox = folder.joinSegment("pending.json");
        if (outbox.exists()) {
            if (outbox.size() > 8_000_000) throw new IOException();
            try (Reader reader = outbox.openReader()) {
                Saved saved = gson.fromJson(reader, Saved.class);
                if (saved == null || !target.binding().equals(saved.binding) || saved.packets == null
                    || saved.packets.length > LIMIT) throw new IOException();
                for (OfferBatch.Packet packet : saved.packets) {
                    if (packet == null || packet.stream == null || packet.batch < 1 ||
                        (!"main".equals(packet.economy) && !"hc".equals(packet.economy)) ||
                        packet.changes == null || packet.changes.size() > 256 ||
                        packet.slots == null || packet.slots.size() > 8) throw new IOException();
                    pending.add(packet);
                }
            }
        }
        return null;
    }

    void append(OfferBatch.Packet packet) throws IOException {
        if (pending.size() >= LIMIT) throw new IOException();
        pending.add(packet);
        save();
    }

    OfferBatch.Packet head() { return pending.peek(); }
    int size() { return pending.size(); }

    void acknowledge() throws IOException {
        pending.remove();
        save();
    }

    private void save() throws IOException {
        Filepath temp = outbox.getParent().joinSegment("pending.tmp");
        temp.write(gson.toJson(new Saved(target.binding(), pending)));
        temp.moveTo(outbox, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override public void close() throws IOException {
        if (channel != null) channel.close();
    }
}
