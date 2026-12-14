package gesync;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

// Plain, detached Swing form. No RuneLite instance or simulated user input.
public class ConnectionFormTest {
    private static final String KEY = "0123456789abcdef".repeat(4);
    private static final String CODE = "ge1 http://127.0.0.1:3030/offers " + KEY;

    private static JPasswordField field(Container form) {
        for (Component c : form.getComponents()) {
            if (c instanceof JPasswordField) return (JPasswordField)c;
            if (c instanceof Container) {
                JPasswordField child = field((Container)c);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static String notice(ConnectionForm form) {
        for (Component c : form.getComponents()) if (c instanceof JLabel) return ((JLabel)c).getText();
        throw new AssertionError("Missing inline message");
    }

    @Test public void invalidInputStaysMaskedAndValidInputNeedsConfirmation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConnectionForm form = new ConnectionForm();
            List<Destination> writes = new ArrayList<>();
            form.bind(new Destination("first", ""), writes::add);
            JPasswordField input = field(form);
            assertTrue(input.echoCharIsSet());
            input.setText(KEY);
            form.review();
            assertTrue(notice(form).contains("complete connection code"));
            assertFalse(notice(form).contains(KEY));
            assertEquals(KEY, new String(input.getPassword()));
            form.confirm();
            assertTrue(writes.isEmpty());
            input.setText(CODE);
            form.review();
            assertTrue(notice(form).contains("127.0.0.1:3030"));
            assertTrue(notice(form).contains("unencrypted"));
            assertFalse(notice(form).contains(KEY));
            assertEquals(CODE, new String(input.getPassword()));
            assertFalse(input.isEditable());
            assertTrue(writes.isEmpty());
            form.confirm();
            form.confirm();
            assertEquals(1, writes.size());
            assertEquals(CODE, writes.get(0).code());
            assertEquals(0, input.getPassword().length);
        });
    }

    @Test public void cancelOrCharacterChangeInvalidatesReview() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConnectionForm form = new ConnectionForm();
            List<Destination> writes = new ArrayList<>();
            form.bind(new Destination("first", ""), writes::add);
            JPasswordField input = field(form);
            input.setText(CODE);
            form.review();
            form.cancel();
            form.confirm();
            assertTrue(input.isEditable());
            assertEquals(0, input.getPassword().length);
            input.setText(CODE);
            form.review();
            form.bind(new Destination("second", ""), writes::add);
            form.confirm();
            assertTrue(writes.isEmpty());
            assertEquals(0, input.getPassword().length);
            form.bind(new Destination("second", CODE), writes::add);
            form.review();
            assertTrue(notice(form).contains("Disconnect"));
            assertTrue(writes.isEmpty());
            form.confirm();
            assertEquals(1, writes.size());
            assertNull(writes.get(0).url);
            assertEquals("second", writes.get(0).character);
        });
    }
}
