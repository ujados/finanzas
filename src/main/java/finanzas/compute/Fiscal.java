package finanzas.compute;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.io.Num;
import finanzas.model.Records.TrTransaction;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Ganancias patrimoniales realizadas en Trade Republic por FIFO (criterio de Hacienda),
 * más dividendos e intereses, para preparar la base del ahorro del IRPF.
 * Coste de compra incluye comisión; importe de venta neto de comisión.
 */
public final class Fiscal {

    private Fiscal() {}

    public record Sale(LocalDate date, String name, String isin, BigDecimal shares,
                       BigDecimal proceeds, BigDecimal costBasis) {
        public BigDecimal gain() { return proceeds.subtract(costBasis); }
    }

    public record Income(LocalDate date, String type, String name, BigDecimal amount, BigDecimal withholding) {}

    public record Result(List<Sale> sales, List<Income> incomes, List<String> warnings) {
        public BigDecimal gainForYear(int year) {
            return Num.sum(sales.stream().filter(s -> s.date().getYear() == year).map(Sale::gain));
        }
    }

    private static final BigDecimal EPS = new BigDecimal("0.000001");
    private static final Set<String> INCOME_TYPES = Set.of("DIVIDEND", "DIVIDEND_EQUIVALENT_PAYMENT", "INTEREST_PAYMENT");

    /** Lote de compra pendiente de vender. */
    private record Lot(BigDecimal units, BigDecimal cost) {}

    /** Efecto de una operación: cómo quedan los lotes de su ISIN y, si procede, la venta y el aviso que genera. */
    private record Effect(List<Lot> lots, Optional<Sale> sale, Optional<String> warning) {
        static Effect lotsOnly(List<Lot> lots) { return new Effect(lots, Optional.empty(), Optional.empty()); }
    }

    public static Result compute(List<TrTransaction> txs) {
        // sorted() es estable: respeta el orden de llegada en el mismo día
        List<TrTransaction> ordered = txs.stream().sorted(Comparator.comparing(TrTransaction::date)).toList();
        List<Effect> effects = Fn.mapWithState(ordered, Map.<String, List<Lot>>of(), (portfolio, t) -> {
            String isin = Objects.requireNonNullElse(t.isin(), "");
            Effect e = effect(portfolio.getOrDefault(isin, List.of()), t);
            return new Step<>(Fn.with(portfolio, isin, e.lots()), e);
        });
        return new Result(
                effects.stream().flatMap(e -> e.sale().stream()).toList(),
                ordered.stream().filter(t -> INCOME_TYPES.contains(type(t))).map(Fiscal::toIncome).toList(),
                effects.stream().flatMap(e -> e.warning().stream()).toList());
    }

    private static Effect effect(List<Lot> lots, TrTransaction t) {
        return switch (type(t)) {
            case "BUY" -> Effect.lotsOnly(Fn.concat(lots, List.of(new Lot(shares(t),
                    Num.orZero(t.amount()).negate().subtract(Num.orZero(t.fee())))))); // -(-1000) - (-1) = 1001
            case "BUY_CANCELLED" -> cancel(lots, t);
            case "SELL" -> sell(lots, t);
            default -> Effect.lotsOnly(lots);
        };
    }

    /** Quita el lote más reciente con los mismos títulos; si no lo hay, descuenta del último. */
    private static Effect cancel(List<Lot> lots, TrTransaction t) {
        if (lots.isEmpty()) {
            return new Effect(lots, Optional.empty(), Optional.of("Cancelación sin compra previa: " + t.date() + " " + t.name()));
        }
        BigDecimal units = shares(t);
        return Effect.lotsOnly(IntStream.range(0, lots.size()).boxed()
                .filter(i -> lots.get(i).units().subtract(units).abs().compareTo(EPS) <= 0)
                .reduce((a, b) -> b)
                .map(i -> Fn.concat(lots.subList(0, i), lots.subList(i + 1, lots.size())))
                .orElseGet(() -> {
                    Lot last = lots.getLast();
                    return Fn.concat(lots.subList(0, lots.size() - 1), List.of(new Lot(last.units().subtract(units),
                            last.cost().subtract(Num.orZero(t.amount())))));
                }));
    }

    /** Lo que una venta toma de un lote, lo que deja en él y los títulos que aún le quedan por vender. */
    private record Consumption(BigDecimal cost, Optional<Lot> remaining, BigDecimal toSell) {}

    private static Effect sell(List<Lot> lots, TrTransaction t) {
        BigDecimal units = shares(t);
        List<Consumption> consumed = Fn.mapWithState(lots, units, (toSell, lot) -> {
            Consumption c = consume(lot, toSell);
            return new Step<>(c.toSell(), c);
        });
        BigDecimal missing = consumed.isEmpty() ? units : consumed.getLast().toSell();
        Sale sale = new Sale(t.date(), t.name(), t.isin(), units,
                Num.orZero(t.amount()).add(Num.orZero(t.fee())), // 1000.00 + (-1) = 999.00
                Num.sum(consumed, Consumption::cost));
        Optional<String> warning = missing.compareTo(EPS) <= 0 ? Optional.empty() : Optional.of(
                "Venta sin títulos suficientes en el histórico: " + t.date() + " " + t.name() + " (faltan " + missing + ")");
        return new Effect(consumed.stream().flatMap(c -> c.remaining().stream()).toList(), Optional.of(sale), warning);
    }

    private static Consumption consume(Lot lot, BigDecimal toSell) {
        if (toSell.compareTo(EPS) <= 0) return new Consumption(BigDecimal.ZERO, Optional.of(lot), toSell);
        if (lot.units().subtract(toSell).compareTo(EPS) <= 0) {
            return new Consumption(lot.cost(), Optional.empty(), toSell.subtract(lot.units()));
        }
        BigDecimal portion = lot.cost().multiply(toSell).divide(lot.units(), MathContext.DECIMAL64);
        return new Consumption(portion, Optional.of(new Lot(lot.units().subtract(toSell), lot.cost().subtract(portion))), BigDecimal.ZERO);
    }

    private static Income toIncome(TrTransaction t) {
        return new Income(t.date(), type(t).startsWith("INTEREST") ? "Intereses" : "Dividendo",
                t.name() == null || t.name().isBlank() ? "Cuenta remunerada" : t.name(),
                Num.orZero(t.amount()), Num.orZero(t.withholding()));
    }

    private static String type(TrTransaction t) { return Objects.requireNonNullElse(t.type(), ""); }

    private static BigDecimal shares(TrTransaction t) { return Num.orZero(t.shares()).abs(); }
}
