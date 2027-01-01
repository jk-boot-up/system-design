import java.io.*;

/** Correct, but looks at every start and every end: too slow for the large tests. */
public class Main {
    public static void main(String[] args) throws IOException {
        StreamTokenizer in = new StreamTokenizer(new BufferedInputStream(System.in));
        in.nextToken();
        int n = (int) in.nval;
        in.nextToken();
        long k = (long) in.nval;
        long[] wind = new long[n];
        for (int i = 0; i < n; i++) { in.nextToken(); wind[i] = (long) in.nval; }
        int best = 0;
        for (int from = 0; from < n; from++) {
            long low = wind[from], high = wind[from];
            for (int to = from; to < n; to++) {
                low = Math.min(low, wind[to]);
                high = Math.max(high, wind[to]);
                if (high - low > k) break;
                best = Math.max(best, to - from + 1);
            }
        }
        System.out.println(best);
    }
}
