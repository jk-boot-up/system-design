/** Takes memory in steps of 8 MB, one gigabyte at most. */
public class Main {
    public static void main(String[] args) {
        java.util.List<byte[]> kept = new java.util.ArrayList<>();
        for (int step = 0; step < 128; step++) kept.add(new byte[8 << 20]);
        System.out.println("got " + kept.size() * 8);
    }
}
