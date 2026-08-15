package pfhae;

import java.io.PrintStream;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * GUI'siz (headless/test) mod için konsol arayüzü.
 */
public final class ConsoleAgentLog implements AgentLog {

    private final PrintStream out;

    public ConsoleAgentLog() {
        this(System.out);
    }

    public ConsoleAgentLog(PrintStream out) {
        this.out = out;
    }

    private String ts() {
        return "[" + new SimpleDateFormat("HH:mm:ss").format(new Date()) + "]";
    }

    @Override
    public void append(String line) {
        out.println(ts() + " " + line);
        out.flush();
    }

    @Override
    public void notify(String message) {
        out.println(ts() + " BILDIRIM: " + message);
        out.flush();
    }

    @Override
    public void showReady() {
        out.println(ts() + " HAZIR — onay bekleniyor.");
        out.flush();
    }

    @Override
    public void showApproval(String session) {
        out.println(ts() + " ONAY ISTENDI (oturum: " + session + ")");
        out.flush();
    }
}
