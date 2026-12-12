package finanzas.fn;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collector;
import java.util.stream.Collectors;

/** Las pocas piezas que le faltan a {@code java.util.stream} para escribir el resto del proyecto sin estado mutable. */
public final class Fn {
    private Fn() {}

    /** Resultado de un paso: el estado que recibe el siguiente elemento y la salida de este. */
    public record Step<S, B>(S state, B output) {}

    /**
     * Un {@code map} en orden en el que cada elemento ve el estado que dejó el anterior (mapAccumL).
     * La única mutación es local a este método.
     */
    public static <S, A, B> List<B> mapWithState(List<A> xs, S initial, BiFunction<S, A, Step<S, B>> f) {
        List<B> outputs = new ArrayList<>(xs.size());
        S state = initial;
        for (A x : xs) {
            Step<S, B> step = f.apply(state, x);
            state = step.state();
            outputs.add(step.output());
        }
        return List.copyOf(outputs);
    }

    @SafeVarargs
    public static <T> List<T> concat(List<? extends T>... lists) {
        return Arrays.stream(lists).<T>flatMap(List::stream).toList();
    }

    /** Copia del mapa con una entrada más (o cambiada). */
    public static <K, V> Map<K, V> with(Map<K, V> m, K k, V v) {
        Map<K, V> copy = new HashMap<>(m);
        copy.put(k, v);
        return Map.copyOf(copy);
    }

    /** Como {@code Collectors.toMap}, pero conserva el orden de llegada; si una clave se repite, vale la última. */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toOrderedMap(
            Function<? super T, ? extends K> key, Function<? super T, ? extends V> value) {
        return Collectors.toMap(key, value, (a, b) -> b, LinkedHashMap::new);
    }

    @FunctionalInterface
    public interface IOFunction<A, B> {
        B apply(A a) throws IOException;
    }

    /** Permite usar una función de E/S dentro de un stream. */
    public static <A, B> Function<A, B> io(IOFunction<A, B> f) {
        return a -> {
            try {
                return f.apply(a);
            } catch (IOException e) {
                throw new UncheckedIOException(e.getMessage(), e);
            }
        };
    }
}
