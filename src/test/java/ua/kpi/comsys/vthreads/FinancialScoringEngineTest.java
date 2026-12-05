package ua.kpi.comsys.vthreads;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ua.kpi.comsys.vthreads.AbstractScoringEngine.BureauClient;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class FinancialScoringEngineTest {

    private static CreditRequest validRequest() {
        return new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);
    }

    private static List<FinancialScoringEngine> createAllEngines(BureauClient client) {
        return List.of(
                new VirtualThreadScoringEngine(client),
                new CompletableFutureScoringEngine(client),
                new ThreadPoolScoringEngine(3, client)
        );
    }

    private static void closeIfNeeded(FinancialScoringEngine engine) throws Exception {
        if (engine instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }

    @Test
    void shouldThrowExceptionWhenRequestIsNull() {
        FinancialScoringEngine engine = new VirtualThreadScoringEngine();
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123", "123456789", "12345678901", "12345abcde", "12345 6789"})
    void shouldThrowExceptionForInvalidTaxId(String invalidTaxId) {
        FinancialScoringEngine engine = new VirtualThreadScoringEngine();
        CreditRequest request = new CreditRequest(invalidTaxId, new BigDecimal("10000.00"), 12);
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(request));
    }

    @Test
    void shouldThrowExceptionWhenTaxIdOrAmountIsNull() {
        FinancialScoringEngine engine = new VirtualThreadScoringEngine();
        assertThrows(IllegalArgumentException.class,
                () -> engine.evaluateRequest(new CreditRequest(null, new BigDecimal("10000.00"), 12)));
        assertThrows(IllegalArgumentException.class,
                () -> engine.evaluateRequest(new CreditRequest("1234567890", null, 12)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-500.00", "999.99", "1000000.01", "5000000.00"})
    void shouldThrowExceptionForOutOfRangeAmount(String invalidAmount) {
        FinancialScoringEngine engine = new VirtualThreadScoringEngine();
        CreditRequest request = new CreditRequest("1234567890", new BigDecimal(invalidAmount), 12);
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(request));
    }

    @ParameterizedTest
    @ValueSource(ints = {-10, 0, 121, 240})
    void shouldThrowExceptionForOutOfRangeTermMonths(int invalidTerm) {
        FinancialScoringEngine engine = new VirtualThreadScoringEngine();
        CreditRequest request = new CreditRequest("1234567890", new BigDecimal("10000.00"), invalidTerm);
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(request));
    }

    @Test
    void shouldAcceptBoundaryValuesAndApproveAtThreshold650() throws Exception {
        CreditRequest minBoundary = new CreditRequest("0123456789", new BigDecimal("1000.00"), 1);
        CreditRequest maxBoundary = new CreditRequest("9876543210", new BigDecimal("1000000.00"), 120);

        BureauClient exactThresholdClient = (agency, req) -> switch (agency) {
            case "Bureau CreditHistory" -> new RiskScore(agency, 700, false);
            case "BankInternalScoring" -> new RiskScore(agency, 650, false);
            case "BlacklistRegistry" -> new RiskScore(agency, 600, false);
            default -> throw new IllegalArgumentException("Unexpected agency: " + agency);
        };

        for (FinancialScoringEngine engine : createAllEngines(exactThresholdClient)) {
            ScoringVerdict minVerdict = engine.evaluateRequest(minBoundary);
            assertTrue(minVerdict.traceId().startsWith("TRACE-FIN-"));
            assertEquals(minBoundary, minVerdict.request());
            assertEquals(650, minVerdict.finalScore());
            assertTrue(minVerdict.approved());

            ScoringVerdict maxVerdict = engine.evaluateRequest(maxBoundary);
            assertEquals(650, maxVerdict.finalScore());
            assertTrue(maxVerdict.approved());

            closeIfNeeded(engine);
        }
    }

    @Test
    void shouldRejectWhenAverageScoreIsBelow650() throws Exception {
        BureauClient lowScoreClient = (agency, req) -> new RiskScore(agency, 649, false);

        for (FinancialScoringEngine engine : createAllEngines(lowScoreClient)) {
            ScoringVerdict verdict = engine.evaluateRequest(validRequest());
            assertEquals(649, verdict.finalScore());
            assertFalse(verdict.approved());
            closeIfNeeded(engine);
        }
    }

    @Test
    void shouldZeroScoreAndRejectWhenAnyAgencyReturnsBlacklisted() throws Exception {
        BureauClient blacklistedClient = (agency, req) ->
                new RiskScore(agency, 840, "BlacklistRegistry".equals(agency));

        for (FinancialScoringEngine engine : createAllEngines(blacklistedClient)) {
            ScoringVerdict verdict = engine.evaluateRequest(validRequest());
            assertEquals(0, verdict.finalScore());
            assertFalse(verdict.approved());
            closeIfNeeded(engine);
        }
    }

    @Test
    void shouldPropagateBureauIoFailureAcrossAllEngines() throws Exception {
        BureauClient failingClient = (agency, req) -> {
            if ("BankInternalScoring".equals(agency)) {
                throw new RuntimeException("I/O timeout");
            }
            return new RiskScore(agency, 780, false);
        };

        for (FinancialScoringEngine engine : createAllEngines(failingClient)) {
            RuntimeException exception = assertThrows(
                    RuntimeException.class,
                    () -> engine.evaluateRequest(validRequest())
            );
            assertEquals("I/O timeout", exception.getMessage());
            closeIfNeeded(engine);
        }
    }

    @Test
    void shouldQueryAllThreeAgenciesInParallel() throws Exception {
        Set<String> queriedAgencies = ConcurrentHashMap.newKeySet();
        BureauClient trackingClient = (agency, req) -> {
            queriedAgencies.add(agency);
            return new RiskScore(agency, 720, false);
        };

        FinancialScoringEngine mockEngine = new VirtualThreadScoringEngine(trackingClient);
        mockEngine.evaluateRequest(validRequest());
        assertEquals(
                Set.of("Bureau CreditHistory", "BankInternalScoring", "BlacklistRegistry"),
                queriedAgencies
        );

        for (FinancialScoringEngine realEngine : List.of(
                new VirtualThreadScoringEngine(),
                new CompletableFutureScoringEngine(),
                new ThreadPoolScoringEngine()
        )) {
            ScoringVerdict verdict = realEngine.evaluateRequest(validRequest());
            assertTrue(verdict.traceId().startsWith("TRACE-FIN-"));
            assertTrue(verdict.processingTimeMs() < 850,
                    "Expected parallel execution <= ~700ms, got " + verdict.processingTimeMs() + "ms");
            closeIfNeeded(realEngine);
        }
    }

    @Test
    void shouldHandleInterruptionAndUnwrapCheckedExceptions() throws Exception {
        RuntimeException wrappedChecked = AbstractScoringEngine.unwrap(
                new java.util.concurrent.ExecutionException(new java.io.IOException("Disk error"))
        );
        assertEquals("I/O error", wrappedChecked.getMessage());

        RuntimeException withoutCause = AbstractScoringEngine.unwrap(new Throwable("Direct failure"));
        assertEquals("I/O error", withoutCause.getMessage());

        AbstractScoringEngine defaultEngine = new ThreadPoolScoringEngine(1);
        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class, () -> defaultEngine.evaluateRequest(validRequest()));
        } finally {
            Thread.interrupted();
        }

        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class,
                    () -> defaultEngine.bureauClient.fetch("BlacklistRegistry", validRequest()));
        } finally {
            Thread.interrupted();
            closeIfNeeded(defaultEngine);
        }

        boolean seenBlacklisted = java.util.stream.IntStream.range(0, 500)
                .mapToObj(i -> AbstractScoringEngine.generateRandomScore("BlacklistRegistry"))
                .anyMatch(RiskScore::isBlacklisted);
        assertTrue(seenBlacklisted);
    }
}