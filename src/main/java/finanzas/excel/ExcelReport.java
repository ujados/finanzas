package finanzas.excel;

import finanzas.compute.CategoryMatrix;
import finanzas.compute.Fiscal;
import finanzas.compute.Forecasts.YearComparison;
import finanzas.compute.Report;
import finanzas.compute.Simulation;
import finanzas.compute.Simulation.Column;
import finanzas.compute.Summary;
import finanzas.compute.Validation;
import finanzas.excel.Xlsx.Cell;
import finanzas.excel.Xlsx.Chart;
import finanzas.excel.Xlsx.ChartType;
import finanzas.excel.Xlsx.Range;
import finanzas.excel.Xlsx.Series;
import finanzas.excel.Xlsx.Sheet;
import finanzas.excel.Xlsx.Style;
import finanzas.fn.Fn;
import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Group;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;
import finanzas.model.Records.TrTransaction;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static finanzas.excel.Block.stack;
import static finanzas.excel.Block.row;
import static finanzas.excel.Block.rows;
import static finanzas.excel.Block.gap;

/**
 * Pinta el {@link Report} como gastos_central.xlsx (vista de solo lectura; la verdad está en data/).
 * Cada hoja es una función pura de los datos a un {@link Sheet}, compuesto a base de {@link Block}.
 */
public final class ExcelReport {

    // ---- paleta y estilos (Arial; azul corporativo del Excel original) ----
    private static final String NAVY = "1F4E78", HEADER = "2E75B6", TOTAL = "E2EFDA", KEY = "FFF2CC", GREY = "808080", BAND = "F2F2F2";
    private static final String EUR = "#,##0.00 \"€\";[Red]-#,##0.00 \"€\"", EUR0 = "#,##0 \"€\"", PCT = "0.0%", SHARES = "0.000000";
    private static final Style BASE = Style.BASE;
    private static final Style TITLE = BASE.bold().size(14).color(NAVY);
    private static final Style NOTE = BASE.italic().size(9).color(GREY);
    private static final Style SECTION = BASE.bold().size(11).color("FFFFFF").fill(NAVY);
    private static final Style TH = BASE.bold().color("FFFFFF").fill(HEADER).border().align("center");
    private static final Style TD = BASE.border();
    private static final Style TD_EUR = TD.fmt(EUR);
    private static final Style TD_PCT = TD.fmt(PCT);
    private static final Style TOT = BASE.bold().fill(TOTAL).border();
    private static final Style TOT_EUR = TOT.fmt(EUR);
    private static final Style TOT_PCT = TOT.fmt(PCT);
    private static final Style KEY_EUR = BASE.bold().fill(KEY).border().fmt(EUR);
    private static final Style DASH = TD.align("center").color(GREY);

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DMY_HM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final List<String> MONTHS =
            List.of("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic");
    private static final List<String> COLORS =
            List.of("C00000", "ED7D31", "1F4E78", "00B050", "7030A0", "00B0F0", "FFC000", "808080");
    private static final int FIRST_DATA_ROW = 4; // primera fila de datos en las hojas con título, subtítulo, hueco y cabecera

    private ExcelReport() {}

    public static void write(Report r, Path out) throws IOException {
        Xlsx.save(out, sheets(r, LocalDateTime.now()));
    }

    static List<Sheet> sheets(Report r, LocalDateTime now) {
        return Fn.concat(
                List.of(readme(r, now), summary(r.summary()), simulation(r.sim())),
                r.forecasts().isEmpty() ? List.of() : List.of(forecasts(r.forecasts())),
                List.of(netWorth(r), charts(r)),
                r.matrices().reversed().stream().map(ExcelReport::categories).toList(),
                List.of(movements(r.ledger().movements())),
                r.brokers().stream().map(b -> brokerDetail(b, r.latestPositions(b))).toList(),
                List.of(fiscal(r.fiscal()), validation(r.validation()), trTransactions(r.trTransactions())));
    }

    // =================================================================== piezas comunes
    private static Cell c(Object value, Style style) { return new Cell(value, style); }

    private static Cell emptyCell(Style style) { return new Cell(null, style); }

    private static List<Cell> emptyCells(int n, Style style) { return Collections.nCopies(n, emptyCell(style)); }

    private static List<Cell> cells(List<?> values, Style style) {
        return values.stream().map(v -> c(v, style)).toList();
    }

    private static Block title(String title, String subtitle) {
        return stack(row(c(title, TITLE)), row(c(subtitle, NOTE)));
    }

    private static Block header(String... columns) { return header(List.of(columns)); }

    private static Block header(List<String> columns) { return row(cells(columns, TH)); }

