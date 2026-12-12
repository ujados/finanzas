package finanzas.ingest;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Resta de multiconjuntos: dos apuntes idénticos son dos apuntes, no un duplicado. */
final class Dedup {
    private Dedup() {}

    /** Los de {@code incoming} que no están en {@code existing}: por cada clave, se salta tantos como ya hubiera. */
    static <T> List<T> newItems(List<T> existing, List<T> incoming, Function<T, String> key) {
        Map<String, Long> alreadyPresent = existing.stream().collect(Collectors.groupingBy(key, Collectors.counting()));
        Map<String, List<Integer>> indices = IntStream.range(0, incoming.size()).boxed()
                .collect(Collectors.groupingBy(i -> key.apply(incoming.get(i))));
        return indices.entrySet().stream()
                .flatMap(e -> e.getValue().stream().skip(alreadyPresent.getOrDefault(e.getKey(), 0L)))
                .sorted()
                .map(incoming::get)
                .toList();
    }
}
