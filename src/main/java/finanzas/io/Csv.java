package finanzas.io;

import finanzas.fn.Fn;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** CSV RFC 4180 mínimo (coma, comillas dobles, saltos de línea \n). */
public final class Csv {
    private Csv() {}

    /** Autómata carácter a carácter: el estado mutable es local; vista desde fuera, la función es pura. */
    public static List<List<String>> parse(String text, char sep) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean fieldStarted = false;
        int i = 0;
        if (text.startsWith("﻿")) i = 1; // BOM
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else inQuotes = false;
                } else field.append(c);
            } else if (c == '"') {
                inQuotes = true; fieldStarted = true;
            } else if (c == sep) {
                row.add(field.toString()); field.setLength(0); fieldStarted = true;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                if (fieldStarted) {
                    row.add(field.toString()); rows.add(row);
                }
                row = new ArrayList<>(); field.setLength(0); fieldStarted = false;
            } else {
                field.append(c); fieldStarted = true;
            }
        }
        if (fieldStarted) { row.add(field.toString()); rows.add(row); }
        return rows;
    }

    /** Lee un CSV con cabecera y devuelve una lista de mapas columna → valor. */
    public static List<Map<String, String>> readWithHeader(Path file) throws IOException {
        return readWithHeader(Files.readString(file, StandardCharsets.UTF_8), ',');
    }

    public static List<Map<String, String>> readWithHeader(String text, char sep) {
        List<List<String>> rows = parse(text, sep);
        if (rows.isEmpty()) return List.of();
        List<String> header = rows.getFirst().stream().map(String::trim).toList();
        return rows.stream().skip(1)
                .filter(row -> row.size() > 1 || !row.getFirst().isBlank())
                .map(row -> withHeader(header, row))
                .toList();
    }

    private static Map<String, String> withHeader(List<String> header, List<String> row) {
        return IntStream.range(0, header.size()).boxed()
                .collect(Fn.toOrderedMap(header::get, c -> c < row.size() ? row.get(c) : ""));
    }

    public static String escape(String v) {
        if (v == null) return "";
        return v.chars().anyMatch(c -> ",\"\n\r".indexOf(c) >= 0) ? '"' + v.replace("\"", "\"\"") + '"' : v;
    }

    /**
     * Escribe en un temporal y lo renombra sobre el destino: si algo falla a medias, el fichero anterior queda intacto
     * (data/ es la fuente de verdad).
     */
    public static void write(Path file, List<String> header, List<List<String>> rows) throws IOException {
        Path target = file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, format(header, rows), StandardCharsets.UTF_8);
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String format(List<String> header, List<List<String>> rows) {
        return Stream.concat(Stream.of(header), rows.stream())
                .map(r -> r.stream().map(Csv::escape).collect(Collectors.joining(",", "", "\n")))
                .collect(Collectors.joining());
    }
}
