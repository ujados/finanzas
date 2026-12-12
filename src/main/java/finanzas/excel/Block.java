package finanzas.excel;

import finanzas.excel.Xlsx.Cell;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Rectángulo inmutable de celdas que se compone con otros: en vertical ({@link #stack}) o en horizontal ({@link #beside}).
 * Una celda null es un hueco (no se escribe). Así una hoja se describe como una expresión, sin llevar la cuenta de la fila.
 */
public record Block(List<List<Cell>> rows) {

    public static final Block EMPTY = new Block(List.of());

    public static Block row(Cell... cells) { return row(Arrays.asList(cells)); }

    public static Block row(List<Cell> cells) { return new Block(List.of(cells)); }

    /** Una fila por elemento. */
    public static <T> Block rows(Collection<T> xs, Function<T, List<Cell>> row) {
        return new Block(xs.stream().map(row).toList());
    }

    /** {@code n} filas en blanco. */
    public static Block gap(int n) { return new Block(Collections.nCopies(n, List.of())); }

    public static Block stack(Block... blocks) { return stack(Arrays.stream(blocks)); }

    public static Block stack(Stream<Block> blocks) {
        return new Block(blocks.flatMap(b -> b.rows.stream()).toList());
    }

    /** Coloca {@code other} a la derecha, empezando en la columna {@code col}. */
    public Block beside(Block other, int col) {
        return new Block(IntStream.range(0, Math.max(height(), other.height()))
                .mapToObj(f -> Stream.concat(
                        IntStream.range(0, col).mapToObj(c -> cell(f, c)),
                        f < other.height() ? other.rows.get(f).stream() : Stream.empty()).toList())
                .toList());
    }

    public int height() { return rows.size(); }

    /** Celda en (fila, columna), o null si es un hueco. */
    public Cell cell(int f, int c) {
        return f < rows.size() && c < rows.get(f).size() ? rows.get(f).get(c) : null;
    }
}