    /** Título de sección con la banda de color a lo largo de {@code cols} columnas. */
    private static Block section(String title, int cols) {
        return row(Fn.concat(List.of(c(title, SECTION)), emptyCells(cols - 1, SECTION)));
    }

    private static Block kv(String k, Object v, String fmt) { return row(c(k, TD), c(v, TD.fmt(fmt))); }

    private static Cell blankIfZero(BigDecimal v, Style style) { return c(v.signum() == 0 ? null : v, style); }

    private static String dmy(LocalDate d) { return d.format(DMY); }

    // =================================================================== Léeme
    private static Sheet readme(Report r, LocalDateTime now) {
        List<String> cutoffs = Stream.of(
                r.ledger().lastDateByAccount().entrySet().stream().map(e -> e.getKey() + ": movimientos hasta el " + dmy(e.getValue())
                        + "  →  próxima descarga desde el " + dmy(e.getValue().plusDays(1))),
                r.lastSnapshot().stream().map(s -> "Última foto de patrimonio: " + dmy(s.date())),
                Stream.of("Periodo analizado en la Simulación: " + r.sim().year() + ", " + r.sim().actualMonths()
                                + " meses completos (corte de datos " + dmy(r.sim().dataCutoff()) + ").",
                        "Puedes descargar rangos solapados: al importar se descartan los movimientos ya registrados."))
                .flatMap(s -> s).toList();
        Block text = stack(
                title("Léeme — gastos_central.xlsx", "Generado por el proyecto 'finanzas' el " + now.format(DMY_HM)
                        + ". Este Excel es una VISTA: no lo edites, los cambios se pierden al regenerar."),
                paragraph("1 · De dónde salen los datos", List.of(
                        "La fuente de verdad son los CSV del repositorio (carpeta data/): movimientos bancarios, fotos de patrimonio, posiciones de los brókers, supuestos y plan de inversión.",
                        "Todos los cálculos (simulación, resumen, categorías, fiscal, validación) los hace el programa Java y también se guardan en computed/*.csv para ver en git cómo cambian.",
                        "Para corregir una categoría o un dato: edita el CSV (o vuelve a importar), y regenera el Excel.")),
                paragraph("2 · Fechas de corte", cutoffs),
                paragraph("3 · Actualización mensual (en el repo)", List.of(
                        "1) Descarga los exports de los bancos soportados (Santander .xls, imaginBank .xls, Trade Republic y MyInvestor CSV) y déjalos en raw/ de tu carpeta de datos.",
                        "2) ./fz ingest raw/*  → añade lo nuevo a data/movements.csv categorizado (reglas + histórico) y te enseña qué ha entrado.",
                        "3) Revisa los 'Sin categoría' (o cualquier categoría) editando data/movements.csv. Si un comercio se repite, añade una regla en reglas.csv (tu carpeta de datos).",
                        "4) Actualiza data/positions.csv con los valores de tus brókers del día y ejecuta ./fz snapshot <fecha>  (saldos de banco del ledger + suma de posiciones). También guarda la previsión de ese día en data/forecasts.csv.",
                        "5) ./fz  → recalcula computed/ y genera out/gastos_central.xlsx.  6) git commit  ·  7) sube el Excel a Drive.")),
                paragraph("4 · Cómo se calcula", List.of(
                        "Cada categoría pertenece a un grupo (data/categories.csv): NOMINA, ALQUILER, INGRESO_OTRO, INTERNO, SIN_IDENTIFICAR, PISO, EXTRAORDINARIO o GASTO.",
                        "Simulación en dos bloques: TÚ (nómina + gasto personal: GASTO recurrente + EXTRAORDINARIO) y PISO (alquiler + costes PISO). Base real: meses completos del año.",
                        "La inversión (traspasos a tus brókers) es 'Movimiento interno': no es gasto ni cambia el patrimonio. Proyección lineal y sin rentabilidad (conservadora).",
                        "El gasto va neto de reembolsos (bizums de amigos y devoluciones restan).")),
                paragraph("5 · Código de colores", List.of(
                        "Cabecera azul = tabla. Verde claro = total. Amarillo = cifra clave. Rojo = importe negativo. Gris cursiva = notas.")));
        return Sheet.of("Léeme", List.of(3.0, 110.0), Block.EMPTY.beside(text, 1));
    }

    private static Block paragraph(String title, List<String> lines) {
        return stack(gap(1), row(c(title, SECTION)), rows(lines, l -> List.of(c(l, BASE.wrap()))));
    }

