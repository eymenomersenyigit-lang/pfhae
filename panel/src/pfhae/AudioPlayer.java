package pfhae;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;

/**
 * Agent'tan gelen 16kHz mono 16-bit PCM parçaları panel hoparlörüne çalar.
 * Aynı anda parçaların yalnızca oynatma hattında tüketilmesi için birikmez;
 * altından taşar (drop old) böylece canlı gecikme sınırlı tutulur.
 */
public final class AudioPlayer {

    private SourceDataLine line;
    private volatile boolean running = false;

    private SourceDataLine line() throws Exception {
        if (line == null) {
            AudioFormat fmt = new AudioFormat(16000f, 16, 1, true, false);
            line = AudioSystem.getSourceDataLine(fmt);
            line.open(fmt, 4096);
            line.start();
        }
        return line;
    }

    public boolean isRunning() {
        return running;
    }

    /** Tek bir PCM parçası besler; akış durdurulmamışsa oynatır. */
    public void feed(byte[] pcm) {
        if (!running || pcm == null || pcm.length == 0) return;
        try {
            SourceDataLine l = line();
            int avail = l.available();
            // birikmeyi önle: tampon dolmuşsa en eski kısmı at
            if (avail < pcm.length && avail < 4096) {
                l.flush();
            }
            l.write(pcm, 0, pcm.length);
        } catch (Exception ignored) {
            // oynatılamıyor ise sessizce geç
        }
    }

    public void start() {
        running = true;
    }

    public void stop() {
        running = false;
        if (line != null) {
            try {
                line.drain();
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
            line = null;
        }
    }
}