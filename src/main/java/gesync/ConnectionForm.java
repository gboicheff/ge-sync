package gesync;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.CardLayout;
import java.awt.GridLayout;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;

// Self-contained sidebar controls. Review and submission are separate actions.
final class ConnectionForm extends JPanel {
    private final JLabel receiver = new JLabel();
    private final JPasswordField code = new JPasswordField(12);
    private final JButton send = new JButton();
    private final JButton confirm = new JButton();
    private final JButton cancel = new JButton("Cancel");
    private final CardLayout cards = new CardLayout();
    private final JPanel actions = new JPanel(cards);
    private final JLabel notice = new JLabel();
    private Destination current;
    private Destination proposed;
    private Consumer<Destination> apply;
    private boolean saving;

    ConnectionForm() {
        super(new BorderLayout(0, 6));
        JPanel fields = new JPanel(new GridLayout(0, 1, 0, 6));
        receiver.putClientProperty("html.disable", true);
        fields.add(receiver);
        code.setToolTipText("Paste your private connection code here");
        fields.add(code);
        add(fields, BorderLayout.NORTH);
        notice.setForeground(Color.ORANGE);
        add(notice, BorderLayout.CENTER);
        JPanel approve = new JPanel(new GridLayout(0, 1, 0, 6));
        approve.add(confirm);
        approve.add(cancel);
        actions.add(send, "choose");
        actions.add(approve, "approve");
        add(actions, BorderLayout.SOUTH);
        send.addActionListener(e -> review());
        confirm.addActionListener(e -> confirm());
        cancel.addActionListener(e -> cancel());
        bind(null, null);
    }

    void bind(Destination target, Consumer<Destination> save) {
        current = target;
        apply = save;
        saving = false;
        cancel();
        setVisible(target != null);
    }

    void cancel() {
        if (saving) return;
        proposed = null;
        code.setText("");
        notice.setText("");
        if (current != null) {
            boolean linked = current.url != null;
            receiver.setText(linked ? current.url.host() + ":" + current.url.port() : "Paste connection code");
            code.setVisible(!linked);
            send.setText(linked ? "Disconnect" : "Enable syncing");
        }
        buttons(false);
    }

    private void buttons(boolean reviewing) {
        cards.show(actions, reviewing ? "approve" : "choose");
        actions.setVisible(!saving);
        code.setEditable(!reviewing && !saving);
        revalidate();
        repaint();
    }

    private void message(String text) {
        notice.setText("<html><body width='140'>" + text + "</body></html>");
        revalidate();
        repaint();
    }

    void review() {
        if (current == null || proposed != null || saving) return;
        if (current.url != null) {
            proposed = new Destination(current.character, "");
            confirm.setText("Confirm disconnect");
            message("Disconnect this character? Pending batches stay on disk. Revoke the key at the receiver if needed.");
        } else {
            String text = new String(code.getPassword()).trim();
            if (text.isEmpty()) {
                message("Paste the code from Copy connection code first.");
                return;
            }
            try {
                proposed = new Destination(current.character, text);
            } catch (IllegalArgumentException e) {
                message(e.getMessage());
                code.selectAll();
                return;
            }
            String host = proposed.url.host();
            if (host.contains(":")) host = "[" + host + "]";
            String origin = host + ":" + proposed.url.port();
            // Never truncate a long hostname or interpret it as HTML.
            StringBuilder wrapped = new StringBuilder(proposed.url.scheme() + "://<br>");
            for (int i = 0; i < origin.length(); i += 18) {
                if (i > 0) wrapped.append("<br>");
                wrapped.append(origin, i, Math.min(i + 18, origin.length()));
            }
            receiver.setText("Review connection");
            confirm.setText("Confirm syncing");
            message("Send GE activity to<br><b>" + wrapped + "</b>?<br><br>"
                + "This receiver sees your IP, items, slots, quantities, prices, times and stream IDs. "
                + "This computer saves the key and pending data unencrypted. "
                + "Only confirm a receiver you trust.");
        }
        buttons(true);
    }

    void confirm() {
        if (current == null || proposed == null || saving) return;
        Destination change = proposed;
        proposed = null;
        saving = true;
        code.setText("");
        buttons(false);
        message("Applying settings…");
        apply.accept(change);
    }
}
