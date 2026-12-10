package demo.springboot;

/** Holds a call on the stack long enough for a reload to happen mid-call. */
public class Slow {
    public String hold() throws InterruptedException {
        Thread.sleep(6000L);
        return "slow1";
    }
}
