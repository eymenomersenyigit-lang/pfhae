package pfhae;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;

/**
 * Mikrofonu/dahili sesi yakalayan, ham PCM (16kHz mono 16-bit) parçalar
 * döndüren küçük bir ses yakalayıcı. Alım arka planda yapılır.
 */
public final class AudioStream {

    private final AudioFormat fmt = new AudioFormat(16000f, 16, 1, true, false);
    private final int chunkMs = 40; // ~ 640 örnek / 1280 bayt
    private TargetDataLine line;
    private volatile boolean running = false;

    /** Yakalamayı başlat; aktif değilse false döner (mikrofon bulunamadı vb.).
     *  source: "mic" (varsayılan mikrofon) veya "speaker" (Hoparlör/loopback, örn.
     *  "Stereo Mix"/"What U Hear" gibi cihaz varsa onu seçer). */
    public boolean start(String source) {
        try {
            TargetDataLine chosen = null;
            if ("speaker".equals(source)) {
                chosen = findLoopbackLine();
            }
            if (chosen == null) {
                DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
                chosen = (TargetDataLine) AudioSystem.getLine(info);
            }
            TargetDataLine tl = chosen;
            tl.addLineListener(ev -> {
                if (ev.getType() == LineEvent.Type.STOP) {
                    try { tl.flush(); } catch (Exception ignored) {
                    }
                }
            });
            tl.open(fmt);
            tl.start();
            line = tl;
            running = true;
            return true;
        } catch (Exception e) {
            line = null;
            running = false;
            return false;
        }
    }

    /** Hoparlör/sistem sesi için loopback yapabilen bir cihaz bulur:
     *  önce adlarında "loopback/stereo mix/what u hear/wave out" geçenleri iterar. */
    private TargetDataLine findLoopbackLine() {
        java.util.List<Mixer.Info> mixers = java.util.Arrays.asList(AudioSystem.getMixerInfo());
        java.util.List<Mixer.Info> fallback = new java.util.ArrayList<>();
        for (Mixer.Info mi : mixers) {
            String n = (mi.getName() + " " + mi.getDescription()).toLowerCase();
            boolean looksLoopback = n.contains("loopback") || n.contains("stereo mix")
                    || n.contains("what u hear") || n.contains("wave out") || n.contains("sum");
            try {
                Mixer mixer = AudioSystem.getMixer(mi);
                if (!mixer.isLineSupported(new DataLine.Info(TargetDataLine.class, fmt))) {
                    continue;
                }
                TargetDataLine dl = (TargetDataLine) mixer.getLine(new DataLine.Info(TargetDataLine.class, fmt));
                dl.open(fmt);
                dl.close();
                if (looksLoopback) {
                    return dl;
                }
                fallback.add(mi);
            } catch (Exception ignored) {
            }
        }
        if (fallback.isEmpty()) {
            return null;
        }
        try {
            Mixer m = AudioSystem.getMixer(fallback.get(0));
            return (TargetDataLine) m.getLine(new DataLine.Info(TargetDataLine.class, fmt));
        } catch (Exception e) {
            return null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    /** Bir sonraki PCM parçasını okur; akış sırasında kapneye kadar bekleyebilir. */
    public byte[] readChunk() throws Exception {
        if (line == null || !running) return null;
        int frameBytes = fmt.getFrameSize();
        int n = Math.max(1, (int) (fmt.getFrameRate() * chunkMs / 1000.0));
        byte[] buf = new byte[n * frameBytes];
        int off = 0;
        while (off < buf.length && running) {
            int r = line.read(buf, off, buf.length - off);
            if (r < 0) {
                break;
            }
            off += r;
        }
        if (off == 0) {
            return null;
        }
        if (off == buf.length) {
            return buf;
        }
        byte[] out = new byte[off];
        System.arraycopy(buf, 0, out, 0, off);
        return out;
    }

    /** Yakalamayı durdurur ve hattı kapatır. */
    public void stop() {
        running = false;
        if (line != null) {
            try {
                line.stop();
                line.flush();
            } catch (Exception ignored) {
            }
            try {
                line.close();
            } catch (Exception ignored) {
            }
            line = null;
        }
    }
}