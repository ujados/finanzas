package finanzas.compute;

import finanzas.compute.Forecasts.YearComparison;
import finanzas.io.DataStore;
import finanzas.model.Movement;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Snapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static finanzas.TestData.assertMoney;
import static finanzas.TestData.bd;
import static finanzas.TestData.categories;
import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForecastsTest {

    private static Forecast forecast(String date, String scenario, String savings) {
        return new Forecast(LocalDate.parse(date), 2026, scenario, 3, bd("24000.00"), bd("9000.00"), bd("0.00"), bd("6000.00"),
                bd("500.00"), bd("4000.00"), bd(savings), bd("10000.00"), bd("30000.00"), null, null, "Nota, con coma");
    }

    private static final Movement SALARY = mov("2026-06-28", "Santander", "Nomina", "2000", "Ingreso - Nómina");
    private static final Movement SHOPPING = mov("2026-07-01", "Santander", "Amazon", "-300", "Compras - Online");

    private static Ledger ledger(Movement... movements) { return new Ledger(List.of(movements), categories()); }

    @Test
    void forecastKeepsTheYearEndOfTheSimulationWithPositiveExpenses() {
        Ledger l = ledger(SALARY, SHOPPING, mov("2026-08-02", "Santander", "Bar", "-10", "Alimentación - Restauración"));
        List<Snapshot> snapshots = List.of(new Snapshot(LocalDate.of(2026, 8, 3), Map.of("Santander", bd("5000"))));
        Simulation.Result sim = Simulation.run(l, Simulation.detectPeriod(l, Map.of()), Map.of(), List.of(), snapshots);
        Forecast f = Forecasts.of(sim, LocalDate.of(2026, 8, 3));
        assertEquals(7, f.actualMonths());
        assertMoney("300", f.extraordinaryExpenses());
        assertMoney("5000", f.netWorth());
        assertMoney(sim.yearEnd().totalSavings().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), f.savings());
        assertTrue(f.isMain());
    }

    @Test
    void sameDayReplacesOnlyTheSameScenario() {
        List<Forecast> previous = List.of(forecast("2026-03-02", Forecast.MAIN, "100"), forecast("2026-03-02", "sin alquiler", "50"),
                forecast("2026-05-15", Forecast.MAIN, "200"));
        List<Forecast> updated = Forecasts.with(previous, forecast("2026-03-02", Forecast.MAIN, "999"));
        assertEquals(3, updated.size());
        assertMoney("999", updated.stream().filter(f -> f.isMain() && f.date().getMonthValue() == 3).findFirst().orElseThrow().savings());
        assertMoney("50", updated.stream().filter(f -> !f.isMain()).findFirst().orElseThrow().savings());
    }

    @Test
    void openYearIsComparedWithTheLatestForecast() {
        List<Forecast> all = List.of(forecast("2026-03-02", Forecast.MAIN, "100"), forecast("2026-03-02", "sin alquiler", "50"),
                forecast("2026-05-15", Forecast.MAIN, "200"));
        YearComparison y = Forecasts.compare(all, ledger(SALARY, SHOPPING), List.of()).getFirst();
        assertTrue(y.actual().isEmpty());
        assertEquals(Optional.of(all.getLast()), y.reference());
        assertEquals(List.of(all.getFirst()), y.compared());
        assertEquals(List.of(all.get(1)), y.alternatives());
    }

    @Test
    void closedYearIsComparedWithWhatReallyHappened() {
        Ledger l = ledger(SALARY, SHOPPING, mov("2027-01-02", "Santander", "Amazon", "-999", "Compras - Online"));
        List<Snapshot> snapshots = List.of(new Snapshot(LocalDate.of(2026, 12, 12), Map.of("A", bd("1"))),
                new Snapshot(LocalDate.of(2027, 1, 3), Map.of("A", bd("7000"))), new Snapshot(LocalDate.of(2027, 1, 20), Map.of("A", bd("2"))));
        YearComparison y = Forecasts.compare(List.of(forecast("2026-05-15", Forecast.MAIN, "200")), l, snapshots).getFirst();
        Forecast actual = y.actual().orElseThrow();
        assertMoney("2000", actual.income());
        assertMoney("300", actual.expenses());   // lo de enero de 2027 no cuenta
        assertMoney("1700", actual.savings());
        assertMoney("7000", actual.yearEndNetWorth());
        assertEquals(1, y.compared().size());
    }

    @Test
    void savingAndReadingKeepsTheSameFile(@TempDir Path dir) throws Exception {
        DataStore store = new DataStore(dir);
        assertEquals(List.of(), store.forecasts());
        List<Forecast> all = List.of(forecast("2026-03-02", Forecast.MAIN, "22500.00"), forecast("2026-03-02", "sin alquiler", "50.00"));
        store.saveForecasts(all);
        assertEquals(all, store.forecasts());
        String text = Files.readString(dir.resolve("forecasts.csv"));
        assertTrue(text.contains("2026-03-02,2026,principal,3,24000.00,9000.00,0.00,6000.00,500.00,4000.00,33000.00,10500.00,22500.00,0.6818,"), text);
        store.saveForecasts(store.forecasts());
        assertEquals(text, Files.readString(dir.resolve("forecasts.csv")));
    }
}
