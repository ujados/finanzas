package finanzas.compute;

import finanzas.model.Movement;
import finanzas.model.Records.PlanItem;
import finanzas.model.Records.Snapshot;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static finanzas.TestData.assertMoney;
import static finanzas.TestData.bd;
import static finanzas.TestData.categories;
import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SimulationTest {

    /** Dos meses completos (ene-feb) + un apunte en marzo que NO debe contar (mes en curso). */
    private Ledger ledger() {
        List<Movement> m = new ArrayList<>();
        for (String month : List.of("01", "02")) {
            m.add(mov("2026-" + month + "-28", "Santander", "Nomina", "2000", "Ingreso - Nómina"));
            m.add(mov("2026-" + month + "-05", "Santander", "Restaurante", "-300", "Alimentación - Restauración"));
            m.add(mov("2026-" + month + "-06", "Santander", "Bizum De Amigo", "50", "Reembolso - Bizum amigos"));
            m.add(mov("2026-" + month + "-01", "imaginBank", "PRES.1", "-500", "Vivienda - Hipoteca"));
            m.add(mov("2026-" + month + "-03", "imaginBank", "INMOGESTION", "900", "Ingreso - Alquiler"));
            m.add(mov("2026-" + month + "-10", "Santander", "A TR", "-1000", "Movimiento interno"));
            m.add(mov("2026-" + month + "-11", "Santander", "Intereses", "3", "Ingreso - Intereses"));
        }
        m.add(mov("2026-01-15", "Santander", "Amazon", "-120", "Compras - Online"));
        m.add(mov("2026-03-02", "Santander", "Restaurante", "-9999", "Alimentación - Restauración"));
        m.add(mov("2026-03-02", "imaginBank", "PRES.1", "-500", "Vivienda - Hipoteca"));
        return new Ledger(m, categories());
    }

    @Test
    void periodFollowsTheMostOutdatedAccount() {
        Simulation.Period p = Simulation.detectPeriod(ledger(), Map.of());
        assertEquals(2026, p.year());
        assertEquals(2, p.actualMonths());
        assertEquals(LocalDate.of(2026, 3, 1), p.to());
    }

    @Test
    void januaryCutoffAnalysesTheWholePreviousYear() {
        Ledger l = new Ledger(List.of(mov("2027-01-03", "Santander", "x", "-1", "Alimentación - Restauración")), categories());
        Simulation.Period p = Simulation.detectPeriod(l, Map.of());
        assertEquals(2026, p.year());
        assertEquals(12, p.actualMonths());
    }

    @Test
    void twoBlocksAndProjections() {
        Ledger l = ledger();
        Simulation.Period p = Simulation.detectPeriod(l, Map.of());
        Map<String, String> a = Map.of("alquiler_mensual", "900", "gastos_puntuales_siguiente", "1000");
        List<PlanItem> plan = List.of(new PlanItem("World", "MyInvestor", bd("500")));
        List<Snapshot> snaps = List.of(new Snapshot(LocalDate.of(2026, 3, 2),
                Map.of("Banco A", bd("10000"), "Banco B", bd("1000"), "Bróker", bd("5000"))));
        Simulation.Result r = Simulation.run(l, p, a, plan, snaps);

        // Real (ene-feb): gasto recurrente neto de reembolsos = 2 × (-300 + 50); internos e intereses fuera
        assertMoney("4000", r.actual().salary());
        assertMoney("-500", r.actual().recurringExpenses());
        assertMoney("-120", r.actual().extraordinaryExpenses());
        assertMoney("3380", r.actual().personalSavings());
        assertMoney("1800", r.actual().rent());
        assertMoney("-1000", r.actual().propertyCosts());
        assertMoney("4180", r.actual().totalSavings());
        // Cierre: medias × 12; extraordinario no se extrapola; alquiler = cobrado + 10 meses restantes
        assertMoney("24000", r.yearEnd().salary());
        assertMoney("-3000", r.yearEnd().recurringExpenses());
        assertMoney("-120", r.yearEnd().extraordinaryExpenses());
        assertMoney("10800", r.yearEnd().rent());
        assertMoney("-6000", r.yearEnd().propertyCosts());
        assertMoney("25680", r.yearEnd().totalSavings());
        // Año siguiente: puntuales del supuesto, 12 meses de alquiler
        assertMoney("-1000", r.nextYear().extraordinaryExpenses());
        assertMoney("10800", r.nextYear().rent());
        assertMoney("24800", r.nextYear().totalSavings());
        // Patrimonio: foto + ahorro pendiente del año + ahorro del siguiente
        assertMoney("37500", r.yearEndNetWorth());   // 16000 + (25680 - 4180)
        assertMoney("62300", r.nextYearEndNetWorth());
        // Inversión: 500/mes × 2 reales, × 12 por defecto
        assertMoney("1000", r.actual().invested());
        assertMoney("6000", r.yearEnd().invested());
        assertMoney("3180", r.actual().cashCushion());
    }

    @Test
    void manualAssumptionsOverrideAutomaticOnes() {
        Ledger l = ledger();
        Simulation.Period p = Simulation.detectPeriod(l, Map.of("meses_reales", "1"));
        assertEquals(1, p.actualMonths());
        Simulation.Result r = Simulation.run(l, p, Map.of("alquiler_mensual", "900", "meses_alquiler_restantes", "3"), List.of(), List.of());
        assertMoney("3600", r.yearEnd().rent()); // 900 cobrado en enero + 3 × 900
    }
}