    // =================================================================== Resumen
    private static Sheet summary(Summary.Result sum) {
        List<String> cols = sum.columns();
        Block content = stack(
                row(c("RESUMEN COMPARATIVO " + cols.getFirst() + " – " + cols.getLast().replace(" (proy.)", ""), TITLE)),
                gap(1),
                stack(sum.sections().stream().map(sec -> stack(
                        section(sec.title(), cols.size() + 1),
                        header(Fn.concat(List.of("Concepto"), cols)),
                        rows(sec.rows(), ExcelReport::summaryRow),
                        gap(1)))),
                row(c(sum.note(), NOTE)));
        return Sheet.of("Resumen", Fn.concat(List.of(52.0), Collections.nCopies(cols.size(), 15.0)), content).freeze(0, 1);
    }

    private static List<Cell> summaryRow(Summary.Row r) {
        Style text = r.bold() ? TOT : TD;
        return Fn.concat(List.of(c(r.label(), text)), r.values().stream()
                .map(v -> v == null ? c("–", r.bold() ? TOT.align("center") : DASH) : c(v, text.fmt(r.pct() ? PCT : EUR)))
                .toList());
    }

    // =================================================================== Simulación
    private static Sheet simulation(Simulation.Result sim) {
        String y = String.valueOf(sim.year()), y1 = String.valueOf(sim.year() + 1);
        Simulation.Assumptions assumed = sim.assumptions();
        Column actual = sim.actual(), yearEnd = sim.yearEnd(), nextYear = sim.nextYear();
        Optional<Snapshot> current = Optional.ofNullable(sim.currentNetWorth());

        Block assumptions = stack(
                row(c("Supuestos", SECTION)),
                kv("Meses reales computados", sim.actualMonths(), "0"),
                kv("Alquiler mensual (€)", assumed.monthlyRent(), EUR),
                kv("Meses con alquiler restantes en " + y, assumed.remainingRentMonths(), "0"),
                kv("Meses con alquiler en " + y1, assumed.nextYearRentMonths(), "0"),
                kv("Gastos puntuales previstos " + y1 + " (€)", assumed.nextYearOneOffExpenses(), EUR));

        Block table = stack(
                header("Concepto", "Real (" + sim.actualMonths() + " meses)", "Media/mes", "Cierre " + y, y1),
                band("TÚ · PERSONAL (nómina − tu gasto)"),
                line(sim, "Nómina", Column::salary, sim.averageSalary(), false),
                line(sim, "Gasto personal recurrente", Column::recurringExpenses, sim.averageRecurringExpenses(), false),
                line(sim, "Gasto personal extraordinario (IRPF, mobiliario, compras)", Column::extraordinaryExpenses, null, false),
                line(sim, "Total gasto personal", Column::personalExpenses, null, false),
                line(sim, "AHORRO PERSONAL", Column::personalSavings, null, true),
                band("PISO DE ALQUILER (alquiler − costes)"),
                line(sim, "Alquiler cobrado", Column::rent, null, false),
                line(sim, "Costes del piso (hipoteca+comunidad+seguro+suministros)", Column::propertyCosts, sim.averagePropertyCosts(), false),
                line(sim, "RESULTADO NETO DEL PISO", Column::propertyResult, null, true),
                band("TOTAL"),
                line(sim, "Ingresos totales", Column::income, null, false),
                line(sim, "AHORRO TOTAL (tú + piso)", Column::totalSavings, null, true),
                row(c("% Tasa de ahorro (sobre ingresos)", TD), c(actual.savingsRate(), TD_PCT), emptyCell(TD),
                        c(yearEnd.savingsRate(), TD_PCT), c(nextYear.savingsRate(), TD_PCT)));

        Block netWorth = stack(
                row(c("Patrimonio proyectado", SECTION)),
                kv("Patrimonio hoy (" + current.map(h -> dmy(h.date())).orElse("—") + ")",
                        current.map(Snapshot::total).orElse(BigDecimal.ZERO), EUR),
                kv("+ Ahorro pendiente " + y, yearEnd.totalSavings().subtract(actual.totalSavings()), EUR),
                row(c("→ Patrimonio fin " + y + " (proyectado)", TOT), c(sim.yearEndNetWorth(), KEY_EUR)),
                kv("+ Ahorro total " + y1, nextYear.totalSavings(), EUR),
                row(c("→ Patrimonio fin " + y1 + " (proyectado)", TOT), c(sim.nextYearEndNetWorth(), KEY_EUR)));

        Block savingsUse = stack(
                row(c("Concepto", TH), c("Real", TH), emptyCell(TH), c("Cierre " + y, TH), c(y1, TH)),
                line(sim, "Ahorro total generado", Column::totalSavings, null, false),
                line(sim, "− Aportado a inversión (plan " + String.format(Locale.forLanguageTag("es-ES"), "%,.0f €",
                        sim.monthlyInvestment()) + "/mes)",
                        c -> c.invested().negate(), null, false),
                line(sim, "→ Variación del colchón de efectivo", Column::cashCushion, null, true));

        Block plan = stack(
                header("Plan de inversión (€/mes)", "€/mes"),
                rows(sim.plan(), p -> List.of(c(p.asset() + " (" + p.broker() + ")", TD), c(p.monthlyEur(), TD_EUR))),
                row(c("TOTAL", TOT), c(sim.monthlyInvestment(), TOT_EUR)));

        Block notes = rows(List.of(
                "Base real: meses COMPLETOS del año (excluye el mes en curso para no mezclar meses parciales).",
                "El gasto personal va NETO de reembolsos y sin los costes del piso. Extraordinario = IRPF + mobiliario + compras online/moda/otros (no se extrapola).",
                "Alquiler: en el año en curso, lo cobrado + meses restantes ocupados; el año siguiente, los meses indicados.",
                "Si la variación del colchón sale NEGATIVA, inviertes más de lo que ahorras: estás desplegando efectivo acumulado.",
                "Invertir no cambia el patrimonio (mueve efectivo → activos). Proyección sin rentabilidad: orden de magnitud, no cifra exacta."),
                n -> List.of(c(n, NOTE)));

        return Sheet.of("Simulación", List.of(58.0, 16.0, 14.0, 16.0, 16.0, 3.0, 46.0, 14.0), stack(
                title("Simulación — cierre " + y + " y " + y1, "Extrapolación lineal de los " + sim.actualMonths()
                        + " meses completos con datos (corte " + dmy(sim.dataCutoff()) + "). Supuestos en data/assumptions.csv."),
                gap(1), assumptions,
                gap(1), table,
                gap(1), netWorth,
                gap(1), row(c("¿QUÉ HACES CON EL AHORRO? (inversión vs colchón)", SECTION)), savingsUse.beside(plan, 6),
                gap(1), notes));
    }

