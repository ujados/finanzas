package finanzas.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tipos de dato pequeños del dominio, agrupados en un fichero. */
public final class Records {
    private Records() {}

    /** Grupo funcional de una categoría: decide cómo cuenta en los cálculos. */
    public enum Group {
        SALARY("NOMINA"), RENT("ALQUILER"), OTHER_INCOME("INGRESO_OTRO"), INTERNAL("INTERNO"),
        UNIDENTIFIED("SIN_IDENTIFICAR"), PROPERTY("PISO"), EXTRAORDINARY("EXTRAORDINARIO"), EXPENSE("GASTO");

        private final String code;

        Group(String code) { this.code = code; }

        /** Código del grupo en categories.csv y en el Excel. */
        public String code() { return code; }

        public static Group fromCode(String code) {
            return Arrays.stream(values()).filter(g -> g.code.equals(code)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Grupo de categoría desconocido: " + code));
        }
    }

    public record Category(String name, Group group) {}

    /** Foto del patrimonio en una fecha: saldo por cuenta (las cuentas son las columnas de snapshots.csv). */
    public record Snapshot(LocalDate date, Map<String, BigDecimal> balances) {
        public Snapshot {
            balances = Collections.unmodifiableMap(new LinkedHashMap<>(balances));
        }

        public BigDecimal get(String account) {
            return balances.getOrDefault(account, BigDecimal.ZERO);
        }

        public BigDecimal total() {
            return balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        /** Cuentas que aparecen en alguna foto, en orden de aparición. */
        public static List<String> accounts(List<Snapshot> snapshots) {
            return snapshots.stream().flatMap(s -> s.balances().keySet().stream()).distinct().toList();
        }
    }

    /** Posición de un bróker en una fecha (tipo INVERSION o EFECTIVO). */
    public record Position(LocalDate date, String broker, String instrument, String isin, String type,
                           BigDecimal value, BigDecimal cost) {
        public boolean isCash() { return "EFECTIVO".equals(type); }

        /** Las de un bróker en una fecha concreta. */
        public static List<Position> of(List<Position> positions, String broker, LocalDate date) {
            return positions.stream().filter(p -> p.broker().equals(broker) && p.date().equals(date)).toList();
        }
    }

    /** Línea de un ejercicio cerrado (2024, 2025...), introducida a mano. */
    public record ClosedYearLine(int year, String section, String item, BigDecimal amount, String note) {}

    public record PlanItem(String asset, String broker, BigDecimal monthlyEur) {}

    /** Operación de Trade Republic (export nativo o extracto). */
    public record TrTransaction(LocalDate date, String category, String type, String assetClass, String name,
                                String isin, BigDecimal shares, BigDecimal price, BigDecimal amount,
                                BigDecimal fee, BigDecimal withholding, String description) {
        public String dedupKey() {
            return date + "|" + type + "|" + isin + "|" + (amount == null ? "" : amount.stripTrailingZeros().toPlainString())
                    + "|" + (shares == null ? "" : shares.stripTrailingZeros().toPlainString());
        }
    }
}
