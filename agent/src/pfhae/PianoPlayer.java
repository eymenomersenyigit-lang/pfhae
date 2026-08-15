package pfhae;

import java.io.ByteArrayInputStream;
import javax.sound.midi.MidiChannel;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.Sequencer;
import javax.sound.midi.Synthesizer;

/**
 * Karşı (agent) tarafta ses üretir:
 *  - piano_note: MIDI sentezleyici üzerinden anlık not (senkron piyano)
 *  - midi_play:  panelden yüklenen .mid dosyasını sequencer ile çalar
 */
public final class PianoPlayer {

    private Synthesizer synth;
    private Sequencer sequencer;

    public synchronized void note(int note, int velocity, boolean on) throws Exception {
        if (synth == null || !synth.isOpen()) {
            synth = MidiSystem.getSynthesizer();
            synth.open();
        }
        MidiChannel[] ch = synth.getChannels();
        if (ch.length == 0) return;
        if (on) ch[0].noteOn(note, velocity);
        else ch[0].noteOff(note);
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