    private static Block band(String title) {
        return row(Fn.concat(List.of(c(title, BASE.bold().color(NAVY).fill(BAND).border())), emptyCells(4, BASE.fill(BAND).border())));
    }

    private static Block line(Simulation.Result sim, String label, Function<Column, BigDecimal> f, BigDecimal average, boolean total) {
        Style text = total ? TOT : TD, amount = text.fmt(EUR);
        return row(c(label, text), c(f.apply(sim.actual()), amount), c(average, average == null ? text : amount),
                c(f.apply(sim.yearEnd()), amount), c(f.apply(sim.nextYear()), amount));
    }

    // =================================================================== Previsiones
    private record ForecastField(String label, Style style, Function<Forecast, BigDecimal> value) {}

    private static final int FORECAST_COLUMNS = 14, INCOME_COL = 2, EXPENSES_COL = 6, SAVINGS_COL = 7;

    /** Lo que se puede comparar entre previsiones de un mismo año, en el orden de las columnas. */
    private static List<ForecastField> closingFields(int year) {
        return List.of(
                new ForecastField("Ingresos", TD_EUR, Forecast::income),
                new ForecastField("Gasto recurrente", TD_EUR, Forecast::recurringExpenses),
                new ForecastField("Gasto extraord.", TD_EUR, Forecast::extraordinaryExpenses),
                new ForecastField("Costes del piso", TD_EUR, Forecast::propertyCosts),
                new ForecastField("Total gastos", TD_EUR, Forecast::expenses),
                new ForecastField("Ahorro", TOT_EUR, Forecast::savings),
                new ForecastField("% Ahorro", TD_PCT, Forecast::savingsRate),
                new ForecastField("Patrim. fin " + year, TOT_EUR, Forecast::yearEndNetWorth));
    }

    private static List<ForecastField> contextFields(int year) {
        return List.of(
                new ForecastField("Patrim. ese día", TD_EUR, Forecast::netWorth),
                new ForecastField("Ahorro " + (year + 1), TD_EUR, Forecast::nextYearSavings),
                new ForecastField("Patrim. fin " + (year + 1), TD_EUR, Forecast::nextYearEndNetWorth));
    }

