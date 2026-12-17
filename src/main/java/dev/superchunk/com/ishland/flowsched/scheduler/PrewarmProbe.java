package dev.superchunk.com.ishland.flowsched.scheduler;

import java.util.ArrayList;
import java.util.Collections;

/** One fresh process per run. Read once after each drain. */
public final class PrewarmProbe {
    public static final String ARM = System.getProperty("sc.prewarm.arm", "");
    public static final boolean ON = ARM.equals("A") || ARM.equals("B");
    public static final int PRIORITY = ARM.equals("B") ? 49 : 99;
    private static long issued, conflicts, executions, readyNs;
    private static final ArrayList<Long> owner = new ArrayList<>();

    static synchronized void issued() { issued++; }
    static synchronized void conflict() { conflicts++; }
    static synchronized void executed(long ns) { executions++; readyNs += ns; }
    public static synchronized void owner(long ns) { owner.add(ns); }

    public static synchronized String drain() {
        Collections.sort(owner);
        int n = owner.size();
        String result = "prewarm arm=" + ARM + " issued=" + issued + " conflicts=" + conflicts
                + " executions=" + executions + " readyNs=" + readyNs + " ownerN=" + n
                + " ownerP95Ns=" + (n == 0 ? -1 : owner.get(n - 1 - n / 20));
        issued = conflicts = executions = readyNs = 0;
        owner.clear();
        return result;
    }
}
