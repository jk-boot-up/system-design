/** Starts threads that only wait, 500 at most, until the system says no. */
public class Main {
    public static void main(String[] args) {
        int started = 0;
        try {
            for (; started < 500; started++) {
                Thread t = new Thread(() -> { try { Thread.sleep(20_000); } catch (InterruptedException e) { } });
                t.setDaemon(true);
                t.start();
            }
            System.out.println("not refused");
        } catch (OutOfMemoryError refused) {
            System.out.println("refused after " + started);
        }
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