    private static Sheet forecasts(List<YearComparison> years) {
        Block title = stack(
                title("Previsiones · qué esperabas en cada fecha y en qué ha quedado",
                        "Se guarda una con cada ./fz snapshot (data/forecasts.csv). Los gastos van en positivo."),
                gap(1));
        Block content = stack(title, stack(years.stream().map(ExcelReport::yearForecasts)));
        Sheet sheet = Sheet.of("Previsiones", Fn.concat(List.of(26.0, 9.0), Collections.nCopies(FORECAST_COLUMNS - 3, 15.0), List.of(60.0)), content);

        YearComparison latest = years.getFirst();
        int n = latest.main().size(), firstRow = title.height() + 2; // banda de sección y cabecera
        if (n < 2) return sheet;
        return sheet.charts(List.of(new Chart(ChartType.LINE, "Cierre " + latest.year() + " previsto en cada fecha", range(0, firstRow, n), List.of(
                new Series("Ingresos", range(INCOME_COL, firstRow, n), "1F4E78"),
                new Series("Total gastos", range(EXPENSES_COL, firstRow, n), "C00000"),
                new Series("Ahorro", range(SAVINGS_COL, firstRow, n), "00B050")),
                0, content.height() + 1, 8, content.height() + 22, EUR0)));
    }

    private static Block yearForecasts(YearComparison y) {
        List<ForecastField> closing = closingFields(y.year()), all = Fn.concat(closing, contextFields(y.year()));
        List<String> columns = Fn.concat(List.of("Fecha", "Meses"), labels(all), List.of("Nota"));
        String reference = y.actual().isPresent() ? "el resultado real" : "la última previsión";
        return stack(
                section("Cierre " + y.year() + " previsto en cada fecha", FORECAST_COLUMNS),
                header(columns),
                rows(y.main(), f -> forecastRow(dmy(f.date()), f, all)),
                rows(y.actual().stream().toList(), f -> forecastRow("REAL " + y.year(), f, all)),
                gap(1),
                y.compared().isEmpty() ? Block.EMPTY : stack(
                        section("Desviación: " + reference + " menos lo que se preveía", closing.size() + 2),
                        header(Fn.concat(List.of("Prevista el", "Meses"), labels(closing))),
                        stack(y.reference().stream().map(ref -> rows(y.compared(), f -> deviationRow(ref, f, closing)))),
                        row(c("En gastos, positivo = has gastado más de lo previsto. En ingresos, ahorro y patrimonio, negativo = menos de lo previsto.", NOTE)),
                        row(c("Los extraordinarios no se proyectan: cada previsión solo incluye los que ya habían ocurrido.", NOTE)),
                        gap(1)),
                y.alternatives().isEmpty() ? Block.EMPTY : stack(
                        section("Otros escenarios que se calcularon (no se comparan)", FORECAST_COLUMNS),
                        header(columns),
                        rows(y.alternatives(), f -> forecastRow(dmy(f.date()) + " · " + f.scenario(), f, all)),
                        gap(1)));
    }

    private static List<String> labels(List<ForecastField> fields) { return fields.stream().map(ForecastField::label).toList(); }

    private static List<Cell> forecastRow(String label, Forecast f, List<ForecastField> fields) {
        return Fn.concat(List.of(c(label, TD), c(f.actualMonths(), TD.fmt("0"))),
                fields.stream().map(x -> c(x.value().apply(f), x.style())).toList(), List.of(c(f.note(), TD)));
    }

    private static List<Cell> deviationRow(Forecast reference, Forecast f, List<ForecastField> fields) {
        return Fn.concat(List.of(c(dmy(f.date()), TD), c(f.actualMonths(), TD.fmt("0"))),
                fields.stream().map(x -> c(difference(x.value().apply(reference), x.value().apply(f)), x.style())).toList());
    }

    private static BigDecimal difference(BigDecimal a, BigDecimal b) { return a == null || b == null ? null : a.subtract(b); }

    // =================================================================== Patrimonio
    private static Sheet netWorth(Report r) {
        List<Snapshot> snapshots = r.snapshots();
        List<String> accounts = Snapshot.accounts(snapshots);
        int totalCol = accounts.size() + 1, last = FIRST_DATA_ROW + snapshots.size() - 1;
        Block content = stack(
                title("Patrimonio neto · foto por cuenta", "Fotos puntuales de data/snapshots.csv. Añade una con ./fz snapshot <fecha>."),
                gap(1),
                header(Fn.concat(List.of("Fecha"), accounts, List.of("TOTAL"))),
                rows(snapshots, f -> Fn.concat(List.of(c(dmy(f.date()), TD)),
                        cells(accounts.stream().map(f::get).toList(), TD_EUR), List.of(c(f.total(), TOT_EUR)))),
                r.lastSnapshot().map(f -> lastSnapshotBreakdown(r, f, totalCol)).orElse(Block.EMPTY));
        Sheet sheet = Sheet.of("Patrimonio", Fn.concat(List.of(34.0), Collections.nCopies(totalCol, 16.0)), content);
        if (snapshots.isEmpty()) return sheet;

        List<Series> series = Fn.concat(
                IntStream.range(0, accounts.size()).mapToObj(i -> new Series(accounts.get(i), new Range(i + 1, FIRST_DATA_ROW, last),
                        COLORS.get(i % COLORS.size()))).toList(),
                List.of(new Series("TOTAL", new Range(totalCol, FIRST_DATA_ROW, last), "000000")));
        return sheet.charts(List.of(new Chart(ChartType.LINE, "Evolución del patrimonio neto", new Range(0, FIRST_DATA_ROW, last), series,
                totalCol + 2, 3, totalCol + 12, 24, EUR0)));
    }

