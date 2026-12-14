package gesync;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.PluginPanel;

final class StatusPanel extends PluginPanel {
    private final JLabel name = new JLabel();
    private final JLabel state = new JLabel();
    private final JLabel last = new JLabel();
    private final ConnectionForm controls = new ConnectionForm();
    private String previous = "";

    StatusPanel() {
        setLayout(new BorderLayout(0, 10));
        JPanel header = new JPanel(new GridLayout(0, 1, 0, 6));
        header.add(new JLabel("GE Sync"));
        name.putClientProperty("html.disable", true);
        header.add(name);
        header.add(last);
        add(header, BorderLayout.NORTH);
        add(state, BorderLayout.CENTER);
        add(controls, BorderLayout.SOUTH);
        showCharacter("", null, null);
    }

    void showCharacter(String displayName, Destination target, Consumer<Destination> save) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showCharacter(displayName, target, save));
            return;
        }
        controls.bind(target, save);
        last.setText("");
        name.setText(displayName);
        if (target == null) {
            update("Log in on a supported world to set up this character.");
        } else {
            update(target.url == null ? "Idle. Connect a receiver to start syncing." : "Waiting for GE slots…");
        }
        revalidate();
        repaint();
    }

    NavigationButton button() {
        return NavigationButton.builder().tooltip("GE Sync").icon(SyncIcon.draw(1)).panel(this).priority(6).build();
    }

    void update(String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> update(message));
            return;
        }
        boolean success = message.equals("Synced") || message.startsWith("Catching");
        if (success) last.setText("Last success " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM d HH:mm:ss")));
        if (previous.equals(message)) return;
        previous = message;
        state.setForeground(success ? ColorScheme.BRAND_ORANGE : Color.WHITE);
        state.setText("<html><body width='145'>" + message + "</body></html>");
    }
}
