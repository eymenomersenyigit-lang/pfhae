package pfhae;

/**
 * Agent arayüz soyutlaması: GUI (AgentUI) veya konsol (ConsoleAgentLog).
 */
public interface AgentLog {
    void append(String line);

    void notify(String message);

    void showReady();

    void showApproval(String session);
}
