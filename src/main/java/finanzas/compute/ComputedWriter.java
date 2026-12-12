package finanzas.compute;

import finanzas.compute.Simulation.Column;
import finanzas.fn.Fn;
import finanzas.io.Csv;
import finanzas.io.Num;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Persiste los resultados en computed/*.csv. Son regenerables, pero se versionan a propósito:
 * el diff de un commit enseña cómo cambian tus números mes a mes.
 */
public final class ComputedWriter {

    private ComputedWriter() {}

    /** Un fichero de computed/: los resultados ya convertidos a texto. */
    record Table(String fileName, List<String> header, List<List<String>> rows) {}

    /** Escribe las tablas y borra los CSV de cálculos anteriores que ya no existan. Devuelve cuántas hay. */
    public static int write(Report r, Path dir) throws IOException {
        List<Table> tables = tables(r);
        Files.createDirectories(dir);
        for (Table t : tables) Csv.write(dir.resolve(t.fileName()), t.header(), t.rows());

        var current = tables.stream().map(Table::fileName).collect(Collectors.toSet());
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> stale = files.filter(p -> p.getFileName().toString().endsWith(".csv"))
                    .filter(p -> !current.contains(p.getFileName().toString())).toList();
            for (Path p : stale) Files.delete(p);
        }
        return tables.size();
    }

    static List<Table> tables(Report r) {
        return Fn.concat(
                List.of(simulation(r.sim()), summary(r.summary())),
                r.matrices().stream().map(ComputedWriter::matrix).toList(),
                List.of(fiscal(r.fiscal()), validation(r.validation())));
    }

    private static Table simulation(Simulation.Result s) {
        String y = String.valueOf(s.year());
        List<Column> cols = List.of(s.actual(), s.yearEnd(), s.nextYear());
        String currentDate = s.currentNetWorth() == null ? "" : s.currentNetWorth().date().toString();
        BigDecimal currentTotal = s.currentNetWorth() == null ? null : s.currentNetWorth().total();
        return new Table("simulacion.csv", List.of("bloque", "concepto", "real_" + y, "cierre_" + y, String.valueOf(s.year() + 1)), List.of(
                entry("periodo", "anio", y),
                entry("periodo", "meses_reales", String.valueOf(s.actualMonths())),
                entry("periodo", "corte_datos", s.dataCutoff().toString()),
                columns("personal", "nomina", cols, Column::salary),
                columns("personal", "gasto_recurrente", cols, Column::recurringExpenses),
                columns("personal", "gasto_extraordinario", cols, Column::extraordinaryExpenses),
                columns("personal", "ahorro_personal", cols, Column::personalSavings),
                columns("piso", "alquiler", cols, Column::rent),
                columns("piso", "costes_piso", cols, Column::propertyCosts),
                columns("piso", "resultado_piso", cols, Column::propertyResult),
                columns("total", "ingresos", cols, Column::income),
                columns("total", "ahorro_total", cols, Column::totalSavings),
                Fn.concat(List.of("total", "tasa_ahorro"), cols.stream().map(c -> pct(c.savingsRate())).toList()),
                entry("media_mes", "nomina", Num.money(s.averageSalary())),
                entry("media_mes", "gasto_recurrente", Num.money(s.averageRecurringExpenses())),
                entry("media_mes", "costes_piso", Num.money(s.averagePropertyCosts())),
                List.of("patrimonio", "hoy_" + currentDate, Num.money(currentTotal), Num.money(s.yearEndNetWorth()), Num.money(s.nextYearEndNetWorth())),
                columns("inversion", "aportado", cols, Column::invested),
                columns("inversion", "colchon", cols, Column::cashCushion)));
    }

    private static List<String> entry(String block, String item, String value) {
        return List.of(block, item, value, "", "");
    }

    private static List<String> columns(String block, String item, List<Column> cols,
                                         Function<Column, BigDecimal> f) {
        return Fn.concat(List.of(block, item), cols.stream().map(f).map(Num::money).toList());
    }

    private static String pct(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    private static Table summary(Summary.Result s) {
        return new Table("resumen.csv", Fn.concat(List.of("seccion", "concepto"), s.columns()),
                s.sections().stream().flatMap(sec -> sec.rows().stream().map(r -> Fn.concat(
                        List.of(sec.title(), r.label()),
                        r.values().stream().map(v -> v == null ? "" : r.pct() ? pct(v) : Num.money(v)).toList()))).toList());
    }

    private static Table matrix(CategoryMatrix.Result m) {
        return new Table("categorias-" + m.year() + ".csv",
                Fn.concat(List.of("categoria", "grupo"),
                        IntStream.rangeClosed(1, 12).mapToObj("%02d"::formatted).toList(),
                        List.of("total", "media_mes")),
                m.rows().stream().map(r -> Fn.concat(
                        List.of(r.category(), r.group().code()),
                        r.months().stream().map(Num::money).toList(),
                        List.of(Num.money(r.total()), Num.money(r.monthlyAverage())))).toList());
    }

    private static Table fiscal(Fiscal.Result f) {
        return new Table("fiscal.csv",
                List.of("tipo", "fecha", "nombre", "isin", "titulos", "transmision_o_importe", "adquisicion", "ganancia", "retencion"),
                Fn.concat(
                        f.sales().stream().map(s -> List.of("venta", s.date().toString(), s.name(), s.isin(), Num.str(s.shares()),
                                Num.money(s.proceeds()), Num.money(s.costBasis()), Num.money(s.gain()), "")).toList(),
                        f.incomes().stream().map(i -> List.of(i.type().toLowerCase(Locale.ROOT), i.date().toString(), i.name(),
                                "", "", Num.money(i.amount()), "", "", Num.money(i.withholding()))).toList()));
    }

    private static Table validation(Validation.Result v) {
        return new Table("validacion.csv", List.of("tipo", "nombre", "valor", "estado", "detalle"), Fn.concat(
                v.checks().stream().map(c -> List.of("check", c.name(), c.value(), c.status().code(), c.detail())).toList(),
                v.byCategory().stream().map(c -> List.of("categoria", c.category(),
                        c.n() + " mov. / " + Num.money(c.total()) + " €", c.official() ? "OK" : "AVISO", c.group())).toList()));
    }
}
