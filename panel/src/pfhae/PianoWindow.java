package pfhae;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.util.ArrayList;
import java.util.List;

/**
 * 32 tuşlu piyano penceresi. Tuşa basınca panel -> agent'a piano_note gönderir;
 * karşı cihazdaki MIDI sentezleyici ses üretir (senkron).
 */
public final class PianoWindow extends JFrame {

    public static final int FIRST = 48;   // C3 (MIDI)
    public static final int KEYS = 32;    // 32 tuş
    private static final int VELOCITY = 100;

    private final PanelMain app;
    private final PianoView view;
    private int pressedNote = -1;

    public PianoWindow(PanelMain app) {
        super("PFHAE Piyano — karşı cihazda ses (32 tuş)");
        this.app = app;
        view = new PianoView();
        setLayout(new BorderLayout());
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Karşı cihazda çalınır (senkron)."));
        JButton stopBtn = new JButton("MIDI Durdur");
        stopBtn.addActionListener(e -> app.stopMidi());
        top.add(stopBtn);
        add(top, BorderLayout.NORTH);
        add(view, BorderLayout.CENTER);
        setSize(760, 260);
        setLocationRelativeTo(null);

        view.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                int n = view.noteAt(e.getX(), e.getY());
                if (n >= 0 && n != pressedNote) {
                    pressedNote = n;
                    app.pianoNote(n, VELOCITY, true);
                }
            }

            public void mouseReleased(MouseEvent e) {
                if (pressedNote >= 0) {
                    app.pianoNote(pressedNote, VELOCITY, false);
                    pressedNote = -1;
                }
            }
        });
        view.addMouseMotionListener(new MouseMotionAdapter() {
            public void mouseDragged(MouseEvent e) {
                int n = view.noteAt(e.getX(), e.getY());
                if (n != pressedNote) {
                    if (pressedNote >= 0) app.pianoNote(pressedNote, VELOCITY, false);
                    pressedNote = n;
                    if (n >= 0) app.pianoNote(n, VELOCITY, true);
                }
            }
        });
    }

    private static final class PianoView extends JComponent {
        private final List<int[]> whites = new ArrayList<>(); // {note, x, w}
        private final List<int[]> blacks = new ArrayList<>(); // {note, x, w}

        private static boolean isBlack(int note) {
            int pc = note % 12;
            return pc == 1 || pc == 3 || pc == 6 || pc == 8 || pc == 10;
        }

        private static String name(int note) {
            String[] names = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
            return names[note % 12] + (note / 12 - 1);
        }

        private void layoutKeys(int w, int h) {
            whites.clear();
            blacks.clear();
            List<Integer> whiteNotes = new ArrayList<>();
            for (int n = FIRST; n < FIRST + KEYS; n++) {
                if (!isBlack(n)) whiteNotes.add(n);
            }
            if (whiteNotes.isEmpty()) return;
            int ww = Math.max(1, w / whiteNotes.size());
            for (int i = 0; i < whiteNotes.size(); i++) {
                whites.add(new int[]{whiteNotes.get(i), i * ww, ww});
            }
            int bw = (int) (ww * 0.62);
            int bh = (int) (h * 0.6);
            for (int n = FIRST; n < FIRST + KEYS; n++) {
                if (!isBlack(n)) continue;
                int whiteIdx = whiteNotes.indexOf(n - 1);
                int bx = (int) ((whiteIdx + 1) * ww - bw / 2.0);
                blacks.add(new int[]{n, bx, bw, bh});
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int w = getWidth(), h = getHeight();
            layoutKeys(w, h);
            for (int[] k : whites) {
                g.setColor(Color.WHITE);
                g.fillRect(k[1], 0, k[2], h);
                g.setColor(Color.BLACK);
                g.drawRect(k[1], 0, k[2], h);
                g.setColor(Color.GRAY);
                g.drawString(name(k[0]), k[1] + 4, h - 8);
            }
            for (int[] k : blacks) {
                g.setColor(Color.BLACK);
                g.fillRect(k[1], 0, k[2], k[3]);
                g.setColor(Color.DARK_GRAY);
                g.drawRect(k[1], 0, k[2], k[3]);
            }
        }

        int noteAt(int mx, int my) {
            int w = getWidth(), h = getHeight();
            layoutKeys(w, h);
            for (int[] k : blacks) {
                if (k.length == 4 && mx >= k[1] && mx < k[1] + k[2] && my < k[3]) return k[0];
            }
            for (int[] k : whites) {
                if (mx >= k[1] && mx < k[1] + k[2]) return k[0];
            }
            return -1;
        }
    }
}
