package finanzas.compute;

import finanzas.model.Records.TrTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FiscalTest {

    private static TrTransaction tx(String date, String type, String isin, String shares, String amount, String fee) {
        return new TrTransaction(LocalDate.parse(date), "TRADING", type, "FUND", isin, isin,
                new BigDecimal(shares), null, new BigDecimal(amount), fee == null ? null : new BigDecimal(fee), null, "");
    }

    @Test
    void fifoWithFeesAndPartialSales() {
        List<TrTransaction> t = List.of(
                tx("2026-01-01", "BUY", "A", "10", "-100", "-1"),   // lote 1: 10 títulos, coste 101
                tx("2026-02-01", "BUY", "A", "10", "-200", "-1"),   // lote 2: 10 títulos, coste 201
                tx("2026-03-01", "SELL", "A", "-15", "450", "-1")); // vende 10 del lote 1 + 5 del lote 2
        Fiscal.Result r = Fiscal.compute(t);
        assertEquals(1, r.sales().size());
        assertMoney("449", r.sales().get(0).proceeds());
        assertMoney("201.50", r.sales().get(0).costBasis()); // 101 + 201/2
        assertMoney("247.50", r.sales().get(0).gain());
        assertTrue(r.warnings().isEmpty());
    }

    @Test
    void cancelledPurchaseDoesNotCountTowardsCost() {
        List<TrTransaction> t = List.of(
                tx("2026-06-01", "BUY", "B", "5", "-50", null),
                tx("2026-06-25", "BUY", "B", "6", "-60", null),
                tx("2026-06-29", "BUY_CANCELLED", "B", "-6", "60", null),
                tx("2026-07-29", "SELL", "B", "-5", "55", null));
        Fiscal.Result r = Fiscal.compute(t);
        assertMoney("50", r.sales().get(0).costBasis());
        assertMoney("5", r.gainForYear(2026));
    }

    @Test
    void saleWithoutEnoughHistoryWarns() {
        Fiscal.Result r = Fiscal.compute(List.of(tx("2026-01-01", "SELL", "C", "-1", "10", null)));
        assertEquals(1, r.warnings().size());
    }
}
