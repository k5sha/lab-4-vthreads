package ua.kpi.comsys.vthreads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

public class PerformanceBenchmarkMain {

    private static final int WARMUP_COUNT = 1_000;
    private static final int BENCHMARK_COUNT = 10_000;
    private static final int POOL_SIZE = 100;

    public static void main(String[] args) throws Exception {
        List<CreditRequest> warmup = generateRequests(WARMUP_COUNT);
        List<CreditRequest> requests = generateRequests(BENCHMARK_COUNT);

        System.out.printf("Benchmarking %,d requests (warm-up: %,d)...%n%n", BENCHMARK_COUNT, WARMUP_COUNT);
        System.out.printf("%-24s | %9s | %11s | %7s | %7s | %7s | %12s | %9s%n",
                "Implementation", "Time (ms)", "Throughput", "p50", "p95", "p99", "Peak Threads", "Heap (MB)");
        System.out.println("-".repeat(102));

        runAndPrint("Virtual Threads", new VirtualThreadScoringEngine(), warmup, requests);
        runAndPrint("CompletableFuture", new CompletableFutureScoringEngine(), warmup, requests);
        try (var poolEngine = new ThreadPoolScoringEngine(POOL_SIZE)) {
            runAndPrint("ThreadPool (" + POOL_SIZE + ")", poolEngine, warmup, requests);
        }
    }

    private static void runAndPrint(
            String name,
            FinancialScoringEngine engine,
            List<CreditRequest> warmup,
            List<CreditRequest> requests
    ) throws Exception {
        executeBatch(engine, warmup);
        System.gc();
        Thread.sleep(200);

        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        threadBean.resetPeakThreadCount();

        long startNanos = System.nanoTime();
        long[] latencies = executeBatch(engine, requests);
        long totalMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        int peakThreads = threadBean.getPeakThreadCount();
        long heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);

        Arrays.sort(latencies);
        double throughput = (requests.size() * 1000.0) / Math.max(1, totalMs);

        System.out.printf("%-24s | %9d | %9.1f/s | %5dms | %5dms | %5dms | %12d | %7dMB%n",
                name, totalMs, throughput,
                percentile(latencies, 50), percentile(latencies, 95), percentile(latencies, 99),
                peakThreads, heapMb);
    }

    private static long[] executeBatch(FinancialScoringEngine engine, List<CreditRequest> requests) throws Exception {
        long[] latencies = new long[requests.size()];
        try (var clientPool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Long>> futures = new ArrayList<>(requests.size());
            for (CreditRequest req : requests) {
                futures.add(clientPool.submit(() -> {
                    long t0 = System.nanoTime();
                    engine.evaluateRequest(req);
                    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                }));
            }
            for (int i = 0; i < futures.size(); i++) {
                latencies[i] = futures.get(i).get();
            }
        }
        return latencies;
    }

    private static long percentile(long[] sorted, int p) {
        int idx = Math.max(0, Math.min((int) Math.ceil((p / 100.0) * sorted.length) - 1, sorted.length - 1));
        return sorted[idx];
    }

    private static List<CreditRequest> generateRequests(int count) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        List<CreditRequest> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String taxId = String.format("%010d", rnd.nextLong(1_000_000_000L, 9_999_999_999L));
            BigDecimal amount = BigDecimal.valueOf(rnd.nextInt(1_000, 1_000_001));
            list.add(new CreditRequest(taxId, amount, rnd.nextInt(1, 121)));
        }
        return list;
    }
}