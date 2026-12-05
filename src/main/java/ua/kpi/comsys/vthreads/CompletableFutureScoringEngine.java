package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.*;

public class CompletableFutureScoringEngine extends AbstractScoringEngine {

    public CompletableFutureScoringEngine() {
        super();
    }

    public CompletableFutureScoringEngine(BureauClient bureauClient) {
        super(bureauClient);
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        validate(request);
        long start = System.nanoTime();

        List<CompletableFuture<RiskScore>> futures = AGENCIES.stream()
                .map(agency -> queryAsync(agency, request))
                .toList();

        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            List<RiskScore> scores = futures.stream().map(CompletableFuture::join).toList();
            return buildVerdict(request, scores, start);
        } catch (CompletionException e) {
            futures.forEach(f -> f.cancel(true));
            throw unwrap(e);
        }
    }

    private CompletableFuture<RiskScore> queryAsync(String agency, CreditRequest request) {
        if (simulatedMode) {
            int delay = ThreadLocalRandom.current().nextInt(300, 701);
            Executor delayed = CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS);
            return CompletableFuture.supplyAsync(() -> generateRandomScore(agency), delayed);
        }
        return CompletableFuture.supplyAsync(() -> bureauClient.fetch(agency, request));
    }
}