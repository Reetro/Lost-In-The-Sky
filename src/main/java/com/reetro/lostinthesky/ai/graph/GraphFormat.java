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
import java.util.UUID;
import com.reetro.lostinthesky.ai.graph.nodes.VariableNode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 *   <li>the node types used, so each is there once: how many, then each one's length and UTF-8</li>
 *   <li>the variables (from version 2): how many, then for each its name (length, UTF-8), type and value. A world ref
 *       (from version 4) is its kind, then for an entity its UUID (two 8-byte numbers) and label, for a block x, y and
 *       z. Codes and files leave them empty, since they point at things in one world; only the controller keeps them</li>
 *   <li>the nodes: how many, then for each its type (a name), the length of what's in it, and that: x and y; from
 *       version 2 a variable node's variable, then how many ports and for each the node its wire comes from (its
 *       place in this list, plus one; 0 is none)</li>
 *   <li>(each port, from version 5, also has its type and its own value, used while no variable is wired in)</li>
 *   <li>(from version 6, each port's wire also says which output of that node it comes from, plus one, 0 for a
 *       variable node; and after the ports, how many choices and each one's picked option)</li>
 *   <li>(from version 7, last, the title it was given in the editor: length and UTF-8, empty for its type's name)</li>
 *   <li>(from version 8, after that, the node it points at, as a Call Event at its event: its place plus one, 0 none)</li>
 *   <li>the tree (from version 3): how many links, then for each the child's and the parent's place among the nodes,
 *       and from version 6 which of the parent's bottom pins</li>
 * </ul>
 * Numbers are 7 bits to a byte, lowest first; ones that can be negative are zigzagged. Decimals are 8 bytes.
 */
public final class GraphFormat {
    public static final String EXTENSION = ".skyai";
    public static final int MAX_BYTES = 64 * 1024;
    /** The longest code there can be, and some for whatever it was pasted along with. */
    public static final int MAX_CODE = MAX_BYTES / 3 * 4 + 1024;
    public static final int MAX_NODES = 256;
    public static final int MAX_POSITION = 100_000;

    private static final byte[] MAGIC = "SKYAI".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 8;
    /** Still read. */
    private static final int FIRST_VERSION = 1;
    private static final int MAX_PORTS = 64;
    private static final int HEADER = MAGIC.length + 1 + Integer.BYTES;
    /** However small it was packed. */
    private static final int MAX_BODY = 256 * 1024;
    private static final int MAX_NAMES = 1024;
    private static final int MAX_NAME_BYTES = 128;
    private static final String CODE_PREFIX = "SKYAI" + VERSION + ":";
    private static final Pattern CODE_START = Pattern.compile("SKYAI(\\d+):");

    private GraphFormat() {
    }

    // ---------------------------------------------------------------- codes

    public static String toCode(GraphModel graph) {
        return toCode(graph, false);
    }

    /** @param worldRefs keep what world refs point at, as for copy and paste within one world */
    public static String toCode(GraphModel graph, boolean worldRefs) {
        return CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(write(graph, worldRefs));
    }

    /** For sharing (codes and files): world refs are left empty. */
    public static byte[] write(GraphModel graph) {
        return write(graph, false);
    }

    /** Spaces, line breaks and the backticks chats put round code don't matter. */
    public static GraphModel fromCode(String text) throws GraphFormatException {
        if (text.length() > MAX_CODE) {
            throw new GraphFormatException(Reason.TOO_BIG, "code of " + text.length() + " characters");
        }
        String code = text.replaceAll("[\\s`]+", "");
        Matcher prefix = CODE_START.matcher(code);
        if (!prefix.lookingAt()) {
            throw new GraphFormatException(Reason.NOT_A_GRAPH, "no SKYAI prefix");
        }
        int version = prefix.group(1).length() > 3 ? Integer.MAX_VALUE : Integer.parseInt(prefix.group(1));
        if (version < FIRST_VERSION || version > VERSION) {
            throw new GraphFormatException(Reason.UNKNOWN, "code version " + prefix.group(1));
        }
        code = code.substring(prefix.end());
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(code);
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

    /** @param worldRefs keep what world refs point at: only for the controller's own copy */
    public static byte[] write(GraphModel graph, boolean worldRefs) {
        Map<String, Integer> names = new LinkedHashMap<>();
        List<AiNode> list = graph.nodes();
        Writer variables = new Writer();
        variables.number(graph.variables().size());
        for (GraphVariable variable : graph.variables()) {
            variables.block(variable.name().getBytes(StandardCharsets.UTF_8));
            variables.number(variable.type().ordinal());
            writeValue(variables, variable, worldRefs);
        }
        Writer nodes = new Writer();
        nodes.number(list.size());
        for (AiNode node : list) {
            Writer content = new Writer();
            content.signed(node.x());
            content.signed(node.y());
            if (node instanceof VariableNode variableNode) {
                content.number(variableNode.variable());
            }
            content.number(node.ports().size());
            for (VariablePort port : node.ports()) {
                content.number(port.source() == null ? 0 : list.indexOf(port.source()) + 1);
                content.number(port.output() + 1);
                content.number(port.type().ordinal());
                writeValue(content, port.value(), worldRefs);
            }
            content.number(node.choices().size());
            for (Choice choice : node.choices()) {
                content.number(choice.selected());
            }
            content.block(node.title().getBytes(StandardCharsets.UTF_8));
            content.number(node.linked() == null ? 0 : list.indexOf(node.linked()) + 1);
            nodes.number(names.computeIfAbsent(node.type(), name -> names.size()));
            nodes.block(content.bytes());
        }
        Writer body = new Writer();
        body.number(names.size());
        names.keySet().forEach(name -> body.block(name.getBytes(StandardCharsets.UTF_8)));
        body.raw(variables.bytes());
        body.raw(nodes.bytes());
        List<AiNode> children = list.stream().filter(node -> graph.parent(node) != null).toList();
        body.number(children.size());
        for (AiNode child : children) {
            body.number(list.indexOf(child));
            body.number(list.indexOf(graph.parent(child)));
            body.number(graph.branch(child));
        }

        byte[] packed = deflate(body.bytes());
        return ByteBuffer.allocate(HEADER + packed.length).put(MAGIC).put((byte) VERSION).putInt(checksum(body.bytes()))
                .put(packed).array();
    }

    /** What a variable or a port holds, by its type. A world ref is left empty unless {@code worldRefs}. */
    private static void writeValue(Writer out, GraphVariable variable, boolean worldRefs) {
        switch (variable.type()) {
            case BOOLEAN -> out.number(variable.bool() ? 1 : 0);
            case VECTOR3 -> {
                out.decimal(variable.vector().x());
                out.decimal(variable.vector().y());
                out.decimal(variable.vector().z());
            }
            case NUMBER -> out.decimal(variable.number());
            case STRING -> out.block(variable.string().getBytes(StandardCharsets.UTF_8));
            case WORLD_REF -> {
                WorldRef ref = worldRefs ? variable.worldRef() : WorldRef.NOTHING;
                out.number(ref.kind().ordinal());
                switch (ref.kind()) {
                    case ENTITY -> {
                        out.eight(ref.entity().getMostSignificantBits());
                        out.eight(ref.entity().getLeastSignificantBits());
                        out.block(ref.label().getBytes(StandardCharsets.UTF_8));
                    }
                    case BLOCK -> {
                        out.signed(ref.x());
                        out.signed(ref.y());
                        out.signed(ref.z());
                    }
                    case NOTHING -> {
                    }
                }
            }
        }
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

        void decimal(double value) {
            eight(Double.doubleToLongBits(value));
        }

        void eight(long bits) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                out.write((int) (bits >>> shift));
            }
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
        if (version < FIRST_VERSION || version > VERSION) {
            throw new GraphFormatException(Reason.UNKNOWN, "version " + version);
        }
        int checksum = header.getInt();
        byte[] body = inflate(bytes, HEADER);
        if (checksum(body) != checksum) {
            throw new GraphFormatException(Reason.DAMAGED, "wrong checksum");
        }
        Reader reader = new Reader(body);
        GraphModel graph = readBody(reader, version);
        reader.expectEnd();
        return graph;
    }

    /** @param output the source's output, or -1 for a variable node */
    private record Wire(AiNode node, int port, int source, int output) {
    }

    private static GraphModel readBody(Reader reader, int version) throws GraphFormatException {
        int nameCount = reader.count(MAX_NAMES);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < nameCount; i++) {
            names.add(new String(reader.block(MAX_NAME_BYTES), StandardCharsets.UTF_8));
        }
        GraphModel graph = new GraphModel();
        if (version >= 2) {
            readVariables(reader, graph, version);
        }
        boolean rootRead = false;
        List<Wire> wires = new ArrayList<>();
        Map<AiNode, Integer> nodeLinks = new java.util.IdentityHashMap<>();
        // In the file's order, which wires and links go by: not the graph's, where the root is always first.
        List<AiNode> read = new ArrayList<>();
        int nodeCount = reader.count(MAX_NODES);
        for (int i = 0; i < nodeCount; i++) {
            int name = reader.number();
            if (name < 0 || name >= names.size()) {
                throw damaged("no such name");
            }
            Reader content = new Reader(reader.block(MAX_BODY));
            String type = names.get(name);
            AiNode node;
            if (type.equals(graph.root().type())) {
                if (rootRead) {
                    throw damaged("two roots");
                }
                rootRead = true;
                node = graph.root();
                node.moveTo(content.position(), content.position());
            } else {
                node = type.equals("variable") ? new VariableNode() : NodeTypes.create(type);
                if (node == null) {
                    throw new GraphFormatException(Reason.UNKNOWN, "node " + type);
                }
                if (!graph.add(node, content.position(), content.position())) {
                    throw damaged("can't be added");
                }
            }
            read.add(node);
            if (version >= 2) {
                if (node instanceof VariableNode variableNode) {
                    int variable = content.number();
                    if (graph.variable(variable) == null) {
                        throw damaged("no such variable");
                    }
                    variableNode.setVariable(variable);
                }
                int ports = content.count(MAX_PORTS);
                for (int port = 0; port < ports; port++) {
                    int source = content.number();
                    int output = version >= 6 ? content.number() - 1 : -1;
                    // One this version doesn't have is left out.
                    boolean known = port < node.ports().size();
                    if (source != 0 && known) {
                        wires.add(new Wire(node, port, source - 1, output));
                    }
                    if (version >= 5) {
                        int portType = content.number();
                        if (portType < 0 || portType >= VariableType.values().length) {
                            throw new GraphFormatException(Reason.UNKNOWN, "port type " + portType);
                        }
                        // Into the port if it's still that type, else read past it.
                        GraphVariable value = known && node.ports().get(port).type().ordinal() == portType
                                ? node.ports().get(port).value() : new GraphVariable("port", VariableType.values()[portType]);
                        readValue(content, value, version);
                    }
                }
            }
            if (version >= 6) {
                int choices = content.count(MAX_PORTS);
                for (int choice = 0; choice < choices; choice++) {
                    int option = content.number();
                    // One this version doesn't have (or an option it doesn't) is left at its default.
                    if (choice < node.choices().size()) {
                        node.choices().get(choice).select(option);
                    }
                }
            }
            if (version >= 7) {
                node.setTitle(new String(content.block(AiNode.MAX_TITLE * 4), StandardCharsets.UTF_8));
            }
            if (version >= 8) {
                int link = content.number();
                if (link != 0) {
                    nodeLinks.put(node, link - 1);
                }
            }
            content.expectEnd();
        }
        if (!rootRead) {
            throw damaged("no root");
        }
        graph.reorder(read);
        if (version >= 3) {
            List<AiNode> list = read;
            int links = reader.count(MAX_NODES);
            for (int i = 0; i < links; i++) {
                int child = reader.number();
                int parent = reader.number();
                int branch = version >= 6 ? reader.number() : 0;
                if (child < 0 || child >= list.size() || parent < 0 || parent >= list.size()
                        || graph.parent(list.get(child)) != null) {
                    throw damaged("bad link");
                }
                GraphModel.TreeProblem problem = graph.connect(list.get(parent), branch, list.get(child));
                // Tasks used to have children: those are left unwired. Anything else is damage.
                if (problem != null && !(problem == GraphModel.TreeProblem.NO_PIN
                        && list.get(parent).kind() == NodeKind.TASK && list.get(child).kind().hasParent())) {
                    throw damaged("bad link");
                }
            }
        }
        for (Map.Entry<AiNode, Integer> link : nodeLinks.entrySet()) {
            if (link.getValue() < 0 || link.getValue() >= read.size() || !graph.link(link.getKey(), read.get(link.getValue()))) {
                throw damaged("bad node link");
            }
        }
        for (Wire wire : wires) {
            if (wire.source() < 0 || wire.source() >= read.size()) {
                throw damaged("bad wire");
            }
            AiNode from = read.get(wire.source());
            VariablePort into = wire.node().ports().get(wire.port());
            boolean connected = wire.output() >= 0 ? graph.connect(into, from, wire.output())
                    : from instanceof VariableNode source && graph.connect(into, source);
            if (!connected) {
                throw damaged("bad wire");
            }
        }
        return graph;
    }

    private static void readVariables(Reader reader, GraphModel graph, int version) throws GraphFormatException {
        int count = reader.count(GraphModel.MAX_VARIABLES);
        VariableType[] types = VariableType.values();
        for (int i = 0; i < count; i++) {
            String name = new String(reader.block(MAX_NAME_BYTES), StandardCharsets.UTF_8);
            int type = reader.number();
            if (type < 0 || type >= types.length || types[type] == VariableType.ANY) {
                throw new GraphFormatException(Reason.UNKNOWN, "variable type " + type);
            }
            if (!GraphVariable.validName(name)) {
                throw damaged("bad variable name");
            }
            GraphVariable variable = new GraphVariable(name, types[type]);
            readValue(reader, variable, version);
            if (graph.addVariable(variable) != i) {
                throw damaged("can't add variable");
            }
        }
    }

    private static void readValue(Reader reader, GraphVariable variable, int version) throws GraphFormatException {
        switch (variable.type()) {
            case BOOLEAN -> {
                int value = reader.number();
                if (value != 0 && value != 1) {
                    throw damaged("bad boolean");
                }
                variable.setBool(value == 1);
            }
            case VECTOR3 -> variable.setVector(reader.decimal(), reader.decimal(), reader.decimal());
            case NUMBER -> variable.setNumber(reader.decimal());
            case STRING -> variable.setString(new String(reader.block(GraphVariable.MAX_STRING * 4), StandardCharsets.UTF_8));
            case WORLD_REF -> {
                if (version >= 4) {
                    variable.setWorldRef(readWorldRef(reader));
                }
            }
        }
    }

    private static WorldRef readWorldRef(Reader reader) throws GraphFormatException {
        int kind = reader.number();
        return switch (kind) {
            case 0 -> WorldRef.NOTHING;
            case 1 -> {
                UUID entity = new UUID(reader.eight(), reader.eight());
                String label = new String(reader.block(GraphVariable.MAX_NAME * 4), StandardCharsets.UTF_8);
                yield WorldRef.entity(entity, label);
            }
            case 2 -> WorldRef.block(reader.signed(), reader.signed(), reader.signed());
            default -> throw damaged("bad world ref");
        };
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

        long eight() throws GraphFormatException {
            if (bytes.length - at < Long.BYTES) {
                throw damaged("cut short");
            }
            long bits = 0;
            for (int i = 0; i < Long.BYTES; i++) {
                bits = bits << 8 | bytes[at++] & 0xFF;
            }
            return bits;
        }

        int signed() throws GraphFormatException {
            int number = number();
            return number >>> 1 ^ -(number & 1);
        }

        double decimal() throws GraphFormatException {
            double value = Double.longBitsToDouble(eight());
            if (!Double.isFinite(value)) {
                throw damaged("not a number");
            }
            return value;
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
