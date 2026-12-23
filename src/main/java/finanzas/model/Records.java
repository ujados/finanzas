package finanzas.model;

import finanzas.io.Num;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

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

        public Position withValue(BigDecimal v) { return new Position(date, broker, instrument, isin, type, v, cost); }

        public Position withCost(BigDecimal c) { return new Position(date, broker, instrument, isin, type, value, c); }

        /** Las de un bróker en una fecha concreta. */
        public static List<Position> of(List<Position> positions, String broker, LocalDate date) {
            return positions.stream().filter(p -> p.broker().equals(broker) && p.date().equals(date)).toList();
        }

        /** Las mismas, pero cambiando todas las de una fecha por otras. */
        public static List<Position> replacing(List<Position> positions, LocalDate date, List<Position> ofDate) {
            return Stream.concat(positions.stream().filter(p -> !p.date().equals(date)), ofDate.stream())
                    .sorted(Comparator.comparing(Position::date)).toList();
        }
    }

    /** Movimiento de la cuenta de efectivo de un bróker. No es un gasto ni un ingreso: solo mueve patrimonio. */
    public record BrokerMovement(LocalDate date, String broker, String description, BigDecimal amount) {
        /**
         * Sin el concepto, que el bróker puede cambiar de una descarga a otra. No se pierde nada: si un día hay dos
         * movimientos del mismo importe, el extracto trae los dos y se cuentan los dos.
         */
        public String dedupKey() { return date + "|" + broker + "|" + amount.stripTrailingZeros().toPlainString(); }
    }

    /** Línea de un ejercicio cerrado (2024, 2025...), introducida a mano. */
    public record ClosedYearLine(int year, String section, String item, BigDecimal amount, String note) {}

    public record PlanItem(String asset, String broker, BigDecimal monthlyEur) {}

    /**
     * Cómo se preveía en una fecha que iba a cerrar un año. Los gastos van en positivo.
     * El ahorro se guarda en vez de calcularse: las previsiones hechas a mano podían usar otro método.
     */
    public record Forecast(LocalDate date, int year, String scenario, int actualMonths,
                           BigDecimal salary, BigDecimal rent, BigDecimal otherIncome,
                           BigDecimal recurringExpenses, BigDecimal extraordinaryExpenses, BigDecimal propertyCosts,
                           BigDecimal savings, BigDecimal netWorth, BigDecimal yearEndNetWorth,
                           BigDecimal nextYearSavings, BigDecimal nextYearEndNetWorth, String note) {
        /** Escenario que se compara con el resultado; cualquier otro nombre es un escenario alternativo. */
        public static final String MAIN = "principal";

        public boolean isMain() { return MAIN.equals(scenario); }

        public BigDecimal income() { return salary.add(rent).add(otherIncome); }

        public BigDecimal expenses() { return recurringExpenses.add(extraordinaryExpenses).add(propertyCosts); }

        public BigDecimal savingsRate() { return Num.ratio(savings, income()); }
    }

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
