package com.X86.Emulator.KDev;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Минимальный VNC-клиент (RFB 3.8, без пароля, Raw + DesktopSize). */
public class VncClient extends Thread {
    final VncView view;
    final Consumer<String> status;
    Socket sock;
    DataInputStream in;
    DataOutputStream out;
    volatile boolean running = true;
    final ExecutorService tx = Executors.newSingleThreadExecutor();

    VncClient(VncView v, Consumer<String> s) { view = v; status = s; }

    @Override public void run() {
        try {
            for (int i = 0; i < 90 && running && sock == null; i++) {
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress("127.0.0.1", 5900), 1000);
                    sock = s;
                } catch (IOException e) {
                    s.close();
                    status.accept("Жду запуска QEMU... " + (i + 1));
                    Thread.sleep(1000);
                }
            }
            if (sock == null) { status.accept("Не удалось подключиться к 127.0.0.1:5900"); return; }
            in = new DataInputStream(new BufferedInputStream(sock.getInputStream(), 1 << 16));
            out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()));

            in.readFully(new byte[12]);
            synchronized (out) { out.write("RFB 003.008\n".getBytes()); out.flush(); }
            int n = in.readUnsignedByte();
            if (n == 0) { byte[] r = new byte[in.readInt()]; in.readFully(r); throw new IOException(new String(r)); }
            in.readFully(new byte[n]);
            synchronized (out) { out.writeByte(1); out.flush(); }            // security: None
            if (in.readInt() != 0) throw new IOException("Отказ в доступе");
            synchronized (out) { out.writeByte(1); out.flush(); }            // ClientInit (shared)
            int fw = in.readUnsignedShort(), fh = in.readUnsignedShort();
            in.readFully(new byte[16]);
            in.readFully(new byte[in.readInt()]);
            view.setSize(fw, fh);

            synchronized (out) {
                out.writeByte(0); out.write(new byte[3]);                    // SetPixelFormat
                out.writeByte(32); out.writeByte(24); out.writeByte(0); out.writeByte(1);
                out.writeShort(255); out.writeShort(255); out.writeShort(255);
                out.writeByte(16); out.writeByte(8); out.writeByte(0); out.write(new byte[3]);
                out.writeByte(2); out.writeByte(0); out.writeShort(2);       // SetEncodings
                out.writeInt(0); out.writeInt(-223);
                out.flush();
            }
            request(false, fw, fh);
            status.accept("");

            while (running) {
                int t = in.readUnsignedByte();
                switch (t) {
                    case 0: {
                        in.readUnsignedByte();
                        int cnt = in.readUnsignedShort();
                        boolean resized = false;
                        for (int i = 0; i < cnt; i++) {
                            int x = in.readUnsignedShort(), y = in.readUnsignedShort();
                            int w = in.readUnsignedShort(), h = in.readUnsignedShort();
                            int enc = in.readInt();
                            if (enc == 0) {
                                byte[] raw = new byte[w * h * 4];
                                in.readFully(raw);
                                int[] px = new int[w * h];
                                for (int j = 0; j < px.length; j++)
                                    px[j] = 0xFF000000 | ((raw[4 * j + 2] & 0xFF) << 16)
                                            | ((raw[4 * j + 1] & 0xFF) << 8) | (raw[4 * j] & 0xFF);
                                view.blit(x, y, w, h, px);
                            } else if (enc == -223) {
                                fw = w; fh = h; resized = true;
                                view.setSize(w, h);
                            } else throw new IOException("Неизвестное кодирование " + enc);
                        }
                        request(!resized, fw, fh);
                        break;
                    }
                    case 1: in.readUnsignedByte(); in.readUnsignedShort();
                        in.readFully(new byte[in.readUnsignedShort() * 6]); break;
                    case 2: break;
                    case 3: in.readFully(new byte[3]); in.readFully(new byte[in.readInt()]); break;
                    default: throw new IOException("Неизвестное сообщение " + t);
                }
            }
        } catch (Exception e) {
            if (running) status.accept("VNC: " + e.getMessage());
        }
    }

    void request(boolean incremental, int w, int h) throws IOException {
        synchronized (out) {
            out.writeByte(3); out.writeByte(incremental ? 1 : 0);
            out.writeShort(0); out.writeShort(0); out.writeShort(w); out.writeShort(h);
            out.flush();
        }
    }

    void pointer(int mask, int x, int y) {
        tx.execute(() -> {
            try {
                if (out == null) return;
                synchronized (out) {
                    out.writeByte(5); out.writeByte(mask); out.writeShort(x); out.writeShort(y); out.flush();
                }
            } catch (IOException ignored) { }
        });
    }

    void key(int sym, boolean down) {
        tx.execute(() -> {
            try {
                if (out == null) return;
                synchronized (out) {
                    out.writeByte(4); out.writeByte(down ? 1 : 0); out.writeShort(0); out.writeInt(sym); out.flush();
                }
            } catch (IOException ignored) { }
        });
    }

    void tap(int sym) { key(sym, true); key(sym, false); }

    void close() {
        running = false;
        tx.shutdownNow();
        try { if (sock != null) sock.close(); } catch (IOException ignored) { }
    }
}
