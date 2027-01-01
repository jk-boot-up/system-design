import java.io.*;

public class Main {
    public static void main(String[] args) throws IOException {
        StreamTokenizer in = new StreamTokenizer(new BufferedInputStream(System.in));
        in.nextToken();
        int n = (int) in.nval, lines = 0, last = 0;
        double top = Double.NEGATIVE_INFINITY;
        for (int day = 1; day <= n; day++) {
            in.nextToken();
            if (in.nval > top) {
                top = in.nval;
                lines++;
                last = day;
            }
        }
        System.out.println(lines + " " + last);
    }
}
