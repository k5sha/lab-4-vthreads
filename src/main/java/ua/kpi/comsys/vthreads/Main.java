package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;
import java.util.List;

// For local testing
public class Main {
    public static void main(String[] args) throws Exception {
        CreditRequest valid = new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);

        List<FinancialScoringEngine> engines = List.of(
                new VirtualThreadScoringEngine(),
                new CompletableFutureScoringEngine(),
                new ThreadPoolScoringEngine(3)
        );

        for (FinancialScoringEngine engine : engines) {
            ScoringVerdict verdict = engine.evaluateRequest(valid);
            System.out.println(engine.getClass().getSimpleName() + " -> " + verdict);
            if (engine instanceof AutoCloseable c) {
                c.close();
            }
        }
    }
}