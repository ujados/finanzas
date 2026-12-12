package finanzas.io;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.function.Function;
import java.util.stream.Stream;

/** Conversión de números entre texto (CSV / exports bancarios) y BigDecimal. */
public final class Num {
    private Num() {}

    /** Formato del repo: punto decimal, sin separador de miles. Vacío → null. */
    public static BigDecimal parse(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return new BigDecimal(t);
    }

    public static BigDecimal parseOrZero(String s) {
        return orZero(parse(s));
    }

    /**
     * Formato "humano" de bancos: admite "2.500,10", "1234,56", "-40.00", "2.500,10 EUR".
     * Regla: si hay coma, la coma es el decimal y los puntos son miles.
     */
    public static BigDecimal parseLoose(String s) {
        if (s == null) return null;
        String t = s.replace("EUR", "").replace("€", "").replace(" ", "").replace(" ", "").trim();
        if (t.isEmpty()) return null;
        if (t.indexOf(',') >= 0) t = t.replace(".", "").replace(',', '.');
        return new BigDecimal(t);
    }

    public static String str(BigDecimal v) {
        if (v == null) return "";
        BigDecimal s = v.stripTrailingZeros();
        if (s.scale() < 0) s = s.setScale(0);
        return s.toPlainString();
    }

    /** Redondeo a céntimos para resultados calculados. */
    public static String money(BigDecimal v) {
        return v == null ? "" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** Suma exacta (0 si no hay nada). */
    public static BigDecimal sum(Stream<BigDecimal> values) {
        return values.reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static <T> BigDecimal sum(Collection<T> xs, Function<T, BigDecimal> amount) {
        return sum(xs.stream().map(amount));
    }

    public static BigDecimal orZero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** División que devuelve 0 si el divisor es 0. */
    public static BigDecimal ratio(BigDecimal a, BigDecimal b) {
        return b.signum() == 0 ? BigDecimal.ZERO : a.divide(b, MathContext.DECIMAL64);
    }
}
