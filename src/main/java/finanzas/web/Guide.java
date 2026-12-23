package finanzas.web;

import finanzas.compute.Ledger;
import finanzas.model.Movement;

import java.time.LocalDate;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** La rutina de cada mes y por dónde vas, deducido de los datos: no hay nada que marcar a mano. */
record Guide(LocalDate nextVisit, List<Step> steps) {

    /** {@code section}: la de la página donde se hace. {@code status}: por qué está hecho o qué falta. */
    record Step(String section, String title, boolean done, String status) {}

    static Guide of(LocalDate today, Ledger ledger, Optional<LocalDate> lastSnapshot, boolean excelUpToDate) {
        LocalDate monthStart = today.withDayOfMonth(1);
        return new Guide(monthStart.plusMonths(1), List.of(
                statements(monthStart, ledger), categories(ledger), snapshot(monthStart, lastSnapshot), excel(excelUpToDate)));
    }

    /** Un mes solo cuenta como completo cuando todas las cuentas tienen algún movimiento del siguiente. */
    private static Step statements(LocalDate monthStart, Ledger ledger) {
        Map<String, LocalDate> lastDates = ledger.lastDateByAccount();
        String behind = lastDates.entrySet().stream().filter(e -> e.getValue().isBefore(monthStart)).map(Map.Entry::getKey)
                .collect(Collectors.joining(", "));
        String month = name(monthStart.getMonth());
        boolean done = !lastDates.isEmpty() && behind.isEmpty();
        return new Step("importar", "Importa los extractos", done,
                done ? "Todos tus bancos tienen ya movimientos de " + month + "."
                        : lastDates.isEmpty() ? "Todavía no hay ningún movimiento."
                        : "Sin movimientos de " + month + ": " + behind + ".");
    }

    private static Step categories(Ledger ledger) {
        long pending = ledger.movements().stream().filter(Movement::isUncategorized).count();
        return new Step("movimientos", "Revisa las categorías", pending == 0,
                pending == 0 ? "Todos los movimientos tienen categoría." : pending == 1 ? "Hay 1 movimiento sin categoría."
                        : "Hay " + pending + " movimientos sin categoría.");
    }

    private static Step snapshot(LocalDate monthStart, Optional<LocalDate> last) {
        boolean done = last.filter(d -> !d.isBefore(monthStart)).isPresent();
        String pending = monthStart.getMonth() == Month.JANUARY
                ? "Hazla cuanto antes: la primera de enero es el patrimonio con el que se cierra " + (monthStart.getYear() - 1) + "."
                : "Falta la foto de " + name(monthStart.getMonth()) + ".";
        return new Step("patrimonio", "Guarda la foto de tu patrimonio", done, done ? "La foto de este mes ya está guardada." : pending);
    }

    private static Step excel(boolean upToDate) {
        return new Step("excel", "Genera el Excel", upToDate,
                upToDate ? "Está al día." : "Tus datos han cambiado desde el último Excel, o todavía no hay ninguno.");
    }

    private static String name(Month m) { return m.getDisplayName(TextStyle.FULL, Locale.of("es")); }
}
