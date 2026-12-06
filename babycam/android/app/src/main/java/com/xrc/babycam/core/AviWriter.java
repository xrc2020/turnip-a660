package com.xrc.babycam.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Writes an AVI video file: MJPEG pictures + 16-bit mono PCM sound.
 * Pure Java, works on every Android version, plays in VLC, browsers' download, and our own player.
 */
public final class AviWriter {
    private final RandomAccessFile f;
    private final int width, height, fpsHint, sampleRate;
    private final ByteBuf index = new ByteBuf();
    private long moviStart;      // offset of "movi" fourcc
    private int frames, audioBytes, maxChunk;
    private final long startedMs;
    private boolean closed;

    // header offsets we patch at the end
    private long riffSizePos, avihPos, vidStrhPos, audStrhPos, moviSizePos;

    public AviWriter(File file, int width, int height, int fpsHint, int sampleRate) throws IOException {
        this.f = new RandomAccessFile(file, "rw");
        f.setLength(0);
        this.width = width;
        this.height = height;
        this.fpsHint = Math.max(1, fpsHint);
        this.sampleRate = sampleRate;
        this.startedMs = System.currentTimeMillis();
        writeHeader();
    }

    public int frames() {
        return frames;
    }

    public long bytes() throws IOException {
        return f.getFilePointer();
    }

    public long durationMs() {
        return System.currentTimeMillis() - startedMs;
    }

    private void fourcc(String s) throws IOException {
        f.write(s.getBytes("US-ASCII"));
    }

    private void le32(long v) throws IOException {
        f.write((int) (v & 0xFF));
        f.write((int) ((v >> 8) & 0xFF));
        f.write((int) ((v >> 16) & 0xFF));
        f.write((int) ((v >> 24) & 0xFF));
    }

    private void le16(int v) throws IOException {
        f.write(v & 0xFF);
        f.write((v >> 8) & 0xFF);
    }

    private void writeHeader() throws IOException {
        fourcc("RIFF");
        riffSizePos = f.getFilePointer();
        le32(0);
        fourcc("AVI ");

        // LIST hdrl
        fourcc("LIST");
        long hdrlSizePos = f.getFilePointer();
        le32(0);
        fourcc("hdrl");

        fourcc("avih");
        le32(56);
        avihPos = f.getFilePointer();
        le32(1000000 / fpsHint); // microseconds per frame (patched)
        le32(0);                 // max bytes per sec (patched)
        le32(0);                 // padding granularity
        le32(0x10);              // flags: AVIF_HASINDEX
        le32(0);                 // total frames (patched)
        le32(0);                 // initial frames
        le32(2);                 // streams
        le32(0);                 // suggested buffer size (patched)
        le32(width);
        le32(height);
        le32(0);
        le32(0);
        le32(0);
        le32(0);

        // video stream
        fourcc("LIST");
        long strl1 = f.getFilePointer();
        le32(0);
        fourcc("strl");
        fourcc("strh");
        le32(56);
        vidStrhPos = f.getFilePointer();
        fourcc("vids");
        fourcc("MJPG");
        le32(0);          // flags
        le16(0);          // priority
        le16(0);          // language
        le32(0);          // initial frames
        le32(1000);       // scale   (rate/scale = fps, patched)
        le32(fpsHint * 1000); // rate
        le32(0);          // start
        le32(0);          // length (patched)
        le32(0);          // suggested buffer (patched)
        le32(-1);         // quality
        le32(0);          // sample size
        le16(0);
        le16(0);
        le16(width);
        le16(height);
        fourcc("strf");
        le32(40);
        le32(40);         // BITMAPINFOHEADER size
        le32(width);
        le32(height);
        le16(1);          // planes
        le16(24);         // bit count
        fourcc("MJPG");
        le32(width * height * 3);
        le32(0);
        le32(0);
        le32(0);
        le32(0);
        patchSize(strl1);

        // audio stream
        fourcc("LIST");
        long strl2 = f.getFilePointer();
        le32(0);
        fourcc("strl");
        fourcc("strh");
        le32(56);
        audStrhPos = f.getFilePointer();
        fourcc("auds");
        le32(0);          // handler
        le32(0);
        le16(0);
        le16(0);
        le32(0);
        le32(1);          // scale
        le32(sampleRate); // rate (samples/sec)
        le32(0);
        le32(0);          // length in samples (patched)
        le32(sampleRate * 2);
        le32(-1);
        le32(2);          // sample size (block align)
        le16(0);
        le16(0);
        le16(0);
        le16(0);
        fourcc("strf");
        le32(16);
        le16(1);          // PCM
        le16(1);          // mono
        le32(sampleRate);
        le32(sampleRate * 2);
        le16(2);
        le16(16);
        patchSize(strl2);

        patchSize(hdrlSizePos);

        fourcc("LIST");
        moviSizePos = f.getFilePointer();
        le32(0);
        moviStart = f.getFilePointer();
        fourcc("movi");
    }

