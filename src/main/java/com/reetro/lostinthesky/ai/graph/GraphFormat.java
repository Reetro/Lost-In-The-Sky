package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.graph.GraphFormatException.Reason;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Graphs as bytes ({@code .skyai} files) and as text (codes: the same bytes in base64). What's read may come from
 * anyone, so nothing in it is trusted.
 *
 * <p>{@code "SKYAI"}, version (1 byte), CRC-32 of the body (4 bytes), then the body, deflated:
 * <ul>
 *   <li>the names used, so each is there once: how many, then each one's length and UTF-8</li>
 *   <li>the nodes: how many, then for each its type (a name), the length of what's in it, and that: x and y</li>
 * </ul>
 * Numbers are 7 bits to a byte, lowest first; ones that can be negative are zigzagged.
 */
public final class GraphFormat {
    public static final String EXTENSION = ".skyai";
    public static final int MAX_BYTES = 64 * 1024;
    /** The longest code there can be, and some for whatever it was pasted along with. */
    public static final int MAX_CODE = MAX_BYTES / 3 * 4 + 1024;
    public static final int MAX_NODES = 256;
    public static final int MAX_POSITION = 100_000;

    private static final byte[] MAGIC = "SKYAI".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;
    private static final int HEADER = MAGIC.length + 1 + Integer.BYTES;
    /** However small it was packed. */
    private static final int MAX_BODY = 256 * 1024;
    private static final int MAX_NAMES = 1024;
    private static final int MAX_NAME_BYTES = 128;
    private static final String CODE_PREFIX = "SKYAI" + VERSION + ":";
    private static final String ANY_CODE_PREFIX = "SKYAI\\d+:.*";

    private GraphFormat() {
    }

    // ---------------------------------------------------------------- codes

    public static String toCode(GraphModel graph) {
        return CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(write(graph));
    }

