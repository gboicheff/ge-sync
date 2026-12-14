package gesync;

import com.google.common.hash.Hashing;
import java.nio.charset.StandardCharsets;
import net.runelite.client.config.RuneScapeProfile;
import okhttp3.HttpUrl;

// Never serialize this object into an offer packet.
final class Destination {
    final String character;
    final HttpUrl url;
    final String key;

    static String identity(long accountHash) {
        if (accountHash == RuneScapeProfile.ACCOUNT_HASH_INVALID || accountHash == 0) return null;
        return digest("ge-sync/character/v1/" + accountHash);
    }

    Destination(String character, String code) {
        if (character == null || character.isBlank()) throw new IllegalArgumentException("Log in first.");
        this.character = character;
        if (code.isEmpty()) {
            url = null;
            key = "";
            return;
        }
        String[] parts = code.trim().split(" +", -1);
        if (code.length() > 2048 || parts.length != 3 || !parts[0].equals("ge1")
            || !parts[1].matches("[!-~]+") || parts[1].contains("@") || parts[1].contains("\\")
            || !parts[2].matches("[A-Za-z0-9._~+/=-]{16,256}")) {
            throw new IllegalArgumentException("Copy the complete connection code from your receiver.");
        }
        url = HttpUrl.parse(parts[1]);
        key = parts[2];
        if (url == null || 5 + url.toString().length() + key.length() > 2048 || !url.username().isEmpty() || !url.password().isEmpty()
            || url.query() != null || url.fragment() != null
            || (!url.isHttps() && !url.host().equals("127.0.0.1") && !url.host().equals("::1"))) {
            throw new IllegalArgumentException("Use HTTPS or a loopback receiver without credentials, query or fragment.");
        }
    }

    boolean matches(String identity) {
        return character.equals(identity);
    }

    String code() {
        return url == null ? "" : "ge1 " + url + " " + key;
    }

    static String digest(String value) {
        return Hashing.sha256().hashString(value, StandardCharsets.UTF_8).toString();
    }

    String binding() {
        return digest(key + "\n" + url + "\n" + character);
    }
}
