package com.X86.Emulator.KDev;

import android.media.*;
import java.io.*;

/** Читает WAV-поток QEMU из FIFO и играет через AudioTrack (44100 Гц, стерео, 16 бит). */
public class AudioPlayer extends Thread {
    final File fifo;
    volatile boolean running = true;

    AudioPlayer(File f) { fifo = f; }

    @Override public void run() {
        AudioTrack tr = null;
        try (FileInputStream in = new FileInputStream(fifo)) {   // блокируется, пока QEMU не откроет FIFO
            byte[] hdr = new byte[44];
            int got = 0;
            while (got < 44) { int n = in.read(hdr, got, 44 - got); if (n < 0) return; got += n; }
            int min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            tr = new AudioTrack(AudioManager.STREAM_MUSIC, 44100, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 32768), AudioTrack.MODE_STREAM);
            tr.play();
            byte[] b = new byte[8192];
            int n;
            while (running && (n = in.read(b)) > 0) tr.write(b, 0, n);
        } catch (IOException ignored) {
        } finally {
            if (tr != null) { try { tr.stop(); } catch (Exception ignored) { } tr.release(); }
        }
    }
}