    private static Block lastSnapshotBreakdown(Report r, Snapshot last, int totalCol) {
        List<Snapshot> snapshots = r.snapshots();
        BigDecimal change = snapshots.size() > 1 ? last.total().subtract(snapshots.get(snapshots.size() - 2).total()) : null;
        return stack(
                gap(1),
                row(c("Variación desde la foto anterior", TD)).beside(row(c(change, KEY_EUR)), totalCol),
                gap(1),
                section("Desglose de la última foto (" + dmy(last.date()) + ")", 2),
                header("Bloque", "Importe"),
                stack(last.balances().keySet().stream().map(account -> accountBreakdown(r, last, account))),
                row(c("TOTAL", TOT), c(last.total(), TOT_EUR)));
    }

    /** Separa inversión y efectivo solo si hay posiciones de la misma fecha que la foto: si no, el desglose no cuadraría. */
    private static Block accountBreakdown(Report r, Snapshot snapshot, String account) {
        List<Position> pos = r.positionsAt(account, snapshot.date());
        if (pos.isEmpty()) {
            return kv(account + (r.brokers().contains(account) ? " (sin posiciones de esa fecha)" : " (efectivo)"), snapshot.get(account), EUR);
        }
        return stack(
                kv(account + " · inversión", Num.sum(investments(pos), Position::value), EUR),
                kv(account + " · efectivo remunerado", cashTotal(pos), EUR));
    }

    private static List<Position> investments(List<Position> pos) { return pos.stream().filter(p -> !p.isCash()).toList(); }

    private static BigDecimal cashTotal(List<Position> pos) {
        return Num.sum(pos.stream().filter(Position::isCash).map(Position::value));
    }

    // =================================================================== Gráficos
    private static Sheet charts(Report r) {
        int y = r.sim().year();
        Block header = stack(
                title("MAYORES GASTOS " + y,
                        "Todo el año hasta la fecha (incluye el mes en curso). Excluye ingresos, movimientos internos y transferencias sin identificar."),
                gap(1),
                header("Categoría", "Total " + y + " (€)", "% del gasto"));
        List<Double> widths = List.of(36.0, 16.0, 12.0);
        return r.matrix(y).map(m -> charts(m, header, widths)).orElseGet(() -> Sheet.of("Gráficos", widths, header));
    }

    private static Sheet charts(CategoryMatrix.Result m, Block header, List<Double> widths) {
        int y = m.year();
        List<CategoryMatrix.Expense> top = CategoryMatrix.topExpenses(m, 9);
        BigDecimal total = Num.sum(top, CategoryMatrix.Expense::amount);
        Block topTable = stack(header,
                rows(top, g -> List.of(c(g.category(), TD), c(g.amount(), TD_EUR), c(Num.ratio(g.amount(), total), TD_PCT))),
                row(c("TOTAL", TOT), c(total, TOT_EUR), c(BigDecimal.ONE, TOT_PCT)));

        // Gasto mensual (neto, sin ingresos ni internos), hasta el último mes con movimiento
        List<BigDecimal> net = m.net(CategoryMatrix.NON_EXPENSE);
        int months = IntStream.rangeClosed(1, 12).filter(i -> net.get(i - 1).signum() != 0).max().orElse(0);
        Block byMonth = stack(topTable, gap(2), section("Gasto neto por mes " + y, 3), header("Mes", "Gasto (€)"));
        Block content = stack(byMonth,
                rows(IntStream.range(0, months).boxed().toList(), i -> List.of(c(MONTHS.get(i), TD), c(net.get(i).negate(), TD_EUR))));

        return Sheet.of("Gráficos", widths, content).charts(Stream.concat(
                Stream.of(new Chart(ChartType.BAR, "Mayores gastos " + y, range(0, header.height(), top.size()),
                        List.of(new Series("Total " + y, range(1, header.height(), top.size()), "2E75B6")), 4, 2, 13, 22, EUR0))
                        .filter(g -> !top.isEmpty()),
                Stream.of(new Chart(ChartType.LINE, "Gasto neto mensual " + y, range(0, byMonth.height(), months),
                        List.of(new Series("Gasto", range(1, byMonth.height(), months), "C00000")), 4, 24, 13, 42, EUR0))
                        .filter(g -> months > 0)).toList());
    }

