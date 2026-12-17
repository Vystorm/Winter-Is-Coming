package at.vystorm.winter.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/** The byte format of one chunk record: version, migration mark, the chunk's palette and the positions, with a CRC. Server thread only (like {@link TrackedBlocks}). */
final class TrackedFormat {
    private final TrackedBlocks b;

    TrackedFormat(TrackedBlocks b) { this.b = b; }

    // ---- format -----------------------------------------------------------------------------------------------------
    /** version, migration mark, palette of this chunk, then per position: local position and three palette indexes. */
    byte[] encode(TrackedBlocks.Records r, boolean marked) {
        Map<Integer, Integer> local = new HashMap<>();
        List<String> strings = new ArrayList<>();
        for (int i = 0; i < r.n; i++) {
            long v = r.val[i];
            for (int id : new int[]{TrackedBlocks.original(v), TrackedBlocks.previous(v), TrackedBlocks.expected(v)}) {
                if (TrackedBlocks.isReleased(v) && id != TrackedBlocks.original(v)) continue;
                if (local.putIfAbsent(id, strings.size()) == null) strings.add(b.palette.get(id));
            }
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(32 + r.n * 6 + strings.size() * 24);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(TrackedBlocks.FORMAT);
            UUID mark = marked ? r.migrated : new UUID(0, 0);
            out.writeLong(mark.getMostSignificantBits());
            out.writeLong(mark.getLeastSignificantBits());
            varint(out, strings.size());
            for (String s : strings) out.writeUTF(s);
            varint(out, r.n);
            int last = Integer.MIN_VALUE;
            for (int i = 0; i < r.n; i++) {
                long v = r.val[i];
                // Positions ascend: store the distance to the previous one.
                varint(out, i == 0 ? zigzag(r.pos[i]) : r.pos[i] - last);
                last = r.pos[i];
                if (TrackedBlocks.isReleased(v)) {
                    varint(out, 0);
                    varint(out, local.get(TrackedBlocks.original(v)));
                } else {
                    // 1 = previous and expected equal (the settled case), 2 = all three given
                    boolean settled = TrackedBlocks.previous(v) == TrackedBlocks.expected(v);
                    varint(out, settled ? 1 : 2);
                    varint(out, local.get(TrackedBlocks.original(v)));
                    varint(out, local.get(TrackedBlocks.expected(v)));
                    if (!settled) varint(out, local.get(TrackedBlocks.previous(v)));
                }
            }
            CRC32 crc = new CRC32();
            crc.update(bytes.toByteArray());
            out.writeInt((int)crc.getValue());
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void decode(byte[] data, TrackedBlocks.Records r) throws IOException {
        if (data.length < 4) throw new IOException("record too short");
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length - 4);
        int stored = (data[data.length - 4] & 255) << 24 | (data[data.length - 3] & 255) << 16 | (data[data.length - 2] & 255) << 8 | data[data.length - 1] & 255;
        if ((int)crc.getValue() != stored) throw new IOException("checksum mismatch");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 0, data.length - 4));
        int format = in.readUnsignedByte();
        if (format != TrackedBlocks.FORMAT) throw new IOException("unsupported record format " + format);
        UUID mark = new UUID(in.readLong(), in.readLong());
        r.migrated = mark.getMostSignificantBits() == 0 && mark.getLeastSignificantBits() == 0 ? null : mark;
        int strings = varint(in);
        if (strings < 0 || strings > 1 << 16) throw new IOException("bad palette size");
        int[] global = new int[strings];
        for (int i = 0; i < strings; i++) global[i] = b.id(in.readUTF());
        int n = varint(in);
        if (n < 0 || n > 1 << 20) throw new IOException("bad record count");
        r.pos = new int[n];
        r.val = new long[n];
        int last = 0;
        for (int i = 0; i < n; i++) {
            int p = i == 0 ? unzigzag(varint(in)) : last + varint(in);
            if (i > 0 && p <= last) throw new IOException("positions out of order");
            last = p;
            int kind = varint(in);
            long v;
            if (kind == 0) v = TrackedBlocks.RELEASED | global[index(in, strings)];
            else if (kind == 1) {
                int o = global[index(in, strings)], e = global[index(in, strings)];
                v = TrackedBlocks.pack(o, e, e);
                r.active++;
            } else if (kind == 2) {
                int o = global[index(in, strings)], e = global[index(in, strings)], pr = global[index(in, strings)];
                v = TrackedBlocks.pack(o, pr, e);
                r.active++;
            } else throw new IOException("bad entry kind " + kind);
            r.pos[i] = p;
            r.val[i] = v;
        }
        r.n = n;
        if (in.available() != 0) throw new IOException("trailing bytes");
    }

    private static int index(DataInputStream in, int size) throws IOException {
        int i = varint(in);
        if (i < 0 || i >= size) throw new IOException("bad palette index");
        return i;
    }

    private static int zigzag(int v) { return v << 1 ^ v >> 31; }

    private static int unzigzag(int v) { return v >>> 1 ^ -(v & 1); }

    private static void varint(DataOutputStream out, int v) throws IOException {
        while ((v & ~0x7F) != 0) {
            out.writeByte(v & 0x7F | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int varint(DataInputStream in) throws IOException {
        int v = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = in.readUnsignedByte();
            v |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return v;
        }
        throw new IOException("varint too long");
    }
}
