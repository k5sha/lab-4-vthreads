package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.*;

public class VirtualThreadScoringEngine extends AbstractScoringEngine {

    public VirtualThreadScoringEngine() {
        super();
    }

    public VirtualThreadScoringEngine(BureauClient bureauClient) {
        super(bureauClient);
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        validate(request);
        long start = System.nanoTime();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<RiskScore>> futures = AGENCIES.stream()
                    .map(agency -> executor.submit(() -> bureauClient.fetch(agency, request)))
                    .toList();
            try {
                List<RiskScore> scores = futures.stream().map(this::getScore).toList();
                return buildVerdict(request, scores, start);
            } catch (RuntimeException e) {
                futures.forEach(f -> f.cancel(true));
                throw e;
            }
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
}