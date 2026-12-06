package com.xrc.babycam.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads the AVI files AviWriter makes, from start to end (works while downloading). */
public final class AviReader {
    public interface Sink {
        void header(int usPerFrame, int width, int height);

        void video(byte[] jpeg) throws IOException;

        void audio(byte[] pcm, int len) throws IOException;

        /** Return true to stop reading. */
        boolean stopped();
    }

    private AviReader() {}

    private static String fourcc(DataInputStream in) throws IOException {
        byte[] b = new byte[4];
        in.readFully(b);
        return new String(b, "US-ASCII");
    }

    private static int le32(DataInputStream in) throws IOException {
        int a = in.readUnsignedByte(), b = in.readUnsignedByte(), c = in.readUnsignedByte(), d = in.readUnsignedByte();
        return a | (b << 8) | (c << 16) | (d << 24);
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static void skip(DataInputStream in, long n) throws IOException {
        while (n > 0) {
            long k = in.skip(n);
            if (k <= 0) {
                if (in.read() < 0) throw new IOException("end of file");
                k = 1;
            }
            n -= k;
        }
    }

    public static void read(InputStream raw, Sink sink) throws IOException {
        DataInputStream in = new DataInputStream(raw);
        if (!fourcc(in).equals("RIFF")) throw new IOException("Not an AVI file");
        le32(in);
        if (!fourcc(in).equals("AVI ")) throw new IOException("Not an AVI file");
        byte[] buf = new byte[256 * 1024];
        while (!sink.stopped()) {
            String id;
            try {
                id = fourcc(in);
            } catch (IOException end) {
                return; // clean end of file
            }
            long size = le32(in) & 0xFFFFFFFFL;
            if (id.equals("LIST")) {
                String type = fourcc(in);
                if (type.equals("movi")) continue;            // step inside: chunks follow
                if (type.equals("hdrl")) {
                    byte[] h = new byte[(int) Math.min(size - 4, 1 << 16)];
                    in.readFully(h);
                    skip(in, size - 4 - h.length);
                    for (int i = 0; i + 40 < h.length; i++) {
                        if (h[i] == 'a' && h[i + 1] == 'v' && h[i + 2] == 'i' && h[i + 3] == 'h') {
                            sink.header(le32(h, i + 8), le32(h, i + 8 + 32), le32(h, i + 8 + 36));
                            break;
                        }
                    }
                    continue;
                }
                skip(in, size - 4);
                continue;
            }
            if (id.equals("idx1")) return; // index = end of the pictures and sound
            long padded = size + (size & 1);
            boolean vid = id.endsWith("dc") || id.endsWith("db");
            boolean aud = id.endsWith("wb");
            if ((vid || aud) && size <= 16 * 1024 * 1024) {
                byte[] data = size <= buf.length && aud ? buf : new byte[(int) size];
                in.readFully(data, 0, (int) size);
                if (padded > size) skip(in, padded - size);
                if (vid) sink.video(data);
                else sink.audio(data, (int) size);
            } else {
                skip(in, padded);
            }
        }
    }
}
