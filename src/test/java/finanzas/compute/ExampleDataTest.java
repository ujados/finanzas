package finanzas.compute;

import finanzas.io.DataStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static finanzas.TestData.assertMoney;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba de extremo a extremo sobre los datos de ejemplo (persona ficticia, carpeta ejemplo/).
 * Ejecutar desde la raíz del repo.
 */
class ExampleDataTest {

    @Test
    void exampleProducesExpectedResults() throws Exception {
        Path root = Path.of("ejemplo");
        assertTrue(Files.exists(root.resolve("data/movements.csv")), "ejecuta los tests desde la raíz del repo");
        Report r = Report.build(new DataStore(root.resolve("data")));
        Simulation.Result s = r.sim();
        assertEquals(2026, s.year());
        assertEquals(3, s.actualMonths());              // imaginBank llega al 03/04 → ene-mar completos
        assertMoney("7200", s.actual().salary());
        assertMoney("-832.47", s.actual().recurringExpenses());
        assertMoney("-89.90", s.actual().extraordinaryExpenses());
        assertMoney("809.10", s.actual().propertyResult());
        assertMoney("7086.73", s.actual().totalSavings());
        assertMoney("28616.62", s.yearEnd().totalSavings());
        assertMoney("24164.46", s.currentNetWorth().total());
        assertMoney("45694.35", s.yearEndNetWorth());
        assertMoney("118", r.fiscal().gainForYear(2026));
        assertEquals(0L, r.validation().warningCount());
    }
}
