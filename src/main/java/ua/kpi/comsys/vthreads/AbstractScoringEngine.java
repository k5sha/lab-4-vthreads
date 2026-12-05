package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

public abstract class AbstractScoringEngine implements FinancialScoringEngine {

    @FunctionalInterface
    public interface BureauClient {
        RiskScore fetch(String agencyName, CreditRequest request);
    }

    protected static final List<String> AGENCIES = List.of(
            "Bureau CreditHistory",
            "BankInternalScoring",
            "BlacklistRegistry"
    );

    private static final BigDecimal MIN_AMOUNT = new BigDecimal("1000.00");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000.00");

    protected final BureauClient bureauClient;
    // Used for unit tests
    protected final boolean simulatedMode;

    protected AbstractScoringEngine() {
        this.bureauClient = AbstractScoringEngine::simulateBlockingCall;
        this.simulatedMode = true;
    }

    protected AbstractScoringEngine(BureauClient bureauClient) {
        this.bureauClient = bureauClient;
        this.simulatedMode = false;
    }

    protected static void validate(CreditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("CreditRequest must not be null");
        }
        if (request.taxId() == null || !request.taxId().matches("\\d{10}")) {
            throw new IllegalArgumentException("taxId must contain exactly 10 digits");
        }
        if (request.requestedAmount() == null
                || request.requestedAmount().compareTo(MIN_AMOUNT) < 0
                || request.requestedAmount().compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("requestedAmount must be in [1000.00, 1000000.00]");
        }
        if (request.termMonths() < 1 || request.termMonths() > 120) {
            throw new IllegalArgumentException("termMonths must be in [1, 120]");
        }
    }

    protected static ScoringVerdict buildVerdict(CreditRequest request, List<RiskScore> scores, long startNanos) {
        boolean blacklisted = scores.stream().anyMatch(RiskScore::isBlacklisted);
        int finalScore = blacklisted ? 0 : scores.stream().mapToInt(RiskScore::score).sum() / scores.size();
        boolean approved = !blacklisted && finalScore >= 650;
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        return new ScoringVerdict("TRACE-FIN-" + UUID.randomUUID(), request, finalScore, approved, elapsedMs);
    }

    protected static RiskScore generateRandomScore(String agencyName) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        return new RiskScore(agencyName, rnd.nextInt(300, 851), rnd.nextDouble() < 0.05);
    }

    private static RiskScore simulateBlockingCall(String agencyName, CreditRequest request) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(300, 701));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("request interrupted", e);
        }
        return generateRandomScore(agencyName);
    }

    // To get real exception
    protected static RuntimeException unwrap(Throwable throwable) {
        Throwable cause = throwable.getCause() != null ? throwable.getCause() : throwable;
        return (cause instanceof RuntimeException re) ? re : new RuntimeException("I/O error", cause);
    }
}