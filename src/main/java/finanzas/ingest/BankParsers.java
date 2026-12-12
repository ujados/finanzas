package finanzas.ingest;

import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.xls.BiffReader;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Parsers de los exports .xls de Santander e imaginBank. Detectan el banco por el contenido. */
public final class BankParsers {

    private BankParsers() {}

    public static final String SANTANDER = "Santander";
    public static final String IMAGIN = "imaginBank";

    /**
     * Resultado de leer un export: movimientos (sin categoría) + saldo que declara el banco, si lo hay.
     * Los movimientos van del más reciente al más antiguo, como los exportan los bancos; si uno nuevo exporta al revés,
     * su parser tiene que darles la vuelta.
     */
    public record BankStatement(String account, List<Movement> movements, BigDecimal declaredBalance, Path source)
            implements Ingestion.Statement {}

    private static final Pattern CARD = Pattern.compile("(?<!\\d)\\d{9,15}(\\d{4})(?!\\d)");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final Predicate<List<Object>> SANTANDER_HEADER =
            row -> cell(row, 0) instanceof String s && s.toLowerCase(Locale.ROOT).startsWith("fecha operaci");
    private static final Predicate<List<Object>> IMAGIN_HEADER =
            row -> isText(cell(row, 0), "fecha") && isText(cell(row, 2), "movimiento");

    public static BankStatement parse(Path file) throws IOException {
        byte[] data = Files.readAllBytes(file);
        if (!BiffReader.isXls(data)) throw new IOException(file + ": no es un .xls de banco reconocible");
        List<List<Object>> grid = BiffReader.readFirstSheet(data);
        if (findRow(grid, SANTANDER_HEADER).isPresent()) return santander(grid, file);
        if (findRow(grid, IMAGIN_HEADER).isPresent()) return imagin(grid, file);
        throw new IOException(file + ": formato de export no reconocido (ni Santander ni imaginBank)");
    }

    /** Enmascara números de tarjeta (13-19 dígitos) dejando los 4 últimos: no deben acabar en git. */
    public static String maskCards(String s) {
        return CARD.matcher(s).replaceAll("****$1");
    }

    static BankStatement santander(List<List<Object>> grid, Path file) {
        int header = findRow(grid, SANTANDER_HEADER).orElseThrow();
        List<Movement> movs = movements(grid, header, file, SANTANDER, 3, 4, row -> str(cell(row, 2)));
        return new BankStatement(SANTANDER, movs, balanceBelowLabel(grid.subList(0, header)), file);
    }

    static BankStatement imagin(List<List<Object>> grid, Path file) {
        int header = findRow(grid, IMAGIN_HEADER).orElseThrow();
        List<Movement> movs = movements(grid, header, file, IMAGIN, 4, 5, BankParsers::imaginDescription);
        // El export viene del más reciente al más antiguo: el primer saldo es el actual.
        BigDecimal balance = movs.stream().map(Movement::balance).filter(Objects::nonNull).findFirst().orElse(null);
        return new BankStatement(IMAGIN, movs, balance, file);
    }

    /** Filas bajo la cabecera con fecha e importe. Un importe que no se entiende es un error, no una fila que saltarse. */
    private static List<Movement> movements(List<List<Object>> grid, int header, Path file, String account,
                                              int amountCol, int balanceCol, Function<List<Object>, String> description) {
        return IntStream.range(header + 1, grid.size()).boxed().flatMap(r -> {
            List<Object> row = grid.get(r);
            LocalDate date = toDate(cell(row, 0));
            Object raw = cell(row, amountCol);
            if (date == null || str(raw).isBlank()) return Stream.<Movement>empty();
            BigDecimal amount = toNumber(raw);
            if (amount == null) {
                throw new IllegalArgumentException(file + ", fila " + (r + 1) + ": no entiendo el importe \"" + raw + "\"");
            }
            return Stream.of(new Movement(date, account, maskCards(description.apply(row)), amount, toNumber(cell(row, balanceCol)), null));
        }).toList();
    }

    private static String imaginDescription(List<Object> row) {
        String mov = str(cell(row, 2)), more = str(cell(row, 3));
        return (more.isEmpty() ? mov : mov + " | " + more).replaceAll("^[\\s|]+|[\\s|]+$", "");
    }

    /** En la cabecera de Santander el saldo va en la celda de debajo de la etiqueta "Saldo". */
    private static BigDecimal balanceBelowLabel(List<List<Object>> header) {
        return IntStream.range(0, header.size() - 1).boxed()
                .flatMap(r -> IntStream.range(0, header.get(r).size())
                        .filter(c -> isText(header.get(r).get(c), "saldo"))
                        .mapToObj(c -> toNumber(cell(header.get(r + 1), c))))
                .filter(Objects::nonNull)
                .reduce((a, b) -> b)
                .orElse(null);
    }

    // ---------- utilidades ----------
    private static OptionalInt findRow(List<List<Object>> grid, Predicate<List<Object>> p) {
        return IntStream.range(0, grid.size()).filter(r -> p.test(grid.get(r))).findFirst();
    }

    private static Object cell(List<Object> row, int c) {
        return c < row.size() ? row.get(c) : null;
    }

    private static boolean isText(Object o, String text) {
        return o instanceof String s && s.trim().equalsIgnoreCase(text);
    }

    private static String str(Object o) {
        return switch (o) {
            case null -> "";
            case Double d -> Num.str(BigDecimal.valueOf(d));
            default -> o.toString().trim();
        };
    }

    static BigDecimal toNumber(Object o) {
        if (o instanceof Double d) return BigDecimal.valueOf(d);
        try {
            return Num.parseLoose(str(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static LocalDate toDate(Object o) {
        if (o instanceof Double d) return d > 20000 && d < 80000 ? BiffReader.excelDate(d) : null;
        String s = str(o);
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s, DMY);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