    private static Range range(int col, int firstRow, int n) { return new Range(col, firstRow, firstRow + n - 1); }

    // =================================================================== Categorías
    private static Sheet categories(CategoryMatrix.Result m) {
        Block content = stack(
                title("IMPORTE POR CATEGORÍA Y MES — " + m.year(),
                        "Ingresos en positivo, gastos en negativo (netos de reembolsos). Ordenado: ingresos arriba, mayor gasto primero."),
                gap(1),
                header(Fn.concat(List.of("Categoría"), MONTHS, List.of("Total", "Media/mes"))),
                rows(m.rows(), r -> Fn.concat(
                        List.of(c(r.category(), TD)),
                        r.months().stream().map(v -> blankIfZero(v, TD_EUR)).toList(),
                        List.of(c(r.total(), TOT_EUR), c(r.monthlyAverage(), TD_EUR)))),
                netRow("Neto sin movimientos internos", m.net(Set.of(Group.INTERNAL))),
                netRow("Neto total (todo)", m.net(Set.of())));
        return Sheet.of("Categorías " + m.year(), Fn.concat(List.of(38.0), Collections.nCopies(14, 11.5)), content).freeze(4, 1);
    }

    private static Block netRow(String label, List<BigDecimal> months) {
        return row(Fn.concat(List.of(c(label, TOT)), months.stream().map(v -> blankIfZero(v, TOT_EUR)).toList(),
                List.of(c(Num.sum(months.stream()), TOT_EUR), emptyCell(TOT))));
    }

    // =================================================================== Movimientos
    private static Sheet movements(List<Movement> movs) {
        Style eur = BASE.fmt(EUR);
        return listing("Movimientos", List.of(12.0, 12.0, 70.0, 13.0, 13.0, 32.0),
                title("MOVIMIENTOS BANCARIOS — " + movs.size() + " apuntes (del más reciente al más antiguo)",
                        "Fuente: data/movements.csv. Para recategorizar, edita ese fichero y regenera."),
                List.of("Fecha", "Cuenta", "Concepto", "Importe", "Saldo", "Categoría"),
                rows(movs.reversed(), m -> List.of(c(m.date(), BASE), c(m.account(), BASE), c(m.description(), BASE), c(m.amount(), eur),
                        c(m.balance(), eur), c(m.category(), m.isUncategorized() ? BASE.fill(KEY) : BASE))));
    }

    /** Hoja de apuntes: cabecera fija y con autofiltro. */
    private static Sheet listing(String name, List<Double> widths, Block title, List<String> columns, Block entries) {
        Block heading = stack(title, header(columns));
        int firstRow = heading.height();
        return Sheet.of(name, widths, stack(heading, entries)).freeze(firstRow, 0)
                .autoFilter(firstRow - 1, 0, columns.size() - 1, Math.max(firstRow, firstRow + entries.height() - 1));
    }

    // =================================================================== Brókers
    private static Sheet brokerDetail(String broker, List<Position> pos) {
        BigDecimal invested = Num.sum(investments(pos), Position::value), cash = cashTotal(pos);
        Block content = stack(
                title(broker + " · posiciones", "Valores a " + (pos.isEmpty() ? "—" : dmy(pos.getFirst().date()))
                        + " (data/positions.csv). P/G solo donde hay coste registrado."),
                gap(1),
                header("Instrumento", "ISIN", "Valor (€)", "Coste (€)", "P/G (€)", "% P/G"),
                rows(investments(pos), p -> Fn.concat(
                        List.of(c(p.instrument(), TD), c(p.isin(), TD), c(p.value(), TD_EUR)), positionGain(p))),
                row(c("Subtotal inversión", TOT), null, c(invested, TOT_EUR)),
                row(c("Efectivo (cuenta remunerada)", TD), null, c(cash, TD_EUR)),
                row(c("TOTAL " + broker.toUpperCase(Locale.ROOT), TOT), null, c(invested.add(cash), KEY_EUR)));
        return Sheet.of("Detalle " + broker, List.of(50.0, 16.0, 15.0, 15.0, 14.0, 10.0), content);
    }

    private static List<Cell> positionGain(Position p) {
        if (Num.orZero(p.cost()).signum() == 0) return emptyCells(3, TD);
        BigDecimal pg = p.value().subtract(p.cost());
        return List.of(c(p.cost(), TD_EUR), c(pg, TD_EUR), c(Num.ratio(pg, p.cost()), TD_PCT));
    }