    /** Spaces, line breaks and the backticks chats put round code don't matter. */
    public static GraphModel fromCode(String text) throws GraphFormatException {
        if (text.length() > MAX_CODE) {
            throw new GraphFormatException(Reason.TOO_BIG, "code of " + text.length() + " characters");
        }
        String code = text.replaceAll("[\\s`]+", "");
        if (!code.startsWith(CODE_PREFIX)) {
            throw new GraphFormatException(code.matches(ANY_CODE_PREFIX) ? Reason.UNKNOWN : Reason.NOT_A_GRAPH, "no " + CODE_PREFIX);
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(code.substring(CODE_PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new GraphFormatException(Reason.DAMAGED, "not base64");
        }
        // However damaged, it did say it's a graph.
        if (bytes.length < HEADER) {
            throw new GraphFormatException(Reason.DAMAGED, "cut short");
        }
        return read(bytes);
    }

    // ---------------------------------------------------------------- writing

    public static byte[] write(GraphModel graph) {
        Map<String, Integer> names = new LinkedHashMap<>();
        Writer nodes = new Writer();
        nodes.number(graph.nodes().size());
        for (AiNode node : graph.nodes()) {
            Writer content = new Writer();
            content.signed(node.x());
            content.signed(node.y());
            nodes.number(names.computeIfAbsent(node.type(), name -> names.size()));
            nodes.block(content.bytes());
        }
        Writer body = new Writer();
        body.number(names.size());
        names.keySet().forEach(name -> body.block(name.getBytes(StandardCharsets.UTF_8)));
        body.raw(nodes.bytes());

        byte[] packed = deflate(body.bytes());
        return ByteBuffer.allocate(HEADER + packed.length).put(MAGIC).put((byte) VERSION).putInt(checksum(body.bytes()))
                .put(packed).array();
    }

    private static byte[] deflate(byte[] bytes) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(bytes);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static int checksum(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return (int) crc.getValue();
    }

    private static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        void number(int value) {
            while ((value & ~0x7F) != 0) {
                out.write(value & 0x7F | 0x80);
                value >>>= 7;
            }
            out.write(value);
        }

        void signed(int value) {
            number(value << 1 ^ value >> 31);
        }

        void raw(byte[] bytes) {
            out.writeBytes(bytes);
        }

        void block(byte[] bytes) {
            number(bytes.length);
            raw(bytes);
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }

    // ---------------------------------------------------------------- reading

    public static GraphModel read(byte[] bytes) throws GraphFormatException {
        if (bytes.length > MAX_BYTES) {
            throw new GraphFormatException(Reason.TOO_BIG, bytes.length + " bytes");
        }
        if (bytes.length < HEADER || !Arrays.equals(bytes, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) {
            throw new GraphFormatException(Reason.NOT_A_GRAPH, "no header");
        }
        ByteBuffer header = ByteBuffer.wrap(bytes, MAGIC.length, HEADER - MAGIC.length);
        int version = header.get() & 0xFF;
        if (version != VERSION) {
            throw new GraphFormatException(Reason.UNKNOWN, "version " + version);
        }
        int checksum = header.getInt();
        byte[] body = inflate(bytes, HEADER);
        if (checksum(body) != checksum) {
            throw new GraphFormatException(Reason.DAMAGED, "wrong checksum");
        }
        Reader reader = new Reader(body);
        GraphModel graph = readBody(reader);
        reader.expectEnd();
        return graph;
    }

    private static GraphModel readBody(Reader reader) throws GraphFormatException {
        int nameCount = reader.count(MAX_NAMES);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < nameCount; i++) {
            names.add(new String(reader.block(MAX_NAME_BYTES), StandardCharsets.UTF_8));
        }
        GraphModel graph = new GraphModel();
        boolean rootRead = false;
        int nodeCount = reader.count(MAX_NODES);
        for (int i = 0; i < nodeCount; i++) {
            int name = reader.number();
            if (name < 0 || name >= names.size()) {
                throw damaged("no such name");
            }
            Reader content = new Reader(reader.block(MAX_BODY));
            if (!names.get(name).equals(graph.root().type())) {
                throw new GraphFormatException(Reason.UNKNOWN, "node " + names.get(name));
            }
            if (rootRead) {
                throw damaged("two roots");
            }
            rootRead = true;
            graph.root().moveTo(content.position(), content.position());
            content.expectEnd();
        }
        if (!rootRead) {
            throw damaged("no root");
        }
        return graph;
    }

    private static byte[] inflate(byte[] bytes, int from) throws GraphFormatException {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(bytes, from, bytes.length - from);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0 && !inflater.finished()) {
                    throw damaged("cut short");
                }
                out.write(buffer, 0, count);
                if (out.size() > MAX_BODY) {
                    throw new GraphFormatException(Reason.TOO_BIG, "unpacks to too much");
                }
            }
            if (inflater.getRemaining() > 0) {
                throw damaged("something after it");
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw damaged("can't be unpacked");
        } finally {
            inflater.end();
        }
    }

    private static GraphFormatException damaged(String message) {
        return new GraphFormatException(Reason.DAMAGED, message);
    }

    private static final class Reader {
        private final byte[] bytes;
        private int at;

        Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        int number() throws GraphFormatException {
            int value = 0;
            for (int shift = 0; shift < 32; shift += 7) {
                if (at >= bytes.length) {
                    throw damaged("cut short");
                }
                byte next = bytes[at++];
                value |= (next & 0x7F) << shift;
                if (next >= 0) {
                    return value;
                }
            }
            throw damaged("number too long");
        }

        int count(int max) throws GraphFormatException {
            int count = number();
            if (count < 0 || count > max) {
                throw new GraphFormatException(Reason.TOO_BIG, count + " of at most " + max);
            }
            return count;
        }

        int position() throws GraphFormatException {
            int number = number();
            int value = number >>> 1 ^ -(number & 1);
            if (value < -MAX_POSITION || value > MAX_POSITION) {
                throw damaged("too far out");
            }
            return value;
        }

        byte[] block(int max) throws GraphFormatException {
            int length = number();
            if (length < 0 || length > max || length > bytes.length - at) {
                throw damaged("wrong length");
            }
            at += length;
            return Arrays.copyOfRange(bytes, at - length, at);
        }

        void expectEnd() throws GraphFormatException {
            if (at != bytes.length) {
                throw damaged("something left over");
            }
        }
    }
}
