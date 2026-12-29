package com.killer560.hub.util;

import java.io.EOFException;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.ZipException;

/**
 * Unpacks a gzip answer while it arrives, straight into the reader its caller asked for: that reader's own size limit
 * counts unpacked bytes, a stream stays a stream, and the packed bytes are never collected. An answer that is cut off,
 * damaged, not gzip at all or larger than {@code max} unpacked ends with an IOException, never as a short answer.
 */
final class GunzipBody<T> implements HttpResponse.BodySubscriber<T> {

    /** A gzip header may hold a file name and a comment of any length. */
    private static final int MAX_HEADER = 1 << 16;

    private final HttpResponse.BodySubscriber<T> to;
    private final long max;
    private final Inflater inflater = new Inflater(true);
    private final CRC32 crc = new CRC32();
    private final byte[] piece = new byte[1 << 14];
    /** The bytes around the packed data so far: the header, then the 8 behind it (checksum and size). */
    private byte[] frame = {};
    private boolean inData;
    private boolean over;
    private Flow.Subscription from;

    GunzipBody(HttpResponse.BodySubscriber<T> to, long max) {
        this.to = to;
        this.max = max;
    }

    @Override
    public CompletionStage<T> getBody() { return to.getBody(); }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        from = subscription;
        to.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> packed) {
        if (over) return;
        List<ByteBuffer> out = new ArrayList<>();
        try {
            for (ByteBuffer in : packed) unpack(in, out);
        } catch (IOException | DataFormatException e) {
            from.cancel();
            onError(e instanceof IOException ? e : new ZipException("damaged gzip answer: " + e.getMessage()));
            return;
        }
        if (out.isEmpty()) from.request(1); // header or checksum only: the reader still waits for the piece it asked for
        else to.onNext(out);
    }

    private void unpack(ByteBuffer in, List<ByteBuffer> out) throws IOException, DataFormatException {
        if (!inData) {
            keep(in);
            int start = dataStart(frame);
            if (start < 0) {
                if (frame.length > MAX_HEADER) throw new ZipException("gzip header too long");
                return;
            }
            in = ByteBuffer.wrap(frame, start, frame.length - start);
            frame = new byte[0];
            inData = true;
        }
        if (!inflater.finished()) {
            inflater.setInput(in);
            for (int n; (n = inflater.inflate(piece)) > 0; ) {
                if (inflater.getBytesWritten() > max) throw new IOException("answer unpacks to more than " + max + " bytes");
                crc.update(piece, 0, n);
                out.add(ByteBuffer.wrap(Arrays.copyOf(piece, n)));
            }
        }
        keep(in);
        if (frame.length > 8) throw new ZipException("data behind the end of a gzip answer");
    }

    /** Moves what is left of {@code in} to {@link #frame}. */
    private void keep(ByteBuffer in) {
        int had = frame.length;
        frame = Arrays.copyOf(frame, had + in.remaining());
        in.get(frame, had, in.remaining());
    }

    /** Where the packed data starts behind the gzip header (RFC 1952) in {@code b}, or -1 while the header is not whole. */
    private static int dataStart(byte[] b) throws ZipException {
        if (b.length < 10) return -1;
        if (b[0] != 0x1f || b[1] != (byte) 0x8b || b[2] != 8) throw new ZipException("answer is not gzip");
        int flags = b[3];
        int at = 10;
        if ((flags & 4) != 0) at = b.length < 12 ? b.length + 1 : 12 + (b[10] & 255) + ((b[11] & 255) << 8);
        for (int texts = Integer.bitCount(flags & 24); texts > 0; texts--) { // file name and comment, each up to a zero
            while (at < b.length && b[at] != 0) at++;
            at++;
        }
        if ((flags & 2) != 0) at += 2;
        return at <= b.length ? at : -1;
    }

    @Override
    public void onError(Throwable error) {
        if (over) return;
        over = true;
        inflater.end();
        to.onError(error);
    }

    @Override
    public void onComplete() {
        if (over) return;
        if (!inData && frame.length == 0 || whole()) { // no byte at all is an answer without a body (304)
            over = true;
            inflater.end();
            to.onComplete();
        } else {
            onError(new EOFException("gzip answer cut off or damaged"));
        }
    }

    private boolean whole() {
        if (!inflater.finished() || frame.length != 8) return false;
        ByteBuffer end = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        return end.getInt() == (int) crc.getValue() && end.getInt() == (int) inflater.getBytesWritten();
    }
}
