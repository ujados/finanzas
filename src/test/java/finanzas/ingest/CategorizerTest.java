package finanzas.ingest;

import finanzas.model.Movement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static finanzas.TestData.mov;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CategorizerTest {

    private static final String RULES = """
            fase,patron,categoria
            # comentario ignorado
            antes,inmogestion,Ingreso - Alquiler
            antes,transferencia & lucia ejemplo & !acme,Movimiento interno
            antes,^pres.,Vivienda - Hipoteca
            antes,bizum de,Reembolso - Bizum amigos
            despues,uber,Transporte - Taxi/VTC
            despues,paypal *,Compras - Online
            """;

    private Categorizer cat(List<Movement> history) {
        return new Categorizer(Categorizer.parseRules(RULES), history);
    }

    @Test
    void rulesWithAndNotAndStartsWith() {
        Categorizer c = cat(List.of());
        assertEquals("Movimiento interno", c.categorize(mov("2026-09-01", "Santander", "Transferencia A Favor De Lucia Ejemplo Pru", "-700", null)).category());
        assertEquals("Sin categoría", c.categorize(mov("2026-09-01", "Santander", "Transferencia De Acme Software Lucia Ejemplo", "2600", null)).category());
        assertEquals("Vivienda - Hipoteca", c.categorize(mov("2026-09-01", "imaginBank", "PRES.00000000001", "-450.00", null)).category());
        assertEquals("Sin categoría", c.categorize(mov("2026-09-01", "imaginBank", "REPRES.00000000001", "-1", null)).category());
    }

    @Test
    void historyBeatsGenericRulesButNotSafeOnes() {
        List<Movement> hist = List.of(
                mov("2025-01-30", "Santander", "Compra Paypal *uber Bv, 1234567890, Tarjeta ****1111", "-4.99", "Transporte - Taxi/VTC"),
                mov("2025-03-01", "imaginBank", "INMOGESTION SL | Alquiler 1", "850", "Otra cosa"));
        Categorizer c = cat(hist);
        Categorizer.Result r = c.categorize(mov("2026-08-31", "Santander", "Compra Paypal *uber Bv, 1234567890, Tarjeta ****1111", "-4.99", null));
        assertEquals("Transporte - Taxi/VTC", r.category());
        assertEquals(Categorizer.Source.HISTORY, r.source());
        // La regla "antes" de inmogestion gana aunque el histórico diga otra cosa
        assertEquals("Ingreso - Alquiler", c.categorize(mov("2026-09-02", "imaginBank", "INMOGESTION SL | Alquiler 2", "850", null)).category());
    }

    @Test
    void mostRecentCategoryWinsAndUncategorizedIsNotLearned() {
        Categorizer c = cat(List.of(
                mov("2026-01-01", "Santander", "Pago Movil En Bar La Esquina, Madrid Es, Tarj. :*000000", "-10", "Alimentación - Restauración"),
                mov("2026-05-01", "Santander", "Pago Movil En Bar La Esquina, Madrid Es, Tarj. :*000000", "-12", "Ocio - Otros"),
                mov("2026-06-01", "Santander", "Pago Movil En Bar La Esquina, Madrid Es, Tarj. :*000000", "-12", "Sin categoría")));
        assertEquals("Ocio - Otros", c.categorize(mov("2026-08-03", "Santander", "Pago Movil En Bar La Esquina, Madrid Es, Tarj. :*111111", "-30.5", null)).category());
    }

    @Test
    void merchantKeyIgnoresDatesCardsAndAccents() {
        assertEquals(Categorizer.merchantKey("Compra Bizum Amazon 05/03/2026"), Categorizer.merchantKey("Compra Bizum Amazon 22/02/2026"));
        assertEquals("pago movil en la lena de prueba madrid es", Categorizer.merchantKey("Pago Movil En La Leña De Prueba, Madrid Es, Tarj. :*000000"));
    }

    @Test
    void nothingMatches() {
        Categorizer.Result r = cat(List.of()).categorize(mov("2026-08-14", "Santander", "Pago Movil En Comercio Raro, Pueblo Es", "-25", null));
        assertEquals("Sin categoría", r.category());
        assertEquals(Categorizer.Source.NONE, r.source());
    }

    @Test
    void pinterestIsNotInterest() throws Exception {
        Categorizer c = Categorizer.load(Path.of("no-existe.csv"), List.of());
        assertEquals("Ingreso - Intereses", c.categorize(mov("2026-08-14", "Santander", "Interest payment", "3", null)).category());
        assertEquals("Sin categoría", c.categorize(mov("2026-08-14", "Santander", "Compra Pinterest Ads", "-15", null)).category());
    }

    @Test
    void learningKeepsTheOriginalIntactAndClassifyLearnsAsItGoes() {
        Categorizer c = cat(List.of());
        Movement bar = mov("2026-08-14", "Santander", "Bar Sin Regla", "-5", "Ocio - Otros");
        assertEquals("Ocio - Otros", c.learn(bar).categorize(bar).category());
        assertEquals("Sin categoría", c.categorize(bar).category());
        // Con la categoría real como lección (auditoría), el segundo ya se acierta
        assertEquals(List.of("Sin categoría", "Ocio - Otros"), c.classify(List.of(bar, bar), (m, proposed) -> m).stream()
                .map(x -> x.result().category()).toList());
    }
}
