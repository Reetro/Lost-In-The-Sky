package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphFormat;
import com.reetro.lostinthesky.ai.graph.GraphFormatException;
import com.reetro.lostinthesky.ai.graph.GraphModel;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The player's own graphs, on their computer. Names are without folder or extension. */
final class GraphFiles {
    static final int MAX_NAME = 48;
    private static final int MAX_LISTED = 1000;
    /** Names Windows won't have, whatever comes after a dot. */
    private static final Pattern RESERVED = Pattern.compile("(?i)con|prn|aux|nul|com\\d|lpt\\d");

    private final Path folder;

    GraphFiles(Path folder) {
        this.folder = folder;
    }

    /** The folder, made if it isn't there yet. */
    Path folder() throws IOException {
        return Files.createDirectories(folder);
    }

    /** Letters, digits, spaces, _ and -: nothing that could get out of the folder. */
    static boolean allowed(String text) {
        return text.length() <= MAX_NAME
                && text.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-');
    }

    static boolean validName(String name) {
        return !name.isBlank() && name.equals(name.strip()) && allowed(name) && !RESERVED.matcher(name).matches();
    }

    private Path path(String name) throws IOException {
        if (!validName(name)) {
            throw new IOException("bad name");
        }
        return folder().resolve(name + GraphFormat.EXTENSION);
    }

    boolean exists(String name) throws IOException {
        return Files.exists(path(name));
    }

    /** Files with names this couldn't have written aren't in it. */
    List<String> list() throws IOException {
        try (Stream<Path> files = Files.list(folder())) {
            return files.filter(Files::isRegularFile).map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(GraphFormat.EXTENSION))
                    .map(name -> name.substring(0, name.length() - GraphFormat.EXTENSION.length()))
                    .filter(GraphFiles::validName).limit(MAX_LISTED)
                    .sorted((a, b) -> a.toLowerCase(Locale.ROOT).compareTo(b.toLowerCase(Locale.ROOT))).toList();
        }
    }

    GraphModel load(String name) throws IOException, GraphFormatException {
        try (InputStream in = Files.newInputStream(path(name))) {
            return GraphFormat.read(in.readNBytes(GraphFormat.MAX_BYTES + 1)); // one more: too big is for it to say
        }
    }

    /** Replaces what's there, but only once it's all written. */
    void save(String name, GraphModel graph) throws IOException {
        Path file = path(name);
        Path temporary = Files.createTempFile(folder(), "graph", ".tmp");
        try {
            Files.write(temporary, GraphFormat.write(graph));
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