    /** Writes the size of a chunk that started with a size field at pos. */
    private void patchSize(long pos) throws IOException {
        long end = f.getFilePointer();
        f.seek(pos);
        le32(end - pos - 4);
        f.seek(end);
    }

    private void chunk(String id, byte[] data, int len, int flags) throws IOException {
        long off = f.getFilePointer() - moviStart;
        fourcc(id);
        le32(len);
        f.write(data, 0, len);
        if ((len & 1) == 1) f.write(0);
        index.ascii(id);
        index.le32(flags);
        index.le32(off);
        index.le32(len);
        if (len > maxChunk) maxChunk = len;
    }

    public synchronized void video(byte[] jpeg) throws IOException {
        if (closed) return;
        chunk("00dc", jpeg, jpeg.length, 0x10);
        frames++;
    }

    public synchronized void audio(byte[] pcm) throws IOException {
        if (closed) return;
        int len = pcm.length & ~1;
        if (len == 0) return;
        chunk("01wb", pcm, len, 0x10);
        audioBytes += len;
    }

    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        patchSize(moviSizePos);
        fourcc("idx1");
        le32(index.size());
        f.write(index.bytes(), 0, index.size());
        long end = f.getFilePointer();

        long ms = Math.max(1, durationMs());
        int usPerFrame = frames > 0 ? (int) Math.min(5000000, ms * 1000 / frames) : 1000000 / fpsHint;
        int rate = frames > 0 ? (int) Math.max(1, Math.round(frames * 1000000.0 / ms)) : fpsHint * 1000; // fps*1000
        f.seek(avihPos);
        le32(usPerFrame);
        le32(end * 1000 / ms);
        f.seek(avihPos + 16);
        le32(frames);
        f.seek(avihPos + 28);
        le32(maxChunk);
        f.seek(vidStrhPos + 20);
        le32(1000);
        le32(rate);
        f.seek(vidStrhPos + 32);
        le32(frames);
        le32(maxChunk);
        f.seek(audStrhPos + 32);
        le32(audioBytes / 2);
        f.seek(riffSizePos);
        le32(end - 8);
        f.close();
    }

    /** Growable little-endian byte buffer for the index. */
    static final class ByteBuf {
        private byte[] b = new byte[16 * 1024];
        private int n;

        void ensure(int more) {
            if (n + more > b.length) {
                byte[] nb = new byte[Math.max(b.length * 2, n + more)];
                System.arraycopy(b, 0, nb, 0, n);
                b = nb;
            }
        }

        void ascii(String s) {
            ensure(4);
            for (int i = 0; i < 4; i++) b[n++] = (byte) s.charAt(i);
        }

        void le32(long v) {
            ensure(4);
            b[n++] = (byte) v;
            b[n++] = (byte) (v >> 8);
            b[n++] = (byte) (v >> 16);
            b[n++] = (byte) (v >> 24);
        }

        int size() {
            return n;
        }

        byte[] bytes() {
            return b;
        }
    }
}
