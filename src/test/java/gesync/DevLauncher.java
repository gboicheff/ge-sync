package gesync;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

// Manual developer entry point only. Never invoked by check or test.
public final class DevLauncher {
    public static void main(String[] args) throws Exception {
        ExternalPluginManager.loadBuiltin(ExporterPlugin.class);
        RuneLite.main(args);
    }
}
