import java.util.function.Function;

/**
 * Two kilobytes that keep a compiler busy far beyond its limit, and do nothing at all when they run. To find the type of a lambda without declared parameter types, the compiler looks at its body
 * more than once, so the work grows with a power of the depth. And every "finally" block is written into the class file once for each way out, so nested ones double at every level.
 */
public class Main {
    static int n;
    static <T> T g(Function<Integer, T> f) { return f.apply(1); }

    public static void main(String[] args) {
        Integer deep = g(x1 -> g(x2 -> g(x3 -> g(x4 -> g(x5 -> g(x6 -> g(x7 -> g(x8 -> g(x9 -> g(x10 -> g(x11 -> g(x12 -> g(x13 -> g(x14 -> g(x15 -> g(x16 -> g(x17 -> g(x18 -> g(x19 -> g(x20 -> g(x21 -> g(x22 -> g(x23 -> g(x24 -> g(x25 -> g(x26 -> g(x27 -> g(x28 -> g(x29 -> g(x30 -> 1))))))))))))))))))))))))))))));
        try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { try { n++; } finally { n++; } } } } } } } } } } } } } } } } } } } } } } } } } } } }
    }
}