    // =================================================================== Fiscal
    private static Sheet fiscal(Fiscal.Result f) {
        List<Integer> years = f.sales().stream().map(v -> v.date().getYear()).distinct().sorted().toList();
        Block content = stack(
                title("Fiscal · Trade Republic (base del ahorro)",
                        "Ganancias por FIFO desde data/tr-transactions.csv. Coste con comisión de compra; venta neta de comisión. Orientativo: contrasta con el informe fiscal anual de TR."),
                gap(1),
                section("Ventas realizadas (ganancias/pérdidas patrimoniales)", 7),
                header("Fecha", "Instrumento", "ISIN", "Títulos", "Transmisión (€)", "Adquisición (€)", "Ganancia (€)"),
                rows(f.sales(), v -> List.of(c(v.date(), TD), c(v.name(), TD), c(v.isin(), TD), c(v.shares(), TD.fmt(SHARES)),
                        c(v.proceeds(), TD_EUR), c(v.costBasis(), TD_EUR), c(v.gain(), TD_EUR))),
                stack(years.stream().map(y -> row(null, c("Ganancia neta " + y, TOT), null, null, null, null, c(f.gainForYear(y), KEY_EUR)))),
                gap(1),
                section("Dividendos e intereses (según export de TR)", 7),
                header("Fecha", "Concepto", "Tipo", "", "Importe (€)", "Retención (€)"),
                rows(f.incomes(), i -> List.of(c(i.date(), TD), c(i.name(), TD), c(i.type(), TD), emptyCell(TD),
                        c(i.amount(), TD_EUR), c(i.withholding(), TD_EUR))),
                gap(1),
                rows(f.warnings(), a -> List.of(c("⚠ " + a, NOTE))),
                row(c("Las ventas de ETF siempre tributan (no hay régimen de traspasos para ETF). BTC: ganancias por FIFO al vender. Modelo 721 solo por encima de 50.000 € en cripto en el extranjero.", NOTE)));
        return Sheet.of("Fiscal", List.of(12.0, 48.0, 15.0, 13.0, 15.0, 15.0, 14.0), content);
    }

    // =================================================================== Validación
    private static Sheet validation(Validation.Result v) {
        Block content = stack(
                title("Validación", "Chivatos de salud del ledger y coherencia entre ficheros. " + v.warningCount() + " aviso(s)."),
                gap(1),
                header("Comprobación", "Valor", "Estado", "Detalle"),
                rows(v.checks(), k -> List.of(c(k.name(), TD), c(k.value(), TD),
                        c(k.status().code(), TD.bold().align("center").fill(k.status() == Validation.Status.OK ? TOTAL : KEY)), c(k.detail(), TD))),
                gap(2),
                v.uncategorized().isEmpty() ? Block.EMPTY : stack(
                        section("Movimientos en 'Sin categoría'", 4),
                        row(c("Fecha · Cuenta", TH), c("Importe", TH), emptyCell(TH), c("Concepto", TH)),
                        rows(v.uncategorized(), m -> List.of(c(dmy(m.date()) + " · " + m.account(), TD), c(m.amount(), TD_EUR), emptyCell(TD), c(m.description(), TD))),
                        gap(2)),
                section("Recuento por categoría (catálogo data/categories.csv)", 4),
                header("Categoría", "Grupo", "Nº mov.", "Total €"),
                rows(v.byCategory(), k -> {
                    Style st = k.official() ? TD : TD.fill(KEY);
                    return List.of(c(k.category(), st), c(k.group(), st), c(k.n(), st.fmt("0")), c(k.total(), st.fmt(EUR)));
                }));
        return Sheet.of("Validación", List.of(44.0, 30.0, 10.0, 90.0), content);
    }

    // =================================================================== Operaciones TR
    private static Sheet trTransactions(List<TrTransaction> txs) {
        Style eur = BASE.fmt(EUR);
        return listing("Operaciones TR", List.of(12.0, 22.0, 44.0, 15.0, 14.0, 12.0, 13.0, 10.0, 10.0),
                title("Operaciones Trade Republic", "data/tr-transactions.csv (export de TR + extractos). Fuente del cálculo fiscal."),
                List.of("Fecha", "Tipo", "Nombre", "ISIN", "Títulos", "Precio", "Importe", "Comisión", "Retención"),
                rows(txs.reversed(), t -> List.of(c(t.date(), BASE), c(t.type(), BASE), c(t.name(), BASE), c(t.isin(), BASE),
                        c(t.shares(), BASE.fmt(SHARES)), c(t.price(), eur), c(t.amount(), eur), c(t.fee(), eur), c(t.withholding(), eur))));
    }
}
