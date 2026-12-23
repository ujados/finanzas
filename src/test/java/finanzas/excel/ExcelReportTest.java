package finanzas.excel;

import finanzas.compute.Report;
import finanzas.excel.Xlsx.Cell;
import finanzas.excel.Xlsx.Sheet;
import finanzas.io.DataStore;
import finanzas.model.Records.Position;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static finanzas.TestData.bd;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExcelReportTest {

    private static Report example() throws Exception { return Report.build(new DataStore(Path.of("ejemplo/data"))); }

    private static Report withPositions(Report r, List<Position> positions) {
        return new Report(r.ledger(), r.sim(), r.summary(), r.matrices(), r.fiscal(), r.validation(), r.snapshots(),
                positions, r.trTransactions(), r.forecasts());
    }

    private static Sheet sheet(Report r, String name) {
        return ExcelReport.sheets(r, LocalDateTime.of(2026, 4, 6, 12, 0)).stream()
                .filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    private static Object valueBeside(Sheet s, String label) {
        List<Cell> row = s.content().rows().stream()
                .filter(f -> !f.isEmpty() && f.getFirst() != null && label.equals(f.getFirst().value())).findFirst().orElseThrow();
        return row.get(1).value();
    }

    @Test
    void forecastsAreComparedWithTheLatestOne() throws Exception {
        Report r = example();
        Sheet s = sheet(r, "Previsiones");
        var y = r.forecasts().getFirst();
        assertEquals(3, y.main().size());
        // Columna 7 = ahorro. La primera fila de datos está tras título (3 filas), banda y cabecera.
        assertEquals(y.main().getFirst().savings(), s.content().cell(5, 7).value());
        List<Cell> deviation = s.content().rows().stream().filter(f -> !f.isEmpty() && f.getFirst() != null
                && "06/02/2026".equals(f.getFirst().value())).skip(1).findFirst().orElseThrow();
        assertEquals(y.main().getLast().savings().subtract(y.main().getFirst().savings()), deviation.get(7).value());
        assertEquals(5, s.charts().getFirst().categories().firstRow());
    }

    @Test
    void withoutForecastsThereIsNoSheet() throws Exception {
        Report r = example();
        Report without = new Report(r.ledger(), r.sim(), r.summary(), r.matrices(), r.fiscal(), r.validation(), r.snapshots(),
                r.positions(), r.trTransactions(), List.of());
        assertTrue(ExcelReport.sheets(without, LocalDateTime.now()).stream().noneMatch(s -> s.name().equals("Previsiones")));
    }

    @Test
    void breakdownUsesPositionsFromTheSnapshotDate() throws Exception {
        Sheet s = sheet(example(), "Patrimonio");
        assertEquals(bd("4600"), valueBeside(s, "Trade Republic · inversión"));
        assertEquals(bd("3000"), valueBeside(s, "Trade Republic · efectivo remunerado"));
    }

    @Test
    void breakdownStillAddsUpWhenPositionsAreFromAnotherDate() throws Exception {
        Report r = withPositions(example(), List.of(new Position(LocalDate.of(2026, 5, 1), "Trade Republic", "ETF", "XX1",
                "INVERSION", bd("9999"), null)));
        assertMoney("7600", (java.math.BigDecimal) valueBeside(sheet(r, "Patrimonio"), "Trade Republic (sin posiciones de esa fecha)"));
    }
}
