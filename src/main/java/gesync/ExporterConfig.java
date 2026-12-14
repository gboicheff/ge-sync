package gesync;

import java.io.IOException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import net.runelite.client.util.Filepath;

// Only used on the serial worker. Keep write keys out of synced profiles and config logs.
final class ExporterConfig {
    private static Filepath file(Filepath root, long profile, String character) {
        return root.joinSegment("connection-" + Destination.digest(profile + "/" + character) + ".txt");
    }

    static Destination read(Filepath root, long profile, String character) throws IOException {
        Filepath source = file(root, profile, character);
        if (!source.exists()) return new Destination(character, "");
        if (source.size() > 2048) throw new IOException();
        try (var reader = source.openBufferedReader()) {
            String value = reader.readLine();
            if (value == null || value.isBlank() || reader.readLine() != null) throw new IOException();
            return new Destination(character, value);
        }
    }

    static void write(Filepath root, long profile, Destination target) throws IOException {
        Filepath dest = file(root, profile, target.character);
        if (target.url == null) {
            dest.deleteIfExists();
            return;
        }
        root.createDirectories();
        Filepath tmp = root.joinSegment("connection-" + UUID.randomUUID() + ".tmp");
        try {
            tmp.write(target.code(), StandardOpenOption.CREATE_NEW);
            tmp.moveTo(dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            tmp.deleteIfExists();
        }
    }
}
