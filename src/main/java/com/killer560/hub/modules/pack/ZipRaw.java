package com.killer560.hub.modules.pack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Zip entries moved between archives as their compressed bytes, so cutting a jar into module zips and stitching them
 * back never recompresses. No zip64: a mod jar stays far under 65,535 entries and 4 GB.
 */
public final class ZipRaw {

    /** {@code data} is the entry's bytes as stored in the archive (deflated when {@code method} is 8). */
    public record Entry(String name, int method, long crc, long usize, byte[] data) {

        public byte[] content() throws IOException {
            if (method == 0) {
                return data;
            }
            Inflater inf = new Inflater(true);
            try {
                inf.setInput(data);
                byte[] out = new byte[(int) usize];
                int n = 0;
                while (n < out.length && !inf.finished()) {
                    int r = inf.inflate(out, n, out.length - n);
                    if (r == 0 && (inf.needsInput() || inf.needsDictionary())) {
                        break;
                    }
                    n += r;
                }
                if (n != out.length) {
                    throw new IOException("short entry " + name);
                }
                return out;
            } catch (java.util.zip.DataFormatException e) {
                throw new IOException("bad entry " + name, e);
            } finally {
                inf.end();
            }
        }
    }

    private ZipRaw() {
    }

    public static Entry deflated(String name, byte[] content) {
        CRC32 crc = new CRC32();
        crc.update(content);
        if (content.length == 0) {
            return new Entry(name, 0, 0, 0, content);
        }
        Deflater def = new Deflater(9, true);
        try {
            def.setInput(content);
            def.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(content.length / 2 + 16);
            byte[] buf = new byte[8192];
            while (!def.finished()) {
                out.write(buf, 0, def.deflate(buf));
            }
            return new Entry(name, 8, crc.getValue(), content.length, out.toByteArray());
        } finally {
            def.end();
        }
    }

    public static List<Entry> read(Path zip) throws IOException {
        return read(Files.readAllBytes(zip));
    }

    public static List<Entry> read(byte[] b) throws IOException {
        int eocd = b.length - 22;
        while (eocd >= 0 && u32(b, eocd) != 0x06054b50L) {
            eocd--;
        }
        if (eocd < 0) {
            throw new IOException("not a zip");
        }
        int count = u16(b, eocd + 10);
        long cdOffset = u32(b, eocd + 16);
        if (count == 0xFFFF || cdOffset == 0xFFFFFFFFL) {
            throw new IOException("zip64 archives are not supported");
        }
        List<Entry> out = new ArrayList<>(count);
        int p = (int) cdOffset;
        for (int i = 0; i < count; i++) {
            if (u32(b, p) != 0x02014b50L) {
                throw new IOException("bad central directory");
            }
            int method = u16(b, p + 10);
            long crc = u32(b, p + 16);
            int csize = (int) u32(b, p + 20);
            long usize = u32(b, p + 24);
            int nameLen = u16(b, p + 28);
            int local = (int) u32(b, p + 42);
            String name = new String(b, p + 46, nameLen, StandardCharsets.UTF_8);
            if (method != 0 && method != 8) {
                throw new IOException("unsupported compression in " + name);
            }
            int data = local + 30 + u16(b, local + 26) + u16(b, local + 28);
            byte[] raw = new byte[csize];
            System.arraycopy(b, data, raw, 0, csize);
            out.add(new Entry(name, method, crc, usize, raw));
            p += 46 + nameLen + u16(b, p + 30) + u16(b, p + 32);
        }
        return out;
    }

    public static void write(Path zip, List<Entry> entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(zip)) {
            write(out, entries);
        }
    }

    /** Writes the entries in the given order with one fixed timestamp, so the same entries always give the same bytes.
     *  Returns how many. */
    public static long write(OutputStream zip, List<Entry> entries) throws IOException {
        if (entries.size() >= 0xFFFF) {
            throw new IOException("too many entries for a plain zip: " + entries.size());
        }
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        try (Counting out = new Counting(zip)) {
            for (Entry e : entries) {
                byte[] name = e.name().getBytes(StandardCharsets.UTF_8);
                long offset = out.count;
                le32(out, 0x04034b50L);
                header(out, e, name);
                le16(out, 0);
                out.write(name);
                out.write(e.data());
                le32(cd, 0x02014b50L);
                le16(cd, 20);
                header(cd, e, name);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le32(cd, e.name().endsWith("/") ? 0x10 : 0);
                le32(cd, offset);
                cd.write(name);
            }
            long cdOffset = out.count;
            cd.writeTo(out);
            le32(out, 0x06054b50L);
            le16(out, 0);
            le16(out, 0);
            le16(out, entries.size());
            le16(out, entries.size());
            le32(out, cd.size());
            le32(out, cdOffset);
            le16(out, 0);
            return out.count;
        }
    }

    /** The fields a local and a central header share: version needed .. name length. */
    private static void header(OutputStream out, Entry e, byte[] name) throws IOException {
        le16(out, 20);
        le16(out, 0x0800);
        le16(out, e.method());
        le16(out, 0);
        le16(out, 0x0041); // 1980-02-01, the date Gradle gives reproducible archives
        le32(out, e.crc());
        le32(out, e.data().length);
        le32(out, e.usize());
        le16(out, name.length);
    }

    private static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8;
    }

    private static long u32(byte[] b, int p) {
        return (u16(b, p) | (long) u16(b, p + 2) << 16) & 0xFFFFFFFFL;
    }

    private static void le16(OutputStream out, int v) throws IOException {
        out.write(v);
        out.write(v >>> 8);
    }

    private static void le32(OutputStream out, long v) throws IOException {
        le16(out, (int) v);
        le16(out, (int) (v >>> 16));
    }

    private static final class Counting extends OutputStream {
        private final OutputStream out;
        long count;

        Counting(OutputStream out) {
            this.out = new java.io.BufferedOutputStream(out, 1 << 16);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }
}
