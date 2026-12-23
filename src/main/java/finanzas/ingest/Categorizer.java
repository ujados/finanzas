package finanzas.ingest;

import finanzas.fn.Fn;
import finanzas.fn.Fn.Step;
import finanzas.io.Csv;
import finanzas.model.Movement;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Categoriza movimientos nuevos por capas:
 * <ol>
 *   <li>reglas fase "antes": casos seguros que siempre ganan;</li>
 *   <li>memoria del histórico: la última categoría usada para el mismo comercio (concepto normalizado);</li>
 *   <li>reglas fase "despues": patrones genéricos;</li>
 *   <li>reglas fase "ultimo": último recurso.</li>
 * </ol>
 * Las reglas personales ({@code <datos>/reglas.csv}) van delante de las genéricas incluidas en el programa
 * ({@code reglas-genericas.csv}). Si nada encaja → "Sin categoría".
 * Es inmutable: {@link #learn} devuelve otro categorizador.
 */
public final class Categorizer {

    public enum Source {
        RULE("REGLA", "regla"), HISTORY("HISTORICO", "histórico"), GENERIC_RULE("REGLA_GENERICA", "regla genérica"),
        NONE("NINGUNA", "⚠ REVISAR");

        private final String code, label;

        Source(String code, String label) {
            this.code = code;
            this.label = label;
        }

        /** Texto con el que se explica de dónde sale la categoría de un movimiento nuevo. */
        public String label() { return label; }

        /** Texto con el que sale en la auditoría. */
        public String code() { return code; }
    }

    enum Phase {
        BEFORE, AFTER, LAST;

        static Phase of(String s) {
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "despues" -> AFTER;
                case "ultimo" -> LAST;
                default -> BEFORE;
            };
        }
    }

    public record Result(String category, Source source, String detail) {}

    /** Un movimiento y lo que el categorizador propone para él. */
    public record Classified(Movement movement, Result result) {
        public Movement categorized() { return movement.withCategory(result.category()); }
    }

    record Rule(Phase phase, Predicate<String> condition, String category, String raw) {}

    private static final Pattern CARD_SUFFIX = Pattern.compile(", tarj"), ACCENTS = Pattern.compile("\\p{M}"),
            NON_MERCHANT = Pattern.compile("[^a-z*&]+");

    private final List<Rule> rules;
    private final Map<String, String> memory;

    public Categorizer(List<Rule> rules, List<Movement> history) {
        this(rules, history.stream().filter(Categorizer::isTeachable)
                .collect(Collectors.toMap(Categorizer::memoryKey, Movement::category, (older, newer) -> newer)));
    }

    private Categorizer(List<Rule> rules, Map<String, String> memory) {
        this.rules = List.copyOf(rules);
        this.memory = Map.copyOf(memory);
    }

    /** Reglas personales (si existe el fichero) + reglas genéricas empaquetadas en el programa. */
    public static Categorizer load(Path personalRules, List<Movement> history) throws IOException {
        String personal = Files.exists(personalRules) ? Files.readString(personalRules, StandardCharsets.UTF_8) : "";
        return new Categorizer(Stream.of(personal, genericRules()).flatMap(t -> parseRules(t).stream()).toList(), history);
    }

    private static String genericRules() throws IOException {
        try (var in = Categorizer.class.getResourceAsStream("/reglas-genericas.csv")) {
            if (in == null) throw new IOException("Falta reglas-genericas.csv en el classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static List<Rule> parseRules(String text) {
        String withoutComments = text.lines().filter(l -> !l.stripLeading().startsWith("#")).collect(Collectors.joining("\n"));
        return Csv.readWithHeader(withoutComments, ',').stream()
                .filter(m -> !m.getOrDefault("patron", "").isBlank())
                .map(m -> rule(Phase.of(m.getOrDefault("fase", "")), m.get("patron"), m.get("categoria").trim()))
                .toList();
    }

    private static Rule rule(Phase phase, String pattern, String category) {
        Predicate<String> condition = Arrays.stream(pattern.toLowerCase(Locale.ROOT).split(" & "))
                .filter(t -> !t.isBlank()).map(Categorizer::term).reduce(c -> true, Predicate::and);
        return new Rule(phase, condition, category, pattern);
    }

    /** {@code texto} contiene · {@code ^texto} empieza por · {@code !texto} no contiene. */
    private static Predicate<String> term(String t) {
        String rest = t.substring(1);
        return switch (t.charAt(0)) {
            case '!' -> c -> !c.contains(rest);
            case '^' -> c -> c.startsWith(rest);
            default -> c -> c.contains(t);
        };
    }

    /** Clave de comercio: minúsculas, sin acentos, sin dígitos ni sufijos de tarjeta, espacios colapsados. */
    public static String merchantKey(String description) {
        String withoutCard = CARD_SUFFIX.split(description.toLowerCase(Locale.ROOT), 2)[0];
        String withoutAccents = ACCENTS.matcher(Normalizer.normalize(withoutCard, Normalizer.Form.NFD)).replaceAll("");
        return NON_MERCHANT.matcher(withoutAccents).replaceAll(" ").trim();
    }

    private static String memoryKey(Movement m) { return m.account() + "|" + merchantKey(m.description()); }

    private static boolean isTeachable(Movement m) {
        return m.category() != null && !m.category().isBlank() && !m.isUncategorized()
                && merchantKey(m.description()).length() >= 4;
    }

    /** Aprende del histórico (la más reciente gana: así respeta tus correcciones manuales). */
    public Categorizer learn(Movement m) {
        if (!isTeachable(m) || m.category().equals(memory.get(memoryKey(m)))) return this;
        return new Categorizer(rules, Fn.with(memory, memoryKey(m), m.category()));
    }

    /**
     * Categoriza en orden, aprendiendo de cada movimiento antes de pasar al siguiente.
     *
     * @param lesson qué se aprende de cada uno: lo propuesto ({@link #classify(List)}) o la categoría real (auditoría)
     */
    public List<Classified> classify(List<Movement> movs, BiFunction<Movement, Result, Movement> lesson) {
        return Fn.mapWithState(movs, this, (cat, m) -> {
            Result r = cat.categorize(m);
            return new Step<>(cat.learn(lesson.apply(m, r)), new Classified(m, r));
        });
    }

    public List<Classified> classify(List<Movement> movs) {
        return classify(movs, (m, r) -> m.withCategory(r.category()));
    }

    public Result categorize(Movement m) {
        String c = m.description().toLowerCase(Locale.ROOT);
        return byRule(Phase.BEFORE, Source.RULE, c)
                .or(() -> Optional.ofNullable(memory.get(memoryKey(m)))
                        .map(cat -> new Result(cat, Source.HISTORY, merchantKey(m.description()))))
                .or(() -> byRule(Phase.AFTER, Source.GENERIC_RULE, c))
                .or(() -> byRule(Phase.LAST, Source.GENERIC_RULE, c))
                .orElseGet(() -> new Result(Movement.UNCATEGORIZED, Source.NONE, ""));
    }

    private Optional<Result> byRule(Phase phase, Source source, String description) {
        return rules.stream().filter(r -> r.phase() == phase && r.condition().test(description)).findFirst()
                .map(r -> new Result(r.category(), source, r.raw()));
    }
}
