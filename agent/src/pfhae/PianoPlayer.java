package pfhae;

import java.io.ByteArrayInputStream;
import javax.sound.midi.MidiChannel;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.Sequencer;
import javax.sound.midi.Synthesizer;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

/**
 * Karşı (agent) tarafta ses üretir:
 *  - piano_note: MIDI sentezleyici üzerinden anlık not (hata durumunda PCM sinüs dalgası yedekli)
 *  - midi_play:  panelden yüklenen .mid dosyasını sequencer ile çalar
 */
public final class PianoPlayer {

    private Synthesizer synth;
    private boolean midiFailed = false;
    private Sequencer sequencer;

    public synchronized void note(int note, int velocity, boolean on) {
        if (!midiFailed) {
            try {
                if (synth == null || !synth.isOpen()) {
                    synth = MidiSystem.getSynthesizer();
                    if (synth != null) synth.open();
                }
                if (synth != null && synth.isOpen()) {
                    MidiChannel[] ch = synth.getChannels();
                    if (ch != null && ch.length > 0) {
                        if (on) ch[0].noteOn(note, velocity);
                        else ch[0].noteOff(note);
                        return;
                    }
                }
            } catch (Throwable t) {
                midiFailed = true; // MIDI hattı meşgulse veya yoksa PCM yedeğe geç
            }
        }
        // Yedek: PCM Ses Sentezleme (Sine wave)
        if (on) {
            playPcmTone(note, velocity);
        }
    }

    private void playPcmTone(int note, int velocity) {
        new Thread(() -> {
            try {
                float sampleRate = 22050f;
                double freq = 440.0 * Math.pow(2.0, (note - 69.0) / 12.0);
                int durationMs = 180;
                int numSamples = (int) (durationMs * sampleRate / 1000);
                byte[] buf = new byte[numSamples];
                double vol = Math.min(1.0, velocity / 127.0);
                for (int i = 0; i < numSamples; i++) {
                    double angle = 2.0 * Math.PI * i / (sampleRate / freq);
                    // Hafif decay zarfı (envelope)
                    double env = 1.0 - ((double) i / numSamples);
                    buf[i] = (byte) (Math.sin(angle) * 120.0 * vol * env);
                }
                AudioFormat af = new AudioFormat(sampleRate, 8, 1, true, false);
                try (SourceDataLine line = AudioSystem.getSourceDataLine(af)) {
                    line.open(af, buf.length);
                    line.start();
                    line.write(buf, 0, buf.length);
                    line.drain();
                }
            } catch (Throwable ignored) {
                // Ses donanımı tamamen yoksa sessizce geç
            }
        }, "pfhae-pcm-note").start();
    }

    public synchronized void play(byte[] midiBytes) throws Exception {
        stop();
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(midiBytes));
        sequencer = MidiSystem.getSequencer();
        sequencer.open();
        sequencer.setSequence(seq);
        sequencer.start();
    }

    public synchronized void stop() throws Exception {
        if (sequencer != null) {
            if (sequencer.isRunning()) sequencer.stop();
            sequencer.close();
            sequencer = null;
        }
    }
}
