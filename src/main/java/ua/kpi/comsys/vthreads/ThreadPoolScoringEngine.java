package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.*;

public class ThreadPoolScoringEngine extends AbstractScoringEngine implements AutoCloseable {

    private final ExecutorService pool;

    public ThreadPoolScoringEngine() {
        this(100);
    }

    public ThreadPoolScoringEngine(int poolSize) {
        super();
        this.pool = createPool(poolSize);
    }

    public ThreadPoolScoringEngine(int poolSize, BureauClient bureauClient) {
        super(bureauClient);
        this.pool = createPool(poolSize);
    }

    private static ExecutorService createPool(int poolSize) {
        return new ThreadPoolExecutor(
                poolSize, poolSize, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("platform-pool-", 1).factory()
        );
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        validate(request);
        long start = System.nanoTime();

        List<Callable<RiskScore>> tasks = AGENCIES.stream()
                .<Callable<RiskScore>>map(agency -> () -> bureauClient.fetch(agency, request))
                .toList();

        try {
            List<Future<RiskScore>> futures = pool.invokeAll(tasks);
            try {
                List<RiskScore> scores = futures.stream().map(this::getScore).toList();
                return buildVerdict(request, scores, start);
            } catch (RuntimeException e) {
                futures.forEach(f -> f.cancel(true));
                throw e;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private RiskScore getScore(Future<RiskScore> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        } catch (ExecutionException e) {
            throw unwrap(e);
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}