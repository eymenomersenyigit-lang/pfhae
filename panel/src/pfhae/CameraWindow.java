package pfhae;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;

/**
 * Uzak kamerayı yöneten pencere: cihaz listesi, kare akışı.
 * PanelMain üzerinden cam_list/cam_start/cam_stop gönderir.
 */
public final class CameraWindow extends JFrame {

    private final PanelMain app;
    private final JComboBox<String> camBox = new JComboBox<>();
    private final JToggleButton startBtn = new JToggleButton("Başlat");
    private final JLabel view = new JLabel("Kamera yok — 'Listele' sonrası seçip Başlat.", JLabel.CENTER);

    public CameraWindow(PanelMain app) {
        super("PFHAE Uzak Kamera");
        this.app = app;
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        getContentPane().setBackground(new Color(11, 19, 34));
        setLayout(new BorderLayout(6, 6));

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.setOpaque(true);
        bar.setBackground(new Color(11, 19, 34));
        JLabel camLbl = new JLabel("Kamera:");
        camLbl.setForeground(new Color(215, 225, 240));
        bar.add(camLbl);
        camBox.setPreferredSize(new Dimension(300, 26));
        PanelUI.styleGlassInput(camBox);
        bar.add(camBox);
        JButton listBtn = new JButton("Listele");
        PanelUI.styleAero(listBtn);
        listBtn.addActionListener(e -> app.requestCamList());
        bar.add(listBtn);
        PanelUI.styleAero(startBtn);
        startBtn.addActionListener(e -> toggle());
        bar.add(startBtn);
        JButton photoBtn = new JButton("Fotoğraf Çek");
        PanelUI.styleAero(photoBtn);
        photoBtn.addActionListener(e -> {
            Object sel = camBox.getSelectedItem();
            app.requestCamPhoto(sel == null ? "" : sel.toString());
        });
        bar.add(photoBtn);
        add(bar, BorderLayout.NORTH);

        view.setPreferredSize(new Dimension(560, 380));
        view.setBorder(BorderFactory.createLineBorder(new Color(0, 140, 240, 80)));
        view.setOpaque(true);
        view.setBackground(new Color(6, 10, 18));
        view.setForeground(new Color(160, 190, 225));
        add(view, BorderLayout.CENTER);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                app.cameraStop();
            }
        });

        setSize(600, 480);
        setLocationRelativeTo(null);
        app.requestCamList();
    }

    private void toggle() {
        if (startBtn.isSelected()) {
            Object sel = camBox.getSelectedItem();
            app.cameraStart(sel == null ? "" : sel.toString());
            startBtn.setSelected(true);
            startBtn.setText("Durdur");
        } else {
            app.cameraStop();
            startBtn.setText("Başlat");
        }
    }

    void setCameras(List<String> names) {
        SwingUtilities.invokeLater(() -> {
            camBox.removeAllItems();
            for (String n : names) camBox.addItem(n);
            if (camBox.getItemCount() == 0) camBox.addItem("(kamera bulunamadı)");
        });
    }

    void showFrame(String b64) {
        SwingUtilities.invokeLater(() -> {
            try {
                byte[] b = Base64.getDecoder().decode(b64);
                java.awt.image.BufferedImage img = ImageIO.read(new ByteArrayInputStream(b));
                if (img == null) return;
                int w = Math.min(560, img.getWidth());
                int h = Math.min(380, img.getHeight());
                Image scaled = img.getScaledInstance(w, h, Image.SCALE_SMOOTH);
                view.setIcon(new ImageIcon(scaled));
                view.setText("");
            } catch (Exception ignored) {
            }
        });
    }
}